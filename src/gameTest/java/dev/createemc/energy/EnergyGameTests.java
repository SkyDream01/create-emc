package dev.createemc.energy;

import static com.simibubi.create.foundation.fluid.IFluidHandler.FluidAction.*;
import static dev.createemc.energy.EnergyStore.*;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.KineticNetwork;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.gameObjs.container.TransmutationContainer;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import com.yaskulsky.equivox.gameObjs.registries.PEBlocks;
import com.yaskulsky.equivox.gameObjs.registries.PEDataComponentTypes;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.crate.CrateEntity;
import dev.createemc.tech.FluidFixture;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Rules;
import dev.createemc.tech.Tech;
import dev.createemc.tech.TechnologyData;
import java.math.BigInteger;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

public final class EnergyGameTests {
    private static final BlockPos POS = new BlockPos(2, 1, 2);

    public static void defaultDeviceDropsStackWithNewDevices(GameTestHelper test) {
        for (var device : java.util.List.of(CreateEmc.TANK, CreateEmc.MOTOR, CreateEmc.COLLECTOR, CreateEmc.HEATER)) {
            test.setBlock(POS, device.get());
            var entity = test.getLevel().getBlockEntity(test.absolutePos(POS));
            var drops = Block.getDrops(entity.getBlockState(), test.getLevel(), entity.getBlockPos(), entity);
            test.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst(), new ItemStack(device.get())),
                    "A default " + device.getId() + " should stack with the crafted item");
        }
        test.succeed();
    }

    public static void deviceDropsRetainOnlyFluidAndSettings(GameTestHelper test) {
        var level = test.getLevel();
        var motor = rotary(test, POS, true, -73);
        var motorDrop = Block.getDrops(motor.getBlockState(), level, motor.getBlockPos(), motor).getFirst();
        var motorData = motorDrop.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId();
        test.assertTrue(motorData.getIntOr("ScrollValue", 0) == -73 && !motorData.contains("Items"),
                "Remember shaft setting without duplicating the star");
        test.setBlock(POS, CreateEmc.TANK.get());
        var tank = test.getBlockEntity(POS, TankEntity.class);
        tank.store().slots.setItem(1, new ItemStack(Items.WATER_BUCKET));
        install(tank.store(), UNIT);
        tank.tick();
        tank.drain(1234, EXECUTE);
        var tankDrop = Block.getDrops(tank.getBlockState(), level, tank.getBlockPos(), tank).getFirst();
        var tankData = tankDrop.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId();
        test.assertFalse(tankData.contains("Items"), "Sample and star drop separately");
        var copy = new TankEntity(tank.getBlockPos(), tank.getBlockState());
        copy.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tankData));
        test.assertTrue(copy.getFluidInTank(0).is(Fluids.WATER)
                && copy.getFluidInTank(0).getAmount() == TankEntity.CAPACITY - 1234, "Recover the actual residue");
        test.assertTrue(tank.toggle(), "Enable recycling");
        var empty = Block.getDrops(tank.getBlockState(), level, tank.getBlockPos(), tank).getFirst();
        test.assertTrue(empty.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId().getBooleanOr("Recycle", false),
                "Keep a non-default mode even without a residue");
        test.succeed();
    }

    public static void removedTankCannotSupplyASecondCopy(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        var tank = test.getBlockEntity(POS, TankEntity.class);
        var pipe = test.getLevel().getCapability(Capabilities.Fluid.BLOCK, tank.getBlockPos(), Direction.DOWN);
        FluidFixture.run(() -> {
            tank.store().slots.setItem(1, new ItemStack(Items.LAVA_BUCKET));
            install(tank.store(), 1000 * UNIT);
            tank.tick();
            test.assertValueEqual(tank.drain(1000, SIMULATE).getAmount(), 1000, "Lava is stored before removal");
            test.setBlock(POS, net.minecraft.world.level.block.Blocks.AIR);
            test.assertTrue(tank.isRemoved(), "Tank was removed");
            test.assertTrue(tank.drain(1000, EXECUTE).isEmpty() && tank.getFluidInTank(0).isEmpty(),
                    "The dropped tank owns the fluid, never the old pipe connection");
            try (var tx = Transaction.openRoot()) {
                test.assertTrue(pipe.getResource(0).isEmpty() && pipe.getAmountAsLong(0) == 0
                        && pipe.extract(0, FluidResource.of(Fluids.LAVA), 1000, tx) == 0, "Stale NeoForge pipe");
                tx.commit();
            }
            test.setBlock(POS, CreateEmc.TANK.get());
            var replacement = test.getBlockEntity(POS, TankEntity.class);
            replacement.toggle();
            test.setBlock(POS.east(), PEBlocks.RELAY.getBlock());
            var input = new FluidStack(Fluids.LAVA, 1000);
            test.assertValueEqual(replacement.fill(input, SIMULATE), 1000, "Active tank has a receiver");
            test.setBlock(POS, net.minecraft.world.level.block.Blocks.AIR);
            test.assertTrue(!replacement.isFluidValid(0, input) && replacement.fill(input, EXECUTE) == 0,
                    "Removed tank cannot credit a relay");
            try (var tx = Transaction.openRoot()) {
                test.assertValueEqual(replacement.insert(0, FluidResource.of(input), 1000, tx), 0, "Stale NeoForge input");
                tx.commit();
            }
        });
        test.succeed();
    }

    public static void tankRejectsInvalidIndicesAndKeepsSimulationsPure(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        var tank = test.getBlockEntity(POS, TankEntity.class);
        FluidFixture.run(() -> {
            tank.store().slots.setItem(1, new ItemStack(Items.WATER_BUCKET));
            tank.tick();
            test.assertTrue(tank.getFluidInTank(-1).isEmpty() && tank.getTankCapacity(1) == 0, "Only tank zero exists");
            var fluid = FluidResource.of(Fluids.WATER);
            try (var tx = Transaction.openRoot()) {
                test.assertTrue(tank.getResource(-1).isEmpty() && tank.getAmountAsLong(1) == 0
                        && tank.getCapacityAsLong(1, fluid) == 0 && tank.extract(1, fluid, 1, tx) == 0, "Invalid pipe index");
                tx.commit();
            }
            var water = tank.getFluidInTank(0);
            water.shrink(1);
            test.assertValueEqual(tank.drain(Integer.MAX_VALUE, SIMULATE).getAmount(), TankEntity.CAPACITY,
                    "Returned stacks must not alias storage");
            test.assertTrue(tank.drain(new FluidStack(Fluids.LAVA, 100), EXECUTE).isEmpty(), "Drain matches fluid");
            test.assertTrue(tank.toggle(), "Recycle");
            install(tank.store(), 0);
            var lava = new FluidStack(Fluids.LAVA, 100);
            test.assertFalse(tank.isFluidValid(1, lava), "Reject invalid tank index");
            try (var tx = Transaction.openRoot()) {
                test.assertValueEqual(tank.insert(1, FluidResource.of(lava), 100, tx), 0, "Invalid recycling index");
                test.assertValueEqual(tank.insert(0, FluidResource.of(lava), 100, tx), 100, "Simulate recycling");
            }
            for (int i = 0; i < 5; i++) test.assertValueEqual(tank.fill(lava, SIMULATE), 100, "Stable simulation");
            test.assertTrue(tank.store().starBalance() == 0 && tank.displayFluid().isEmpty(), "Simulation has no side effects");
        });
        test.succeed();
    }

    public static void deviceDrops(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        var tank = test.getBlockEntity(POS, TankEntity.class);
        install(tank.store(), UNIT);
        tank.store().slots.setItem(1, new ItemStack(Items.WATER_BUCKET));
        test.destroyBlock(POS);
        test.assertItemEntityCountIs(Items.WATER_BUCKET, POS, 2, 1);
        test.assertItemEntityCountIs(PEItems.KLEIN_STAR_EIN.get(), POS, 2, 1);
        test.setBlock(POS, CreateEmc.MOTOR.get());
        install(test.getBlockEntity(POS, RotaryEntity.class).store(), UNIT);
        test.destroyBlock(POS);
        test.assertItemEntityCountIs(PEItems.KLEIN_STAR_EIN.get(), POS, 2, 2);
        test.succeed();
    }

    public static void ponderStructures(GameTestHelper test) {
        var registry = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var scenes = java.util.Map.of(
                "energy_fluid_tank", java.util.List.of(CreateEmc.TANK),
                "energy_heater", java.util.List.of(CreateEmc.HEATER),
                "energy_motor", java.util.List.of(CreateEmc.MOTOR),
                "stress_energy_collector", java.util.List.of(CreateEmc.COLLECTOR),
                "stress_buffer", java.util.List.of(CreateEmc.MOTOR, CreateEmc.COLLECTOR));
        for (var scene : scenes.entrySet()) {
            String path = "/assets/create_emc/ponder/" + scene.getKey() + ".nbt";
            try (var stream = CreateEmc.class.getResourceAsStream(path)) {
                test.assertTrue(stream != null, "Missing Ponder template " + path);
                var tag = net.minecraft.nbt.NbtIo.readCompressed(stream, net.minecraft.nbt.NbtAccounter.unlimitedHeap());
                var template = new net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate();
                var current = net.minecraft.util.datafix.DataFixTypes.STRUCTURE.updateToCurrentVersion(
                        net.minecraft.util.datafix.DataFixers.getDataFixer(), tag, tag.getIntOr("DataVersion", 0));
                template.load(registry, current);
                var settings = new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings();
                for (var block : scene.getValue())
                    test.assertTrue(template.filterBlocks(BlockPos.ZERO, settings, block.get()).size() == 1,
                            "Expected one " + block.getId() + " in " + path);
                test.assertTrue(template.filterBlocks(BlockPos.ZERO, settings, net.minecraft.world.level.block.Blocks.AIR).isEmpty(),
                        "Missing block in " + path);
            } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        }
        test.succeed();
    }

    public static void heaterPermissionsAndBoiler(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        var player = java.util.UUID.randomUUID();
        install(heater.store(), 64 * UNIT);
        test.setBlock(POS.above(), AllBlocks.FLUID_TANK.get());
        heater.tick();
        test.assertTrue(heater.mode == HeaterEntity.Mode.OFF && heater.store().starBalance() == 64 * UNIT,
                "Heater starts off");
        test.assertTrue(!heater.select(player, 3), "Reject unauthorized superheat");
        TechnologyData.get(test.getLevel()).unlock(player, Tech.SUPERHEAT);
        test.assertTrue(heater.select(player, 3), "Book unlock");
        heater.tick();
        var heat = com.simibubi.create.api.boiler.BoilerHeater.findHeat(test.getLevel(),
                heater.getBlockPos(), heater.getBlockState());
        test.assertTrue(heat == 2 && heater.store().starBalance() == 32 * UNIT, "Manual heat even when dry");
        heater.tick();
        test.assertTrue(heater.store().starBalance() == 32 * UNIT, "No double billing");
        heater.select(player, 0);
        test.assertTrue(heater.boilerHeat() < 0, "No passive heat when disabled");
        test.succeed();
    }

    public static void heaterBasin(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        install(heater.store(), 1024 * UNIT);
        heater.select(java.util.UUID.randomUUID(), 1);
        test.setBlock(POS.above(), AllBlocks.BASIN.get());
        var basin = test.getBlockEntity(POS.above(), com.simibubi.create.content.processing.basin.BasinBlockEntity.class);
        basin.inputInventory.setStackInSlot(0, Items.COPPER_INGOT.getDefaultInstance());
        basin.inputInventory.setStackInSlot(1, com.simibubi.create.AllItems.ZINC_INGOT.asStack());
        var recipe = test.getLevel().getServer().getRecipeManager().byKey(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.RECIPE,
                net.minecraft.resources.Identifier.parse("create:mixing/brass_ingot"))).orElseThrow().value();
        test.assertTrue(com.simibubi.create.content.processing.basin.BasinRecipe.match(basin, recipe), "Cold start");
        test.assertTrue(!com.simibubi.create.content.processing.basin.BasinRecipe.apply(basin, recipe),
                "Simulated heat cannot produce brass");
        test.assertTrue(heater.store().starBalance() == 1024 * UNIT, "No simulation charge");
        test.setBlock(POS.above(3), AllBlocks.MECHANICAL_MIXER.get());
        var mixer = test.getBlockEntity(POS.above(3), com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity.class);
        test.onEachTick(() -> {
            if (mixer.getSpeed() == 0) {
                mixer.setSpeed(128);
                mixer.onSpeedChanged(0);
            }
        });
        mixer.setSpeed(128);
        mixer.onSpeedChanged(0);
        basin.notifyChangeOfContents();
        test.succeedWhen(() -> {
            test.assertTrue(basin.inputInventory.getStackInSlot(0).isEmpty(), "Mixer: " + mixer.getSpeed() + " running=" + mixer.running + " ticks=" + mixer.runningTicks + " processing=" + mixer.processingTicks + " emc=" + heater.store().starBalance() + " status=" + heater.store().status);
            long used = 1024 * UNIT - heater.store().starBalance();
            test.assertTrue(used > 0 && used % (16 * UNIT) == 0, "Charge for actual mixing");
        });
    }

    public static void basinFixedRates(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        test.setBlock(POS.above(), AllBlocks.BASIN.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        var player = java.util.UUID.randomUUID();
        TechnologyData.get(test.getLevel()).unlock(player, Tech.SUPERHEAT);
        heater.select(player, 3);
        install(heater.store(), 32 * UNIT);
        heater.tick();
        test.assertTrue(heater.store().starBalance() == 32 * UNIT, "Manual superheat is free while idle");
        test.assertTrue(heater.process(HeatCondition.HEATED) && heater.process(HeatCondition.HEATED),
                "Repeated processing checks share a paid tick");
        test.assertTrue(heater.rate == 32 * UNIT && heater.store().starBalance() == 0,
                "Manual superheat costs 32 EMC even for a normal recipe");
        test.succeed();
    }

    public static void heaterPressResumes(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        heater.select(java.util.UUID.randomUUID(), 1);
        install(heater.store(), 16 * UNIT);
        test.setBlock(POS.above(), AllBlocks.BASIN.get());
        var basin = test.getBlockEntity(POS.above(), com.simibubi.create.content.processing.basin.BasinBlockEntity.class);
        basin.inputInventory.setStackInSlot(0, Items.BRICK.getDefaultInstance());
        basin.inputInventory.setStackInSlot(1, Items.CLAY_BALL.getDefaultInstance());
        test.setBlock(POS.above(3), AllBlocks.MECHANICAL_PRESS.get());
        var press = test.getBlockEntity(POS.above(3), com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity.class);
        test.onEachTick(() -> {
            if (press.getSpeed() == 0) {
                press.setSpeed(64);
                press.onSpeedChanged(0);
            }
        });
        basin.notifyChangeOfContents();
        test.runAtTickTime(50, () -> {
            test.assertTrue(heater.store().starBalance() == 0, "Press consumed one tick");
            test.assertTrue(!basin.inputInventory.getStackInSlot(0).isEmpty(), "No unpaid output");
            heater.store().change(1024 * UNIT);
        });
        test.succeedWhen(() -> {
            test.assertTrue(basin.inputInventory.getStackInSlot(0).isEmpty(), "Press did not resume");
            test.assertTrue(heater.store().starBalance() < 1024 * UNIT, "Press resumed billing");
        });
    }

    public static void heaterAutoBoiler(GameTestHelper test) {
        var player = java.util.UUID.randomUUID();
        for (var pos : java.util.List.of(POS, POS.east())) {
            test.setBlock(pos, CreateEmc.HEATER.get());
            var heater = test.getBlockEntity(pos, HeaterEntity.class);
            install(heater.store(), 128 * UNIT);
            heater.select(player, 1);
        }
        var first = test.getBlockEntity(POS, HeaterEntity.class);
        var second = test.getBlockEntity(POS.east(), HeaterEntity.class);
        TechnologyData.get(test.getLevel()).unlock(player, Tech.ALL);
        test.setBlock(POS.above(), AllBlocks.FLUID_TANK.get());
        var tank = test.getBlockEntity(POS.above(), com.simibubi.create.content.fluids.tank.FluidTankBlockEntity.class);
        test.setBlock(POS.above().east(), AllBlocks.FLUID_TANK.get());
        var other = test.getBlockEntity(POS.above().east(), com.simibubi.create.content.fluids.tank.FluidTankBlockEntity.class);
        other.setController(tank.getBlockPos());
        tank.setWidth(2);
        tank.setHeight(3);
        tank.boiler.waterSupply = 30;
        tank.boiler.attachedEngines = 3;
        first.tick();
        test.assertTrue(first.boilerHeat() == 2 && second.boilerHeat() == 1, "Allocate exactly three heat");
        test.assertTrue(first.rate + second.rate == 48 * UNIT, "Three levels at fixed rates");
        tank.boiler.updateTemperature(tank);
        test.assertTrue(tank.boiler.activeHeat == 3, "Create sees all three levels");
        second.select(java.util.UUID.randomUUID(), 1);
        test.assertTrue(second.boilerHeat() < 0, "Switching operator clears output");
        test.succeed();
    }

    public static void heaterSharedOperation(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var learned = java.util.UUID.randomUUID();
        heater.select(learned, 1);
        install(heater.store(), 64 * UNIT);
        TechnologyData.get(test.getLevel()).unlock(learned, Tech.ALL);
        var saved = heater.saveWithoutMetadata(test.getLevel().registryAccess());
        heater.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, test.getLevel().registryAccess(), saved));
        test.assertTrue(heater.mode == HeaterEntity.Mode.AUTO && heater.store().starBalance() == 64 * UNIT,
                "Load mode and star");
        var menu = heater.createMenu(1, player.getInventory(), player);
        test.assertTrue(!menu.canSuperheat(), "Viewer cannot unlock superheat");
        test.setBlock(POS.above(), AllBlocks.FLUID_TANK.get());
        var tank = test.getBlockEntity(POS.above(), com.simibubi.create.content.fluids.tank.FluidTankBlockEntity.class);
        tank.setHeight(8);
        tank.boiler.waterSupply = 20;
        tank.boiler.attachedEngines = 2;
        heater.tick();
        test.assertTrue(heater.boilerHeat() == 2, "Viewing does not replace operator");
        heater.select(player.getUUID(), 1);
        test.runAfterDelay(1, () -> {
            tank.setHeight(8);
            tank.boiler.waterSupply = 20;
            tank.boiler.attachedEngines = 2;
            heater.tick();
            test.assertTrue(heater.boilerHeat() == 1, "New operator has only normal heat");
            test.succeed();
        });
    }

    public static void heaterFallbackAndPower(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.HEATER.get());
        var heater = test.getBlockEntity(POS, HeaterEntity.class);
        var player = java.util.UUID.randomUUID();
        TechnologyData.get(test.getLevel()).unlock(player, Tech.ALL);
        heater.select(player, 1);
        test.setBlock(POS.above(), AllBlocks.ANDESITE_CASING.get());
        test.setBlock(POS.east(), PEBlocks.RELAY.getBlock());
        var relay = (com.yaskulsky.equivox.gameObjs.block_entities.RelayMK1BlockEntity)
                test.getLevel().getBlockEntity(heater.getBlockPos().east());
        relay.insertEmc(48, EmcAction.EXECUTE);
        install(heater.store(), 0);
        heater.tick();
        test.assertTrue(heater.rate == 0, "Empty star does not fall back to relay");
        heater.store().slots.clearContent();
        long before = heater.store().available(false);
        heater.tick();
        test.assertTrue(heater.rate == 16 * UNIT, "Default to normal heat");
        test.assertTrue(heater.store().available(false) == before - heater.rate, "Charge relay");
        test.assertTrue(com.simibubi.create.content.processing.basin.BasinBlockEntity.getHeatLevelOf(heater.getBlockState())
                == com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel.KINDLED, "Expose heat to other readers");
        heater.select(player, 3);
        heater.tick();
        test.assertTrue(heater.rate == 32 * UNIT && heater.store().available(false) == 0, "Fixed superheat rate");
        test.succeed();
    }

    private static long capacity() {
        var stack = PEItems.KLEIN_STAR_EIN.asStack();
        return ((KleinStar) stack.getItem()).getMaximumEmc(stack) * UNIT;
    }

    private static void install(EnergyStore energy, long amount) {
        energy.slots.setItem(0, PEItems.KLEIN_STAR_EIN.asStack());
        energy.change(amount);
    }

    public static void rotaryDevicesOnlyHideFacesAgainstTheirBackPlate(GameTestHelper test) {
        var stone = Blocks.STONE.defaultBlockState();
        for (var block : java.util.List.of(CreateEmc.MOTOR.get(), CreateEmc.COLLECTOR.get())) {
            for (var facing : Direction.values()) {
                var state = block.defaultBlockState().setValue(DeviceBlock.FACING, facing);
                var collision = state.getCollisionShape(test.getLevel(), test.absolutePos(POS));
                for (var side : Direction.values()) {
                    boolean back = side == facing.getOpposite();
                    boolean hidden = !Block.shouldRenderFace(stone, state, side.getOpposite());
                    test.assertTrue(hidden == back, state + " adjacent stone face culling on " + side);
                    test.assertTrue(Block.isFaceFull(collision, side) == back, state + " collision on " + side);
                }
            }
        }
        test.succeed();
    }

    public static void wrenchRotaryDevices(GameTestHelper test) {
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
        var wrench = com.simibubi.create.AllItems.WRENCH.asStack();
        player.setItemInHand(hand, wrench);
        var pos = test.absolutePos(POS);
        for (var block : java.util.List.of(CreateEmc.MOTOR.get(), CreateEmc.COLLECTOR.get())) {
            test.setBlock(POS, block.defaultBlockState().setValue(DeviceBlock.FACING, Direction.NORTH));
            RotaryEntity rotary = test.getBlockEntity(POS, RotaryEntity.class);
            install(rotary.store(), UNIT);
            if (rotary.motor) {
                rotary.speedSetting.setValue(-48);
                test.assertTrue(rotary.speedSetting.bypassesInput(wrench), "Wrench takes priority over speed setting");
            }
            for (var face : java.util.List.of(Direction.UP, Direction.EAST, Direction.SOUTH)) {
                var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), face, pos, false);
                var state = test.getLevel().getBlockState(pos);
                var before = state.getValue(DeviceBlock.FACING);
                test.assertTrue(state.useItemOn(wrench, test.getLevel(), player, hand, hit)
                        == net.minecraft.world.InteractionResult.PASS, "Bypass device menu");
                wrench.getItem().useOn(new net.minecraft.world.item.context.UseOnContext(player, hand, hit));
                var next = test.getLevel().getBlockState(pos);
                var expected = before.getAxis() == face.getAxis() ? before.getOpposite() : before.getClockWise(face.getAxis());
                test.assertTrue(next.getValue(DeviceBlock.FACING) == expected
                        && block.hasShaftTowards(test.getLevel(), pos, next, expected)
                        && !block.hasShaftTowards(test.getLevel(), pos, next, before), "Shaft turns with wrench");
                test.assertTrue(test.getLevel().getBlockEntity(pos) == rotary && rotary.store().starBalance() == UNIT
                        && (!rotary.motor || rotary.rpm() == -48), "Keep inventory and speed");
            }
        }
        test.succeed();
    }

    public static void lavaResaleIgnoresBucketDiscounts(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        var tank = test.getBlockEntity(POS, TankEntity.class);
        var level = test.getLevel();
        var server = level.getServer();
        var profile = new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "TankTest");
        var previous = server.getSingleplayerProfile();
        try {
            server.setSingleplayerProfile(profile);
            TechnologyData.get(level).unlock(profile.id(), Tech.ALL);
            var prices = Prices.get(level, profile.id());
            long net = prices.stack(new ItemStack(Items.LAVA_BUCKET)) - prices.stack(new ItemStack(Items.BUCKET));
            test.assertTrue(net > 0 && net < Rules.fluidPrice(Fluids.LAVA), "Discounted lava fixture");
            install(tank.store(), 0);
            test.assertTrue(tank.toggle(), "Enable recycling");
            var lava = new FluidStack(Fluids.LAVA, 250);
            for (int i = 0; i < 4; i++) {
                test.assertValueEqual(tank.fill(lava, SIMULATE), 250, "Pipe simulation");
                test.assertValueEqual(tank.fill(lava, EXECUTE), 250, "Pipe transfer");
            }
            test.assertValueEqual(tank.store().starBalance(), Rules.fluidPrice(Fluids.LAVA) * UNIT,
                    "Bucket purchase discounts do not reduce lava resale");
        } finally {
            server.setSingleplayerProfile(previous);
        }
        test.succeed();
    }

    public static void tankSettlement(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        TankEntity tank = test.getBlockEntity(POS, TankEntity.class);
        var handler = test.getLevel().getCapability(Capabilities.Fluid.BLOCK, tank.getBlockPos(), Direction.UP);
        test.assertTrue(handler == tank, "Tank exposes a fluid capability");
        var pipe = tank;
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var menu = tank.createMenu(1, player.getInventory(), player);
        var sample = menu.getSlot(1);
        var energy = tank.store();
        FluidFixture.run(() -> {
            sample.set(new ItemStack(Items.LAVA_BUCKET));
            install(energy, 1000 * UNIT);
            tank.tick();
            var registries = test.getLevel().registryAccess();
            var view = new TankEntity(tank.getBlockPos(), tank.getBlockState());
            var update = tank.getUpdateTag(registries);
            view.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, update));
            test.assertTrue(!update.contains("Items") && view.getFluidInTank(0).getAmount() == 1000
                    && view.getFluidInTank(0).getFluid() == Fluids.LAVA, "Window syncs only stored fluid");
            try (var tx = net.neoforged.neoforge.transfer.transaction.Transaction.openRoot()) {
                test.assertTrue(handler.extract(handler.getResource(0), 750, tx) == 750, "Tentative pipe drain");
            }
            test.assertTrue(handler.getAmountAsLong(0) == 1000, "Cancelled drain restores the fluid");
            test.assertTrue(pipe.drain(750, SIMULATE).getAmount() == 750 && energy.starBalance() == 0, "Paid generation");
            test.assertTrue(pipe.drain(750, EXECUTE).getAmount() == 750 && sample.getItem().is(Items.LAVA_BUCKET), "Sample intact");
            view.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, tank.getUpdateTag(registries)));
            test.assertTrue(view.getFluidInTank(0).getAmount() == 250, "Window follows draining");
            menu.setCarried(new ItemStack(Items.STONE));
            menu.clicked(1, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            test.assertTrue(pipe.getFluidInTank(0).getAmount() == 250 && energy.starBalance() == 0, "Rejected swap is inert");
            menu.setCarried(new ItemStack(Items.WATER_BUCKET));
            install(energy, capacity() - 200 * UNIT);
            menu.clicked(1, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            test.assertTrue(sample.getItem().is(Items.LAVA_BUCKET) && menu.getCarried().is(Items.WATER_BUCKET),
                    "Failed sample exchange retains both containers");
            test.assertFalse(tank.toggle() || sample.mayPickup(player), "Partial refund must fail");
            tank.tick();
            test.assertTrue(!tank.exports() && pipe.getFluidInTank(0).getAmount() == 250
                    && energy.starBalance() == capacity() - 200 * UNIT, "Failed switch must preserve state");
            install(energy, 0);
            menu.clicked(1, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
            test.assertTrue(sample.getItem().is(Items.WATER_BUCKET) && menu.getCarried().is(Items.LAVA_BUCKET)
                    && energy.starBalance() == 225 * UNIT && pipe.getFluidInTank(0).isEmpty(), "Refund on exchange");
            tank.tick();
            test.assertTrue(pipe.drain(250, EXECUTE).getAmount() == 250, "Draw water");
            tank.tick();
            test.assertTrue(pipe.getFluidInTank(0).getAmount() == TankEntity.CAPACITY && tank.toggle()
                    && energy.starBalance() == 225 * UNIT, "Refill and switch");
            test.assertTrue(pipe.fill(new FluidStack(Fluids.WATER, 1000), EXECUTE) == 0, "Reject free water");
            var lava = new FluidStack(Fluids.LAVA, 1);
            try (var tx = net.neoforged.neoforge.transfer.transaction.Transaction.openRoot()) {
                var resource = net.neoforged.neoforge.transfer.fluid.FluidResource.of(lava);
                test.assertTrue(handler.insert(resource, 101, tx) == 101, "Tentative recycling");
            }
            test.assertTrue(energy.starBalance() == 225 * UNIT, "Cancelled recycling restores EMC and remainder");
            for (int i = 0; i < 10; i++) test.assertTrue(pipe.fill(lava, EXECUTE) == 1, "Recover lava");
            test.assertTrue(energy.starBalance() == 234 * UNIT, "Preserve fractions");
            install(energy, capacity() - UNIT);
            test.assertTrue(pipe.fill(lava.copyWithAmount(100), SIMULATE) == 1 && energy.starBalance() == capacity() - UNIT, "Simulate");
            test.assertTrue(pipe.fill(lava.copyWithAmount(100), EXECUTE) == 1 && pipe.fill(lava, EXECUTE) == 0, "Bound fill");
            install(energy, 0);
            tank.toggle();
            tank.tick();
            test.assertTrue(pipe.drain(1, EXECUTE).is(Fluids.WATER) && tank.toggle() && energy.starBalance() == 0, "Free water");
        });
        var unknown = new FluidStack(com.simibubi.create.AllFluids.TEA.get(), 250);
        test.assertTrue(pipe.fill(unknown, EXECUTE) == 0, "Reject unpriced fluid");
        tank.toggle();
        var registries = test.getLevel().registryAccess();
        var saved = tank.saveWithoutMetadata(registries);
        saved.store("Fluid", FluidStack.CODEC, unknown);
        tank.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
        test.assertTrue(!tank.toggle() && tank.store().status == Status.UNKNOWN_RESIDUE
                && tank.getFluidInTank(0).getAmount() == 250 && sample.getItem().is(Items.WATER_BUCKET), "Unknown refund");
        test.succeed();
    }

    public static void flipLiveMotor(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get().defaultBlockState().setValue(DeviceBlock.FACING, Direction.NORTH));
        var shaft = AllBlocks.SHAFT.getDefaultState().setValue(
                net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS, Direction.Axis.Z);
        test.setBlock(POS.north(), shaft);
        test.setBlock(POS.south(), shaft);
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        KineticBlockEntity north = test.getBlockEntity(POS.north(), KineticBlockEntity.class);
        KineticBlockEntity south = test.getBlockEntity(POS.south(), KineticBlockEntity.class);
        install(motor.store(), UNIT);
        test.runAfterDelay(6, () -> {
            test.assertTrue(north.getSpeed() == -64 && south.getSpeed() == 0, "Drive only north shaft");
            var player = test.makeMockPlayer(GameType.SURVIVAL);
            var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
            var wrench = com.simibubi.create.AllItems.WRENCH.asStack();
            player.setItemInHand(hand, wrench);
            var pos = motor.getBlockPos();
            var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
            wrench.getItem().useOn(new net.minecraft.world.item.context.UseOnContext(player, hand, hit));
        });
        test.runAfterDelay(12, () -> {
            test.assertTrue(north.getSpeed() == 0 && south.getSpeed() == 64, "Disconnect north and drive south");
            test.succeed();
        });
    }

    public static void liveMotorAndMillstone(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get().defaultBlockState().setValue(DeviceBlock.FACING, Direction.UP));
        test.setBlock(POS.above(), AllBlocks.MILLSTONE.get());
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        KineticBlockEntity mill = test.getBlockEntity(POS.above(), KineticBlockEntity.class);
        install(motor.store(), 10 * UNIT);
        test.runAfterDelay(6, () -> {
            test.assertTrue(mill.getSpeed() == 64 && motor.work > 0 && motor.store().starBalance() < 10 * UNIT,
                    "Actual shaft connection, speed=" + mill.getSpeed() + " work=" + motor.work);
            motor.store().slots.clearContent();
        });
        test.runAfterDelay(10, () -> {
            test.assertTrue(mill.getSpeed() == 0 && motor.work == 0, "Stop when empty");
            test.succeed();
        });
    }

    public static void liveCollector(GameTestHelper test) {
        test.setBlock(POS, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(DeviceBlock.FACING, Direction.UP));
        test.setBlock(POS.above(), CreateEmc.COLLECTOR.get().defaultBlockState().setValue(DeviceBlock.FACING, Direction.DOWN));
        RotaryEntity collector = test.getBlockEntity(POS.above(), RotaryEntity.class);
        test.runAfterDelay(4, () -> {
            test.assertTrue(collector.work == 0 && collector.store().status == Status.NO_TARGET,
                    "Cannot collect without a destination");
            install(collector.store(), 0);
        });
        test.runAfterDelay(8, () -> {
            test.assertTrue(collector.work > 0 && collector.store().starBalance() >= collector.work
                    && collector.getOrCreateNetwork().getActualStressOf(collector) == (float) collector.work / RotaryEntity.UNITS_PER_SU,
                    "Live collector work=" + collector.work + " speed=" + collector.getSpeed());
            test.succeed();
        });
    }

    public static void invalidStarsDoNotSupplyOrAbsorbEnergy(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get());
        test.setBlock(POS.east(), CreateEmc.CRATE.get());
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        CrateEntity crate = test.getBlockEntity(POS.east(), CrateEntity.class);
        var energy = motor.store();
        crate.insertEmc(17, EmcAction.EXECUTE);
        try {
            for (long stored : new long[]{capacity() / UNIT + 1, -1, Long.MAX_VALUE, Long.MIN_VALUE}) {
                var star = PEItems.KLEIN_STAR_EIN.asStack();
                star.set(PEDataComponentTypes.STORED_EMC.get(), stored);
                energy.slots.setItem(0, star.copy());
                crate.slots().set(CrateEntity.STAR, ItemResource.of(star), 1);
                test.assertValueEqual(crate.availableEmc(), 17L, "Only the crate buffer is usable for " + stored);
                test.assertValueEqual(energy.available(false), 0L, "Invalid star cannot supply energy");
                test.assertValueEqual(energy.available(true), 0L, "Invalid star cannot receive energy");
                test.assertValueEqual(wholeChargeRoom(star), 0L, "Reject charging in backpack");
                energy.change(UNIT);
                energy.change(-UNIT);
                test.assertTrue(ItemStack.matches(star, energy.slots.getItem(0)), "Keep invalid star intact");
            }
        } finally {
            // Equivox cannot serialize a negative charge when GameTest saves its world.
            energy.slots.clearContent();
            crate.slots().set(CrateEntity.STAR, ItemResource.EMPTY, 0);
        }
        test.succeed();
    }

    public static void starChargerReservesFractionalCapacity(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get());
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        var energy = motor.store();
        install(energy, capacity() - 3 * UNIT / 2);
        var star = energy.slots.getItem(0);
        test.assertValueEqual(wholeChargeRoom(star), 1L, "Half an EMC already occupies the last unit");
        PEItems.KLEIN_STAR_EIN.get().insertEmc(star, wholeChargeRoom(star), EmcAction.EXECUTE);
        test.assertValueEqual(wholeChargeRoom(star), 0L, "No additional whole charge fits");
        test.assertValueEqual(energy.available(true), UNIT / 2, "Device still sees the fractional room");
        energy.change(UNIT / 2);
        test.assertValueEqual(energy.starBalance(), capacity(), "Fill exactly to capacity");
        test.succeed();
    }

    public static void tableRespectsDeviceFractionWhenChargingStar(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get());
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        var energy = motor.store();
        install(energy, capacity() - 3 * UNIT / 2);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "TableCharge"));
        var table = new TransmutationContainer(1, player.getInventory());
        var wallet = table.transmutationInventory.provider;
        wallet.setEmc(BigInteger.TEN);
        var input = table.getSlot(0);
        input.set(energy.slots.removeItemNoUpdate(0));
        test.assertValueEqual(wallet.getEmc(), BigInteger.valueOf(9), "Only a single whole EMC fits");
        energy.slots.setItem(0, input.remove(1));
        test.assertValueEqual(energy.starBalance(), capacity() - UNIT / 2, "Keep the fractional part without overfilling");
        input.set(energy.slots.removeItemNoUpdate(0));
        test.assertValueEqual(wallet.getEmc(), BigInteger.valueOf(9), "Reinsertion cannot charge the last fraction");
        test.succeed();
    }

    public static void starAndExternalPower(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.MOTOR.get());
        RotaryEntity motor = test.getBlockEntity(POS, RotaryEntity.class);
        var energy = motor.store();
        var registry = test.getLevel().registryAccess();
        test.assertTrue(test.getLevel().getCapability(PECapabilities.EMC_STORAGE_CAPABILITY,
                motor.getBlockPos(), Direction.UP) == null, "No independent EMC capability");
        install(energy, 2 * UNIT);
        energy.change(-UNIT / 4);
        var star = energy.slots.removeItemNoUpdate(0);
        var holder = star.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY);
        test.assertTrue(holder.getStoredEmc(star) == 1 && energy.available(false) == 0
                && !motor.saveWithoutMetadata(registry).contains("Energy"), "No residual machine balance");
        energy.slots.setItem(0, star);
        test.assertTrue(energy.starBalance() == 7 * UNIT / 4, "Remainder travels with star");
        energy.slots.clearContent();
        test.setBlock(POS.east(), PEBlocks.CONDENSER.getBlock());
        test.setBlock(POS.east().above(), PEBlocks.RELAY.getBlock());
        com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity relay = test.getBlockEntity(POS.east().above(), com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
        relay.insertEmc(50, EmcAction.EXECUTE);
        motor.tick();
        test.assertTrue(motor.getGeneratedSpeed() == 0 && energy.available(false) == 0, "No diagonal supply");
        test.setBlock(POS.east(), PEBlocks.RELAY_MK2.getBlock());
        relay = test.getBlockEntity(POS.east(), com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
        relay.insertEmc(5, EmcAction.EXECUTE);
        motor.tick();
        test.assertTrue(Math.abs(motor.getGeneratedSpeed()) == 64 && relay.getStoredEmc() == 5, "Idle motor cannot drain relay");
        for (int i = 0; i < 4; i++) energy.change(-UNIT / 4);
        test.assertTrue(relay.getStoredEmc() == 4 && energy.starBalance() == 0, "Direct fractional payment");
        test.setBlock(POS.east(), PEBlocks.COLLECTOR_MK3.getBlock());
        com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity source = test.getBlockEntity(POS.east(), com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
        var tag = source.saveWithoutMetadata(registry);
        tag.putLong("emc", 3);
        source.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, tag));
        test.assertTrue(energy.available(false) == 3 * UNIT, "Collector supply");
        energy.change(-2 * UNIT);
        test.assertTrue(source.getStoredEmc() == 1, "Collector billed directly");
        test.setBlock(POS.east(), net.minecraft.world.level.block.Blocks.AIR);
        motor.tick();
        test.assertTrue(motor.getGeneratedSpeed() == 0, "Disconnect stops motor");
        test.succeed();
    }

    public static void starlessTank(GameTestHelper test) {
        test.setBlock(POS, CreateEmc.TANK.get());
        TankEntity tank = test.getBlockEntity(POS, TankEntity.class);
        FluidFixture.run(() -> {
            tank.store().slots.setItem(1, new ItemStack(Items.LAVA_BUCKET));
            tank.tick();
            test.assertTrue(tank.getFluidInTank(0).isEmpty(), "No free lava");
            test.setBlock(POS.east(), PEBlocks.RELAY.getBlock());
            com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity relay = test.getBlockEntity(POS.east(), com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
            relay.insertEmc(250, EmcAction.EXECUTE);
            tank.tick();
            test.assertTrue(tank.getFluidInTank(0).getAmount() == 250 && relay.getStoredEmc() == 0, "Exact draw");
            test.setBlock(POS.east(), net.minecraft.world.level.block.Blocks.AIR);
            test.assertFalse(tank.toggle(), "No refund without destination");
            test.setBlock(POS.east(), PEBlocks.RELAY.getBlock());
            relay = test.getBlockEntity(POS.east(), com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
            test.assertTrue(tank.toggle() && relay.getStoredEmc() == 225, "Refund into relay");
            test.setBlock(POS.east(), net.minecraft.world.level.block.Blocks.AIR);
            var lava = new FluidStack(Fluids.LAVA, 100);
            test.assertTrue(tank.fill(lava, EXECUTE) == 0, "Reject when no receiver");
            test.setBlock(POS.east(), CreateEmc.MOTOR.get());
            RotaryEntity motor = test.getBlockEntity(POS.east(), RotaryEntity.class);
            test.assertTrue(tank.fill(lava, EXECUTE) == 0, "Starless motor cannot store EMC");
            install(motor.store(), 0);
            test.assertTrue(tank.fill(lava, EXECUTE) == 100 && motor.store().starBalance() == 90 * UNIT,
                    "Output directly to adjacent star");
        });
        test.succeed();
    }

    public static void motorSpeedControls(GameTestHelper test) {
        var motor = rotary(test, POS, true, 256);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(net.minecraft.world.phys.Vec3.atCenterOf(motor.getBlockPos()));
        var menu = motor.createMenu(1, player.getInventory(), player);
        float forward = motor.getGeneratedSpeed();
        test.assertTrue(menu.clickMenuButton(player, 512) && motor.rpm() == -256, "Reverse at full speed");
        motor.tick();
        test.assertTrue(motor.getGeneratedSpeed() == -forward && motor.rating() * 20 == 11_520 * UNIT,
                "Direction must not change rated capacity");
        test.assertTrue(!menu.clickMenuButton(player, 513) && !menu.clickMenuButton(player, 0), "Invalid speed");
        var registries = test.getLevel().registryAccess();
        var saved = motor.saveWithoutMetadata(registries);
        motor.speedSetting.setValue(1);
        menu.broadcastChanges();
        test.assertTrue(menu.setting() == 1, "External control updates open menu");
        motor.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
        test.assertTrue(motor.rpm() == -256, "Reverse speed survives reload");
        saved.remove("ScrollValue");
        saved.putInt("RPM", 32);
        motor.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
        motor.tick();
        test.assertTrue(motor.getGeneratedSpeed() == 32, "Preserve legacy world rotation");
        test.succeed();
    }

    private static RotaryEntity rotary(GameTestHelper test, BlockPos pos, boolean motor, int rpm) {
        test.setBlock(pos, motor ? CreateEmc.MOTOR.get() : CreateEmc.COLLECTOR.get());
        RotaryEntity entity = test.getBlockEntity(pos, RotaryEntity.class);
        if (motor) {
            entity.speedSetting.setValue(rpm);
            install(entity.store(), 64 * UNIT);
            entity.tick();
        } else {
            install(entity.store(), 0);
            entity.setSpeed(rpm);
        }
        return entity;
    }

    public static void sharedRelay(GameTestHelper test) {
        test.setBlock(POS, PEBlocks.RELAY.getBlock());
        com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity relay = test.getBlockEntity(POS, com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity.class);
        relay.insertEmc(6, EmcAction.EXECUTE);
        test.setBlock(POS.west(), CreateEmc.MOTOR.get());
        test.setBlock(POS.east(), CreateEmc.MOTOR.get());
        RotaryEntity a = test.getBlockEntity(POS.west(), RotaryEntity.class);
        RotaryEntity b = test.getBlockEntity(POS.east(), RotaryEntity.class);
        a.speedSetting.setValue(16);
        b.speedSetting.setValue(48);
        a.tick();
        b.tick();
        test.setBlock(POS.above(), AllBlocks.SHAFT.get());
        KineticBlockEntity load = test.getBlockEntity(POS.above(), KineticBlockEntity.class);
        load.setSpeed(1);
        var net = new KineticNetwork();
        net.members.put(a, 0f);
        net.members.put(b, 0f);
        net.members.put(load, 5120f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work == 0 && a.store().status == Status.OVERLOAD
                && relay.getStoredEmc() == 6, "Do not count the same relay twice");
        net.members.put(load, 4096f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == 3 * UNIT / 2 && b.work == 9 * UNIT / 2 && relay.getStoredEmc() == 0,
                "Shared relay pays exactly once");
        test.succeed();
    }

    public static void fullLoadConversion(GameTestHelper test) {
        var motor = rotary(test, POS, true, 64);
        var collector = rotary(test, POS.above(), false, 128);
        test.setBlock(POS.west(), AllBlocks.CREATIVE_MOTOR.get());
        var source = test.getBlockEntity(POS.west(), KineticBlockEntity.class);
        source.initialize();
        source.setSpeed(1);
        var net = new KineticNetwork();
        net.members.put(motor, 0f);
        net.members.put(collector, 0f);
        net.members.put(source, 16384f);
        NetworkSettlement.settle(net);
        test.assertTrue(motor.store().starBalance() == 40 * UNIT && collector.store().starBalance() == 0,
                "16384 SU costs 24 EMC and motor capacity cannot be collected");

        // Simulate the available output of a single steam engine without auxiliary loads.
        net.members.put(source, 0f);
        net.sources.put(source, 16384 / Math.abs(source.getGeneratedSpeed()));
        NetworkSettlement.settle(net);
        test.assertTrue(collector.store().starBalance() == 24 * UNIT && motor.work == 0,
                "16384 SU from an external source returns 24 EMC");

        // Simulate fully supplied, normally heated steam engines with no other loads.
        collector.setSpeed(-256);
        for (int engines : new int[]{18, 36, 37}) {
            install(collector.store(), 0);
            net.sources.put(source, engines * 16_384 / Math.abs(source.getGeneratedSpeed()));
            for (int tick = 0; tick < 20; tick++) NetworkSettlement.settle(net);
            int collected = Math.min(engines, 36);
            test.assertTrue(net.getActualStressOf(collector) == collected * 16_384
                    && collector.store().starBalance() == collected * 480 * UNIT,
                    "Full speed collector with " + engines + " steam engines");
        }

        net.sources.remove(source);
        motor.speedSetting.setValue(256);
        install(motor.store(), 11_520 * UNIT);
        motor.tick();
        float fullLoad = motor.calculateAddedStressCapacity() * 256;
        test.assertTrue(fullLoad == 24 * 16_384, "Full speed motor matches 24 steam engines");
        net.members.put(source, fullLoad + 1);
        NetworkSettlement.settle(net);
        test.assertTrue(motor.store().status == Status.OVERLOAD && motor.store().starBalance() == 11_520 * UNIT,
                "One SU beyond capacity overloads the motor without charging");
        net.members.put(source, fullLoad);
        for (int tick = 0; tick < 20; tick++) NetworkSettlement.settle(net);
        test.assertTrue(motor.store().starBalance() == 0 && collector.store().starBalance() == 17_280 * UNIT,
                "Full load costs 11520 EMC per second with no motor harvesting");
        test.succeed();
    }

    public static void networkSharesAndOverload(GameTestHelper test) {
        var a = rotary(test, POS, true, 16);
        var b = rotary(test, POS.east(), true, 48);
        var c = rotary(test, POS.above(), false, 64);
        var d = rotary(test, POS.east().above(), false, 128);
        test.assertTrue(c.rating() == 216 * UNIT && d.rating() == 432 * UNIT,
                "64/128 RPM collectors match 9/18 steam engines");
        test.setBlock(POS.west(), AllBlocks.CREATIVE_MOTOR.get());
        KineticBlockEntity source = test.getBlockEntity(POS.west(), KineticBlockEntity.class);
        source.initialize();
        var net = new KineticNetwork();
        for (var device : new RotaryEntity[]{a, b, c, d}) net.members.put(device, 0f);
        net.sources.put(source, 8192 / Math.abs(source.getGeneratedSpeed()));
        source.setSpeed(1);
        net.members.put(source, 2048f);
        NetworkSettlement.settle(net);
        test.assertTrue(c.work == 3 * UNIT && d.work == 6 * UNIT && a.work + b.work == 0, "1:2 surplus");
        install(d.store(), capacity());
        NetworkSettlement.settle(net);
        test.assertTrue(c.work == 9 * UNIT && d.work == 0, "Full collector excluded");
        net.members.put(source, 8192f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work + c.work + d.work == 0, "Production first");
        net.members.put(source, 12288f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == 3 * UNIT / 2 && b.work == 9 * UNIT / 2 && c.work + d.work == 0, "1:3 shortfall");
        net.members.put(source, 106_497f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.store().status == Status.OVERLOAD && a.store().starBalance() == 64 * UNIT - 3 * UNIT / 2
                && b.store().starBalance() == 64 * UNIT - 9 * UNIT / 2, "No charge on overload");
        net.sources.remove(source);
        net.members.put(source, 0f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work + c.work + d.work == 0, "No motor harvesting");
        install(a.store(), UNIT / 2);
        install(b.store(), 6 * UNIT);
        net.members.put(source, 4096f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == UNIT / 2 && b.work == 11 * UNIT / 2, "Redistribute unpaid share");
        net.members.put(source, 2048f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work == 0 && a.store().status == Status.OVERLOAD, "Short of EMC");
        net.members.remove(b);
        net.sources.remove(b);
        net.members.remove(d);
        install(a.store(), 3 * UNIT / 2);
        install(c.store(), 0);
        var registry = test.getLevel().registryAccess();
        for (int i = 0; i < 4; i++) {
            net.members.put(source, 256f);
            NetworkSettlement.settle(net);
            net.members.put(source, 0f);
            net.sources.put(source, 256 / Math.abs(source.getGeneratedSpeed()));
            NetworkSettlement.settle(net);
            net.sources.remove(source);
            test.assertTrue(a.store().starBalance() == (3 - i) * 3 * UNIT / 8 && c.store().starBalance() == (i + 1) * 3 * UNIT / 8,
                    "Step " + i + " motor=" + a.store().starBalance() + " collector=" + c.store().starBalance()
                            + " speed=" + c.getTheoreticalSpeed() + " source=" + source.getGeneratedSpeed()
                            + " status=" + a.store().status);
            if (i == 1) {
                a.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, a.saveWithoutMetadata(registry)));
                c.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, c.saveWithoutMetadata(registry)));
                test.assertTrue(a.store().starBalance() == 3 * UNIT / 4 && c.store().starBalance() == 3 * UNIT / 4, "Saved fractions");
                // The synthetic network has no physical shaft to restore rotation on load.
                c.setSpeed(64);
            }
        }
        test.assertTrue(a.store().starBalance() == 0 && c.store().starBalance() == 3 * UNIT / 2, "Fractional EMC across reload");
        test.succeed();
    }
}
