package dev.createemc.energy;

import com.simibubi.create.AllBlocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.util.ProblemReporter;
import com.simibubi.create.content.kinetics.KineticNetwork;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.createemc.CreateEmc;
import dev.createemc.tech.FluidFixture;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.gameObjs.registries.PEBlocks;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

import static dev.createemc.energy.EnergyStore.*;
import static com.simibubi.create.foundation.fluid.IFluidHandler.FluidAction.*;

public final class EnergyGameTests {
    private static final BlockPos POS = new BlockPos(2, 1, 2);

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

    private static long capacity() {
        var stack = PEItems.KLEIN_STAR_EIN.asStack();
        return ((KleinStar) stack.getItem()).getMaximumEmc(stack) * UNIT;
    }

    private static void install(EnergyStore energy, long amount) {
        energy.slots.setItem(0, PEItems.KLEIN_STAR_EIN.asStack());
        energy.change(amount);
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
                    && collector.getOrCreateNetwork().getActualStressOf(collector) == collector.work / 1000f,
                    "Live collector work=" + collector.work + " speed=" + collector.getSpeed());
            test.succeed();
        });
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
        test.assertTrue(motor.getGeneratedSpeed() == -forward && motor.rating() == 65_536_000L,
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
        relay.insertEmc(4, EmcAction.EXECUTE);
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
                && relay.getStoredEmc() == 4, "Do not count the same relay twice");
        net.members.put(load, 4096f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == UNIT && b.work == 3 * UNIT && relay.getStoredEmc() == 0,
                "Shared relay pays exactly once");
        test.succeed();
    }

    public static void networkSharesAndOverload(GameTestHelper test) {
        var a = rotary(test, POS, true, 16);
        var b = rotary(test, POS.east(), true, 48);
        var c = rotary(test, POS.above(), false, 64);
        var d = rotary(test, POS.east().above(), false, 128);
        test.setBlock(POS.west(), AllBlocks.CREATIVE_MOTOR.get());
        KineticBlockEntity source = test.getBlockEntity(POS.west(), KineticBlockEntity.class);
        source.initialize();
        var net = new KineticNetwork();
        for (var device : new RotaryEntity[]{a, b, c, d}) net.members.put(device, 0f);
        net.sources.put(source, 8192 / Math.abs(source.getGeneratedSpeed()));
        source.setSpeed(1);
        net.members.put(source, 2048f);
        NetworkSettlement.settle(net);
        test.assertTrue(c.work == 2048000 && d.work == 4096000 && a.work + b.work == 0, "1:2 surplus");
        install(d.store(), capacity());
        NetworkSettlement.settle(net);
        test.assertTrue(c.work == 4096000 && d.work == 0, "Full collector excluded");
        net.members.put(source, 8192f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work + c.work + d.work == 0, "Production first");
        net.members.put(source, 12288f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == 1024000 && b.work == 3072000 && c.work + d.work == 0, "1:3 shortfall");
        net.members.put(source, 30000f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.store().status == Status.OVERLOAD && a.store().starBalance() == 63 * UNIT
                && b.store().starBalance() == 61 * UNIT, "No charge on overload");
        net.sources.remove(source);
        net.members.put(source, 0f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work + c.work + d.work == 0, "No motor harvesting");
        install(a.store(), UNIT / 2);
        install(b.store(), 4 * UNIT);
        net.members.put(source, 4096f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work == UNIT / 2 && b.work == 7 * UNIT / 2, "Redistribute unpaid share");
        net.members.put(source, 2048f);
        NetworkSettlement.settle(net);
        test.assertTrue(a.work + b.work == 0 && a.store().status == Status.OVERLOAD, "Short of EMC");
        net.members.remove(b);
        net.sources.remove(b);
        net.members.remove(d);
        install(a.store(), UNIT);
        install(c.store(), 0);
        var registry = test.getLevel().registryAccess();
        for (int i = 0; i < 4; i++) {
            net.members.put(source, 256f);
            NetworkSettlement.settle(net);
            net.members.put(source, 0f);
            net.sources.put(source, 256 / Math.abs(source.getGeneratedSpeed()));
            NetworkSettlement.settle(net);
            net.sources.remove(source);
            test.assertTrue(a.store().starBalance() == (3 - i) * UNIT / 4 && c.store().starBalance() == (i + 1) * UNIT / 4,
                    "Step " + i + " motor=" + a.store().starBalance() + " collector=" + c.store().starBalance()
                            + " speed=" + c.getTheoreticalSpeed() + " source=" + source.getGeneratedSpeed()
                            + " status=" + a.store().status);
            if (i == 1) {
                a.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, a.saveWithoutMetadata(registry)));
                c.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, c.saveWithoutMetadata(registry)));
                test.assertTrue(a.store().starBalance() == UNIT / 2 && c.store().starBalance() == UNIT / 2, "Saved fractions");
                // The synthetic network has no physical shaft to restore rotation on load.
                c.setSpeed(64);
            }
        }
        test.assertTrue(a.store().starBalance() == 0 && c.store().starBalance() == UNIT, "Quarter EMC across reload");
        test.succeed();
    }
}
