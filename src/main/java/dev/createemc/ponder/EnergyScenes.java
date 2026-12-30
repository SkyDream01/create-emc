package dev.createemc.ponder;

import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.foundation.ponder.CreateSceneBuilder;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.energy.TankEntity;
import net.createmod.catnip.api.math.Pointing;
import net.createmod.ponder.api.client.scene.SceneBuilder;
import net.createmod.ponder.api.client.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

final class EnergyScenes {
    private static CreateSceneBuilder start(SceneBuilder builder, String id, String title) {
        var scene = new CreateSceneBuilder(builder);
        scene.title(id, title);
        scene.configureBasePlate(0, 0, 5);
        scene.showBasePlate();
        scene.idle(10);
        return scene;
    }

    private static void star(SceneBuilder scene, SceneBuildingUtil util, BlockPos device) {
        scene.overlay().showControls(util.vector().topOf(device), Pointing.DOWN, 55)
                .rightClick().withItem(PEItems.KLEIN_STAR_EIN.asStack());
    }

    private static void explain(SceneBuilder scene, SceneBuildingUtil util, BlockPos target, String text) {
        scene.overlay().showOutlineWithText(util.select().position(target), 105).attachKeyFrame()
                .pointAt(util.vector().blockSurface(target, Direction.WEST)).placeNearTarget().text(text);
    }

