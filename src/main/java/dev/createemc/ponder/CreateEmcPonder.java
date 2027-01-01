package dev.createemc.ponder;

import com.simibubi.create.content.kinetics.crafter.MechanicalCrafterBlockEntity;
import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.foundation.ponder.CreateSceneBuilder;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.backpack.BackpackNetwork;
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
        helper.addStoryBoard(CreateEmc.BACKPACK.getId(), "energy_backpack", CreateEmcPonder::backpack, EMC);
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
        helper.addToTag(EMC).add(CreateEmc.CRATE_ITEM.getId()).add(CreateEmc.MODULE.getId()).add(CreateEmc.BACKPACK.getId())
                .add(CreateEmc.HEATER.getId()).add(CreateEmc.TANK.getId()).add(CreateEmc.MOTOR.getId()).add(CreateEmc.COLLECTOR.getId());
    }

    private static void backpack(SceneBuilder builder, SceneBuildingUtil util) {
        var scene = new CreateSceneBuilder(builder);
        scene.title("energy_backpack", "Assembling and using the Energy Backpack");
        scene.configureBasePlate(0, 0, 5);
        scene.scaleSceneView(.78f);
        scene.showBasePlate();
        var center = util.grid().at(2, 3, 2);
        var face = util.vector().blockSurface(center, Direction.WEST);
        var diagram = BackpackNetwork.diagram();
        for (int y = -2; y <= 2; y++) {
            for (int z = -2; z <= 2; z++) {
                if (Math.abs(y) + Math.abs(z) == 4) continue;
                var pos = center.offset(0, y, z);
                scene.world().showSection(util.select().position(pos), Direction.DOWN);
                if (diagram.size() == 25) {
                    var stack = diagram.get((2 - y) * 5 + z + 2);
                    if (!stack.isEmpty())
                        scene.world().modifyBlockEntity(pos,
                                MechanicalCrafterBlockEntity.class,
                                crafter -> crafter.getInventory().setStackInSlot(0, stack.copy()));
                }
            }
            scene.idle(6);
        }
        scene.overlay().showText(100).pointAt(face).placeNearTarget().text("Arrange 21 Mechanical Crafters in a five-by-five square without corners. Load each crafter as shown.");
        scene.idle(110);
        scene.overlay().showControls(face, Pointing.DOWN, 65).withItem(PEItems.TRANSMUTATION_TABLET.asStack());
        scene.overlay().showText(105).attachKeyFrame().pointAt(face).placeNearTarget().text("Put a Transmutation Tablet in the center. Empty both Omega stars and the Energy Crate first.");
        scene.idle(110);
        scene.effects().indicateSuccess(center);
        scene.world().hideSection(util.select().fromTo(center.offset(0, -2, -2), center.offset(0, 2, 2)), Direction.UP);
        scene.idle(20);
        var depot = util.grid().at(1, 1, 2);
        var top = util.vector().topOf(depot);
        scene.world().showSection(util.select().position(depot), Direction.DOWN);
        scene.world().createItemOnBeltLike(depot, Direction.DOWN, CreateEmc.BACKPACK.toStack());
        scene.idle(10);
        scene.overlay().showControls(top, Pointing.DOWN, 80).rightClick().withItem(CreateEmc.BACKPACK.toStack());
        scene.overlay().showText(135).attachKeyFrame().pointAt(top).placeNearTarget().text("Sneak-use to equip. Open your inventory to transmute, or right-click a held pack. Learn Mechanical Crafting to exchange empty packs.");
        scene.idle(145);
        scene.overlay().showControls(top, Pointing.DOWN, 75).withItem(new net.minecraft.world.item.ItemStack(Items.DIRT, 16));
        scene.overlay().showText(135).attachKeyFrame().pointAt(top).placeNearTarget().text("All icons share your balance. At 64 EMC, prices of 1 and 2 show 64 and 32. Spend 16 EMC and both update to 48 and 24.");
        scene.idle(145);
        scene.overlay().showControls(top, Pointing.DOWN, 70).leftClick().withItem(Items.IRON_INGOT.getDefaultInstance());
        scene.overlay().showText(120).attachKeyFrame().pointAt(top).placeNearTarget().text("In Exchange, click to pick up items. Click the recycling slot with a stack. Left recycles all, right recycles one.");
        scene.idle(130);
        scene.overlay().showControls(top, Pointing.DOWN, 70).withItem(Items.CHEST.getDefaultInstance());
        scene.overlay().showText(115).attachKeyFrame().pointAt(top).placeNearTarget().text("In Storage, click to transfer items to or from the 27 slots. Ctrl-click to pick up items for crafting, equipping or learning.");
        scene.idle(125);
        scene.overlay().showControls(top, Pointing.DOWN, 75).withItem(CreateEmc.MODULE.toStack());
        scene.overlay().showText(130).attachKeyFrame().pointAt(top).placeNearTarget().text("Install the module separately. Learn technology books in the recycling slot. Gold marks show recipes that can use your stock and EMC.");
        scene.idle(140);
        scene.overlay().showControls(top, Pointing.DOWN, 60).withItem(Items.CRAFTING_TABLE.getDefaultInstance());
        scene.overlay().showText(115).attachKeyFrame().pointAt(top).placeNearTarget().text("Alt-click a crafting cell, then choose a material. Successful automatic crafts teach valued products and intermediates.");
        scene.idle(125);
        scene.overlay().showControls(top, Pointing.DOWN, 80).withItem(PEItems.KLEIN_STAR_EIN.asStack());
        scene.overlay().showText(135).attachKeyFrame().pointAt(top).placeNearTarget().text("Place a Klein Star beside the EMC balance to charge it. Recycling returns its base value and stored EMC.");
        scene.idle(145);
        scene.overlay().showControls(top, Pointing.DOWN, 80).withItem(Items.OAK_PLANKS.getDefaultInstance());
        scene.overlay().showText(155).attachKeyFrame().pointAt(top).placeNearTarget().text("Open Build while wearing the pack. Choose hotbar slots and start refills. Placing the last block or picking a missing block uses stock first, then your allowed EMC budget.");
        scene.idle(165);
        scene.overlay().showControls(top, Pointing.DOWN, 70).leftClick().withItem(Items.IRON_INGOT.getDefaultInstance());
        scene.overlay().showText(145).attachKeyFrame().pointAt(top).placeNearTarget().text("Open Presets in Build. Click materials in your inventory, set totals and review the cost. Prepare only fills the gaps.");
        scene.idle(155);
        scene.markAsFinished();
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
                .text("Choose a learned item under Stock order. Use the exchange buttons to stock the crate without a module.");
        scene.idle(110);

        scene.world().showSection(util.select().position(funnel).add(util.select().position(depot)), Direction.DOWN);
        scene.idle(10);
        scene.overlay().showText(85).attachKeyFrame().pointAt(util.vector().topOf(funnel)).placeNearTarget()
                .text("Set Supply on the lid or in the menu. Funnels pay per extraction. Clearing supply leaves stock orders alone.");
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
                .text("Select a stock order to preview EMC and missing ingredients. Supply can target another item.");
        scene.idle(100);

        scene.overlay().showControls(crateTop, Pointing.DOWN, 65).withItem(Items.IRON_INGOT.getDefaultInstance());
        scene.overlay().showText(100).attachKeyFrame().pointAt(crateSide).placeNearTarget()
                .text("Start continuous crafting. The crate uses stored ingredients and can buy learned ones. Outputs go into storage.");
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
