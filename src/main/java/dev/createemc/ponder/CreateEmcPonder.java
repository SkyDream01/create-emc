package dev.createemc.ponder;

import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.foundation.ponder.CreateSceneBuilder;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import net.createmod.catnip.api.math.Pointing;
import net.createmod.ponder.api.client.PonderIndex;
import net.createmod.ponder.api.client.registration.PonderPlugin;
import net.createmod.ponder.api.client.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.client.registration.PonderTagRegistrationHelper;
import net.createmod.ponder.api.client.scene.SceneBuilder;
import net.createmod.ponder.api.client.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class CreateEmcPonder implements PonderPlugin {
    private static final Identifier EMC = Identifier.fromNamespaceAndPath(CreateEmc.ID, "emc");

    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        PonderIndex.addPlugin(new CreateEmcPonder());
    }

    @Override
    public String getModId() {
        return CreateEmc.ID;
    }

    @Override
    public void registerScenes(PonderSceneRegistrationHelper<Identifier> helper) {
        helper.addStoryBoard(CreateEmc.CRATE_ITEM.getId(), "energy_crate", CreateEmcPonder::energyCrate, EMC);
        helper.addStoryBoard(CreateEmc.CRATE_ITEM.getId(), "crate_and_cannon", CreateEmcPonder::cannonSupply, EMC)
                .orderAfter("energy_crate");
        helper.addStoryBoard(CreateEmc.MODULE.getId(), "crate_and_cannon", CreateEmcPonder::autocraftingModule, EMC);
        helper.addStoryBoard(CreateEmc.TANK.getId(), "energy_fluid_tank", EnergyScenes::tank, EMC);
        helper.addStoryBoard(CreateEmc.HEATER.getId(), "energy_heater", EnergyScenes::heater, EMC);
        helper.addStoryBoard(CreateEmc.MOTOR.getId(), "energy_motor", EnergyScenes::motor, EMC);
        helper.addStoryBoard(CreateEmc.COLLECTOR.getId(), "stress_energy_collector", EnergyScenes::collector, EMC);
        helper.addStoryBoard(CreateEmc.MOTOR.getId(), "stress_buffer", EnergyScenes::stressBuffer, EMC)
                .orderAfter("energy_motor");
        helper.addStoryBoard(CreateEmc.COLLECTOR.getId(), "stress_buffer", EnergyScenes::stressBuffer, EMC)
                .orderAfter("stress_energy_collector");
    }

    @Override
    public void registerTags(PonderTagRegistrationHelper<Identifier> helper) {
        helper.registerTag(EMC)
                .title("EMC Logistics")
                .description("Use EMC to craft items, supply fluids and power machines.")
                .item(CreateEmc.CRATE_ITEM.get())
                .addToIndex()
                .register();
        helper.addToTag(EMC).add(CreateEmc.CRATE_ITEM.getId()).add(CreateEmc.MODULE.getId())
                .add(CreateEmc.HEATER.getId()).add(CreateEmc.TANK.getId()).add(CreateEmc.MOTOR.getId()).add(CreateEmc.COLLECTOR.getId());
    }

    private static void energyCrate(SceneBuilder builder, SceneBuildingUtil util) {
        CreateSceneBuilder scene = new CreateSceneBuilder(builder);
        scene.title("energy_crate", "Exchanging items with the Energy Crate");
        scene.configureBasePlate(0, 0, 5);
        scene.showBasePlate();

        var crate = util.grid().at(2, 2, 2);
        var collector = util.grid().at(3, 2, 2);
        var funnel = util.grid().at(2, 2, 3);
        var depot = util.grid().at(2, 1, 4);
        var crateTop = util.vector().topOf(crate);

        scene.idle(10);
        scene.world().showSection(util.select().fromTo(crate.below(), collector.below()), Direction.DOWN);
        scene.world().showSection(util.select().position(crate), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showControls(crateTop, Pointing.DOWN, 45).rightClick();
        scene.overlay().showText(75).pointAt(util.vector().blockSurface(crate, Direction.WEST)).placeNearTarget()
                .text("Open the Energy Crate and put a charged Klein Star in its dedicated slot to supply EMC.");
        scene.idle(42);
        scene.overlay().showControls(crateTop, Pointing.DOWN, 31).withItem(PEItems.KLEIN_STAR_EIN.get().getDefaultInstance());
        scene.idle(43);

        scene.world().showSection(util.select().position(collector), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showText(95).attachKeyFrame().pointAt(util.vector().topOf(collector)).placeNearTarget()
                .text("A collector or relay touching the crate can send it EMC. An adjacent condenser can also pay for exchanges.");
        scene.idle(105);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 65).withItem(Items.IRON_INGOT.getDefaultInstance());
        scene.overlay().showText(100).attachKeyFrame().pointAt(util.vector().blockSurface(crate, Direction.WEST)).placeNearTarget()
                .text("Choose a learned item in Standalone Crafting or set it with a sample. The exchange buttons put it into the crate.");
        scene.idle(110);

        scene.world().showSection(util.select().position(funnel).add(util.select().position(depot)), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showText(85).attachKeyFrame().pointAt(util.vector().topOf(funnel)).placeNearTarget()
                .text("An extracting funnel can also request the target item directly. The crate spends EMC as items are taken.");
        scene.idle(23);
        scene.world().flapFunnel(funnel, true);
        scene.world().createItemOnBeltLike(depot, Direction.NORTH, Items.IRON_INGOT.getDefaultInstance());
        scene.idle(72);
        scene.markAsFinished();
    }

    private static void cannonSupply(SceneBuilder scene, SceneBuildingUtil util) {
        scene.title("cannon_supply", "Supplying a Schematicannon with the Energy Crate");
        scene.configureBasePlate(0, 0, 5);
        scene.showBasePlate();

        var crate = util.grid().at(3, 1, 2);
        var cannon = util.grid().at(2, 1, 2);
        var buildSite = util.grid().at(1, 1, 3);
        var crateTop = util.vector().topOf(crate);
        var crateSide = util.vector().blockSurface(crate, Direction.SOUTH);

        scene.idle(10);
        scene.world().showSection(util.select().position(crate), Direction.DOWN);
        scene.idle(10);
        scene.world().showSection(util.select().position(cannon), Direction.EAST);
        scene.world().showSection(util.select().fromTo(buildSite, buildSite.north(2)), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showText(105).pointAt(util.vector().of(3, 2, 2.5)).placeNearTarget()
                .text("The Energy Crate connects automatically to a Schematicannon that shares a face with it. Load the cannon with a blueprint and gunpowder as usual.");
        scene.idle(115);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 55).withItem(Items.OAK_PLANKS.getDefaultInstance());
        scene.overlay().showText(95).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("Even with the module slot empty, the cannon takes materials from the crate's stock first.");
        scene.idle(46);
        fireBlock(scene, cannon, buildSite, Blocks.OAK_PLANKS);
        scene.idle(47);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 55).withItem(Items.IRON_BLOCK.getDefaultInstance());
        scene.overlay().showText(120).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("When stock runs short, the crate exchanges the missing items on demand if the owner has learned them, they have an EMC value, and enough EMC is available.");
        scene.idle(52);
        fireBlock(scene, cannon, buildSite.north(), Blocks.IRON_BLOCK);
        scene.idle(66);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 55).withItem(CreateEmc.MODULE.get().getDefaultInstance());
        scene.overlay().showText(120).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("With the Autocrafting Module installed, the crate can craft any remaining missing items from ingredients when it has a supported recipe.");
        scene.idle(56);
        scene.overlay().showControls(crateTop, Pointing.DOWN, 42).withItem(Items.BRICK.getDefaultInstance());
        fireBlock(scene, cannon, buildSite.north(2), Blocks.BRICKS);
        scene.idle(62);
        scene.markAsFinished();
    }

    private static void autocraftingModule(SceneBuilder scene, SceneBuildingUtil util) {
        scene.title("autocrafting_module", "Crafting with the Autocrafting Module");
        scene.configureBasePlate(0, 0, 5);
        scene.showBasePlate();

        var crate = util.grid().at(3, 1, 2);
        var cannon = util.grid().at(2, 1, 2);
        var buildSite = util.grid().at(1, 1, 3);
        var crateTop = util.vector().topOf(crate);
        var crateSide = util.vector().blockSurface(crate, Direction.WEST);

        scene.idle(10);
        scene.world().showSection(util.select().position(crate), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showControls(crateTop, Pointing.DOWN, 65).withItem(CreateEmc.MODULE.get().getDefaultInstance());
        scene.overlay().showText(75).pointAt(crateSide).placeNearTarget()
                .text("Place the Autocrafting Module in its dedicated slot inside the Energy Crate.");
        scene.idle(85);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 65).withItem(Items.IRON_BLOCK.getDefaultInstance());
        scene.overlay().showText(90).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("Choose a target in Standalone Crafting to see the estimated EMC cost and any missing ingredients.");
        scene.idle(100);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 65).withItem(Items.IRON_INGOT.getDefaultInstance());
        scene.overlay().showText(100).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("Click Start Crafting. The crate uses stored ingredients and can spend EMC on learned ingredients. Outputs go into storage.");
        scene.idle(55);
        scene.effects().indicateSuccess(crate);
        scene.idle(55);

        scene.world().showSection(util.select().position(cannon).add(util.select().position(buildSite)), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showControls(util.vector().topOf(cannon), Pointing.DOWN, 45).withItem(Items.GUNPOWDER.getDefaultInstance());
        scene.overlay().showText(110).attachKeyFrame().pointAt(util.vector().blockSurface(cannon, Direction.WEST)).placeNearTarget()
                .text("Load an adjacent Schematicannon with a blueprint and gunpowder. It can request crafted blocks from the crate as it builds.");
        scene.idle(47);
        fireBlock(scene, cannon, buildSite, Blocks.IRON_BLOCK);
        scene.idle(61);
        scene.markAsFinished();
    }

    private static void fireBlock(SceneBuilder scene, BlockPos cannon, BlockPos destination, Block block) {
        var state = block.defaultBlockState();
        scene.world().modifyBlockEntity(cannon, SchematicannonBlockEntity.class, entity ->
                entity.flyingBlocks.add(new LaunchedItem.ForBlockState(cannon, destination, block.asItem().getDefaultInstance(), state, null)));
        scene.idle(12);
        scene.world().modifyBlockEntity(cannon, SchematicannonBlockEntity.class, entity -> entity.flyingBlocks.clear());
        scene.world().setBlock(destination, state, false);
    }
}