    static void heater(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = start(builder, "energy_heater", "Heating with EMC");
        var heater = util.grid().at(2, 1, 2);
        var basin = heater.above();
        var mixer = heater.above(3);
        var block = CreateEmc.HEATER.get().defaultBlockState();
        scene.world().showSection(util.select().position(heater), Direction.DOWN);
        scene.idle(12);
        star(scene, util, heater);
        explain(scene, util, heater, "Place the heater below a basin. Open it and insert a charged Klein Star, or connect a relay or collector directly.");
        scene.idle(115);
        scene.world().showSection(util.select().fromTo(basin, mixer), Direction.DOWN);
        scene.world().setKineticSpeed(util.select().position(mixer), 64);
        scene.idle(16);
        scene.world().setBlock(heater, block.setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.KINDLED), false);
        explain(scene, util, basin, "Select Auto. The basin draws 16 EMC/t for heat or 32 EMC/t for superheat only while processing.");
        scene.idle(115);
        scene.world().setBlock(heater, block.setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.SEETHING), false);
        explain(scene, util, heater, "Learn Superheating to unlock blue heat. Auto follows the last player who selected it.");
        scene.idle(115);
        scene.world().hideSection(util.select().fromTo(basin, mixer), Direction.UP);
        scene.idle(18);
        scene.world().setBlock(basin, com.simibubi.create.AllBlocks.FLUID_TANK.getDefaultState(), false);
        scene.world().showSection(util.select().position(basin), Direction.DOWN);
        explain(scene, util, heater, "Under a boiler, Auto shares the heat demand. Manual modes keep spending EMC even when the boiler runs dry.");
        scene.idle(115);
    }

    static void tank(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = start(builder, "energy_fluid_tank", "Pumping and recycling fluids");
        var tank = util.grid().at(2, 1, 1);
        var pump = tank.south();
        var reservoir = tank.south(3);
        var drive = util.select().fromTo(tank.east(), pump.east());
        scene.world().showSection(util.select().position(tank), Direction.DOWN);
        scene.idle(10);
        star(scene, util, tank);
        explain(scene, util, tank, "Open the tank and insert a charged Klein Star. The star holds all the EMC.");
        scene.idle(115);

        scene.overlay().showControls(util.vector().topOf(tank), Pointing.DOWN, 60)
                .withItem(Items.LAVA_BUCKET.getDefaultInstance());
        explain(scene, util, tank, "Select Condense and insert a fluid sample. The container and its contents stay intact.");
        for (int step = 1; step <= 8; step++) {
            showLava(scene, tank, step * 1000);
            scene.idle(8);
        }
        scene.idle(51);

        scene.world().showSection(util.select().fromTo(pump, reservoir), Direction.DOWN);
        scene.idle(10);
        scene.world().showSection(drive, Direction.DOWN);
        scene.world().setKineticSpeed(drive, -32);
        scene.world().setKineticSpeed(util.select().position(pump), 32);
        scene.idle(10);
        explain(scene, util, pump, "Pump fluid out. The tank spends EMC only to replace what is missing. Water is free by default.");
        pumpLava(scene, reservoir, true);
        scene.idle(55);

        scene.world().setKineticSpeed(drive, 0);
        scene.world().setKineticSpeed(util.select().position(pump), 0);
        scene.overlay().showControls(util.vector().topOf(tank), Pointing.DOWN, 45).rightClick();
        showLava(scene, tank, 0);
        explain(scene, util, tank, "Switch to Recycle. Any remaining fluid must be refunded in full before the mode can change.");
        scene.idle(115);

        scene.world().setKineticSpeed(drive, 32);
        scene.world().setKineticSpeed(util.select().position(pump), -32);
        scene.effects().rotationDirectionIndicator(pump);
        explain(scene, util, pump, "Reverse the pump to charge the star. The tank ignores the sample and accepts only fluids with a positive sell value.");
        pumpLava(scene, reservoir, false);
        scene.effects().indicateSuccess(tank);
        scene.idle(55);
        scene.markAsFinished();
    }

    private static void showLava(CreateSceneBuilder scene, BlockPos pos, int amount) {
        scene.world().modifyBlockEntity(pos, TankEntity.class, tank -> {
            var registries = tank.getLevel().registryAccess();
            var tag = tank.getUpdateTag(registries);
            if (amount == 0) tag.remove("Fluid");
            else tag.store("Fluid", FluidStack.CODEC, new FluidStack(Fluids.LAVA, amount));
            tank.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, registries, tag));
        });
    }

    private static void pumpLava(CreateSceneBuilder scene, BlockPos tank, boolean fill) {
        for (int step = 1; step <= 12; step++) {
            int amount = (fill ? step : 12 - step) * 500;
            scene.world().modifyBlockEntity(tank, FluidTankBlockEntity.class, entity ->
                    entity.getTankInventory().setFluid(amount == 0 ? FluidStack.EMPTY : new FluidStack(Fluids.LAVA, amount)));
            scene.idle(5);
        }
    }

    static void motor(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = start(builder, "energy_motor", "Powering a factory with the Energy Motor");
        var motor = util.grid().at(2, 1, 2);
        var shaft = motor.above();
        var mill = shaft.above();
        var relay = motor.east();
        var network = util.select().fromTo(motor, mill);
        scene.world().showSection(util.select().position(motor), Direction.DOWN);
        scene.idle(10);
        star(scene, util, motor);
        explain(scene, util, motor, "Insert a charged Klein Star. Without a star, the motor needs a Equivox relay or energy collector touching one face.");
        scene.idle(115);

        scene.world().showSection(util.select().position(shaft), Direction.DOWN);
        scene.world().setKineticSpeed(network, 16);
        scene.idle(10);
        explain(scene, util, motor, "Hold right-click on the side or use the menu to set 1–256 RPM in either direction. At 256 RPM, the motor matches 24 normally heated steam engines. Idling is free.");
        scene.idle(45);
        scene.world().setKineticSpeed(network, 64);
        scene.effects().rotationSpeedIndicator(shaft);
        scene.idle(70);

        scene.world().showSection(util.select().position(mill), Direction.DOWN);
        scene.idle(10);
        explain(scene, util, mill, "Connect a machine. The motor pays only for the load other sources cannot cover. Every 2,048 SU costs 3 EMC per tick.");
        scene.idle(115);

        scene.overlay().showControls(util.vector().blockSurface(motor, Direction.SOUTH), Pointing.UP, 50)
                .withItem(PEItems.KLEIN_STAR_EIN.asStack());
        scene.world().setKineticSpeed(network, 0);
        explain(scene, util, motor, "Remove the star and the motor stops. It cannot draw from your personal EMC.");
        scene.idle(115);

        scene.world().showSection(util.select().position(relay), Direction.DOWN);
        scene.idle(10);
        scene.world().setKineticSpeed(network, 64);
        scene.effects().indicateSuccess(mill);
        explain(scene, util, relay, "Place a charged relay against the motor to restart it. The motor draws directly from the relay as needed.");
        scene.idle(115);
        scene.markAsFinished();
    }

    static void stressBuffer(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = start(builder, "stress_buffer", "Storing surplus power for emergencies");
        var collector = util.grid().at(1, 2, 2);
        var motor = collector.south();
        var drive = collector.east();
        var wheel = drive.north().east();
        var press = motor.east(2);
        var drives = util.select().fromTo(drive.north(), drive.south());
        var network = util.select().fromTo(collector.north(), press);

        scene.world().showSection(util.select().fromTo(collector.below(), motor.below()), Direction.DOWN);
        scene.world().showSection(util.select().fromTo(collector, motor), Direction.DOWN);
        scene.idle(15);
        explain(scene, util, collector, "Place the Energy Motor and Stress Energy Collector side by side with both shafts facing the same way.");
        scene.idle(115);

        star(scene, util, motor);
        explain(scene, util, motor, "Put one Klein Star in the motor. Leave the collector empty so it charges the motor's star directly.");
        scene.idle(115);

        scene.world().showSection(drives, Direction.DOWN);
        scene.idle(15);
        scene.world().showSection(util.select().position(wheel).add(util.select().position(press)), Direction.DOWN);
        scene.world().setKineticSpeed(network, 8);
        scene.idle(15);
        scene.effects().rotationSpeedIndicator(drive);
        explain(scene, util, drive, "Link both shafts to the factory with Encased Chain Drives. Match the motor's speed and direction to the network.");
        scene.idle(115);

        explain(scene, util, collector, "When the water wheel has power to spare, the collector converts the surplus into EMC and charges the star.");
        scene.idle(45);
        scene.effects().indicateSuccess(motor);
        scene.idle(70);

        scene.world().hideSection(util.select().position(wheel), Direction.UP);
        scene.idle(20);
        scene.effects().rotationSpeedIndicator(motor);
        explain(scene, util, motor, "If the water wheel stops, the motor draws on the star to keep the press running. It only covers the shortfall.");
        scene.idle(45);
        scene.effects().indicateSuccess(press);
        scene.idle(70);

        scene.world().showSection(util.select().position(wheel), Direction.DOWN);
        scene.idle(15);
        explain(scene, util, wheel, "When surplus power returns, the collector starts charging again. The motor cannot charge itself.");
        scene.idle(45);
        scene.effects().indicateSuccess(collector);
        scene.idle(70);
        scene.markAsFinished();
    }

    static void collector(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = start(builder, "stress_energy_collector", "Recovering surplus stress as EMC");
        var collector = util.grid().at(1, 2, 2);
        var shaft = collector.east();
        var wheel = shaft.east();
        var relay = collector.north();
        scene.world().showSection(util.select().fromTo(shaft, wheel), Direction.DOWN);
        scene.world().setKineticSpeed(util.select().fromTo(collector, wheel), 8);
        scene.idle(15);
        scene.world().showSection(util.select().fromTo(collector.below(), collector), Direction.DOWN);
        scene.idle(10);
        explain(scene, util, collector, "Connect the collector to a driven shaft. Production machines always take priority.");
        scene.idle(115);

        star(scene, util, collector);
        explain(scene, util, collector, "Insert a Klein Star with room to charge. Every 2,048 SU of surplus stress collected yields 3 EMC per tick.");
        scene.idle(60);
        scene.effects().indicateSuccess(collector);
        scene.idle(55);

        scene.effects().rotationSpeedIndicator(shaft);
        explain(scene, util, shaft, "At 256 RPM, one collector handles 36 normally heated steam engines. Unused Energy Motor capacity never counts as surplus.");
        scene.idle(115);

        scene.overlay().showControls(util.vector().topOf(collector), Pointing.DOWN, 55)
                .withItem(PEItems.KLEIN_STAR_EIN.asStack());
        explain(scene, util, collector, "Take the star with you. Without a receiver, the collector stops drawing stress.");
        scene.idle(115);

        scene.world().showSection(util.select().position(relay), Direction.DOWN);
        scene.idle(10);
        explain(scene, util, relay, "A touching relay can receive the output directly. A Klein Star in an adjacent motor or condensing tank also works.");
        scene.idle(40);
        scene.effects().indicateSuccess(relay);
        scene.idle(75);
        scene.markAsFinished();
    }
}
