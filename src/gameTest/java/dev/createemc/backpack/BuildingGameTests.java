package dev.createemc.backpack;

import static dev.createemc.backpack.Building.*;
import static dev.createemc.backpack.Presets.*;
import static dev.createemc.backpack.BackpackMenu.*;
import static dev.createemc.backpack.EnergyBackpack.*;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.tech.Prices;
import dev.createemc.tech.SourceFixture;
import dev.createemc.tech.Tech;
import dev.createemc.tech.TechnologyData;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateMenuGameTests;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.CreateEmc;
import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;

public final class BuildingGameTests {
    private static final BlockPos BASE = new BlockPos(1, 1, 1);
    private static final BigInteger BALANCE = BigInteger.valueOf(100);

    private static ServerPlayer wearer(GameTestHelper t) {
        var p = FakePlayerFactory.get(t.getLevel(), new GameProfile(UUID.randomUUID(), "Builder"));
        p.setPos(Vec3.atCenterOf(t.absolutePos(BASE).east(2)));
        p.getInventory().setItem(0, CreateEmc.BACKPACK.toStack());
        t.assertTrue(equip(p, 0), "Equip");
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        wallet.setEmc(BALANCE);
        wallet.addKnowledge(new ItemStack(Items.DIRT));
        t.setBlock(BASE, Blocks.STONE);
        return p;
    }

    private static boolean place(GameTestHelper t, ServerPlayer p) {
        var pos = t.absolutePos(BASE);
        t.setBlock(BASE.above(), Blocks.AIR);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, .5, 0), Direction.UP, pos, false);
        return p.gameMode.useItemOn(p, p.level(), p.getMainHandItem(), InteractionHand.MAIN_HAND, hit).consumesAction()
                && !p.level().isEmptyBlock(pos.above());
    }

    private static void pickBlock(GameTestHelper t, ServerPlayer p) {
        p.connection.handlePickItemFromBlock(new ServerboundPickItemFromBlockPacket(t.absolutePos(BASE), false));
    }

    public static void continuousBuilding(GameTestHelper t) {
        var p = wearer(t);
        p.setData(BUILD, new Settings(1, 64, STOCK, 0));
        p.getInventory().setItem(0, new ItemStack(Items.DIRT, 64));
        p.getData(BACK).set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIRT, 64))));
        for (int i = 0; i < 128; i++) {
            t.assertTrue(place(t, p), "Placement " + i);
            t.assertBlockPresent(Blocks.DIRT, BASE.above());
            if (i == 63) t.assertTrue(p.getMainHandItem().getCount() == 64, "Full refill at 64");
        }
        t.assertTrue(p.getMainHandItem().isEmpty() && !p.getData(BACK).has(DataComponents.CONTAINER), "Exactly 128");
        t.assertValueEqual(p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc(), BALANCE, "Free transfer");
        t.succeed();
    }

    public static void buildingBudget(GameTestHelper t) {
        var p = wearer(t);
        p.setData(BUILD, new Settings(1, 2, EXCHANGE, 3));
        var inv = p.getInventory();
        inv.setItem(0, new ItemStack(Items.DIRT));
        inv.setItem(11, new ItemStack(Items.DIRT));
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        t.assertTrue(place(t, p) && inv.getItem(11).isEmpty() && wallet.getEmc().equals(BALANCE), "Stock first");
        t.assertTrue(place(t, p) && p.getMainHandItem().getCount() == 2 && p.getData(BUILD).remaining() == 1, "Buy two");
        t.assertTrue(place(t, p) && place(t, p) && p.getMainHandItem().getCount() == 1, "Buy one within cap");
        t.assertTrue(place(t, p) && p.getMainHandItem().isEmpty() && p.getData(BUILD).remaining() == 0, "Stop spending");
        inv.setItem(0, new ItemStack(Items.DIRT));
        inv.setItem(15, new ItemStack(Items.DIRT, 4));
        t.assertTrue(place(t, p) && p.getMainHandItem().getCount() == 2 && inv.getItem(15).getCount() == 2, "Still transfer");
        t.assertValueEqual(wallet.getEmc(), BigInteger.valueOf(97), "Charge exact cost once");
        t.succeed();
    }

    public static void buildingGuards(GameTestHelper t) {
        var p = wearer(t);
        var inv = p.getInventory();
        inv.setItem(0, new ItemStack(Items.DIRT));
        t.assertTrue(place(t, p) && p.getMainHandItem().isEmpty(), "Off by default");
        inv.setItem(0, new ItemStack(Items.DIRT));
        p.setData(BUILD, new Settings(2, 4, EXCHANGE, 100));
        t.assertTrue(place(t, p) && p.getMainHandItem().isEmpty(), "Other slot");
        inv.setItem(0, new ItemStack(Items.DIRT));
        p.setData(BUILD, new Settings(1, 4, EXCHANGE, 100));
        var level = p.level();
        level.captureBlockSnapshots = true;
        try {
            t.assertFalse(Building.canRefill(p, p.getMainHandItem()), "Simulated placement");
        } finally {
            level.captureBlockSnapshots = false;
        }
        Consumer<BlockEvent.EntityPlaceEvent> cancel = e -> { if (e.getEntity() == p) e.setCanceled(true); };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, cancel);
        try {
            t.assertTrue(!place(t, p) && p.getMainHandItem().getCount() == 1, "Rollback");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancel);
        }
        p.setGameMode(GameType.CREATIVE);
        t.assertTrue(place(t, p) && p.getMainHandItem().getCount() == 1, "Creative");
        p.setGameMode(GameType.SURVIVAL);
        t.assertTrue(equip(p, WORN) && place(t, p) && p.getMainHandItem().isEmpty(), "Unequipped");
        t.assertTrue(p.getData(BUILD).equals(Settings.OFF), "Authorization cleared");
        t.assertValueEqual(p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc(), BALANCE, "No spend");
        t.succeed();
    }

    public static void buildingVariants(GameTestHelper t) {
        var p = wearer(t);
        p.setData(BUILD, new Settings(1, 8, CRAFT, 100));
        var inv = p.getInventory();
        var named = new ItemStack(Items.DIRT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Sample"));
        inv.setItem(0, named.copy());
        inv.setItem(11, new ItemStack(Items.DIRT, 8));
        inv.setItem(12, named.copy());
        t.assertTrue(place(t, p) && ItemStack.matches(named, p.getMainHandItem()), "Exact variant");
        t.assertTrue(place(t, p) && p.getMainHandItem().isEmpty() && inv.getItem(11).getCount() == 8, "Never normalize");
        var crate = CreateEmc.CRATE_ITEM.toStack();
        crate.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND))));
        inv.setItem(4, crate.copy());
        p.getData(BACK).set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(CreateEmc.CRATE_ITEM.toStack())));
        t.setBlock(BASE, CreateEmc.CRATE.get());
        pickBlock(t, p);
        t.assertTrue(ItemStack.matches(crate, inv.getItem(4)) && p.getMainHandItem().isEmpty(), "Loaded crate intact");
        t.assertValueEqual(p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc(), BALANCE, "No spend");
        t.succeed();
    }

    public static void buildingPick(GameTestHelper t) {
        var p = wearer(t);
        var inv = p.getInventory();
        t.setBlock(BASE, Blocks.DIRT);
        p.setData(BUILD, new Settings(4, 3, EXCHANGE, 4));
        var tool = new ItemStack(Items.IRON_PICKAXE);
        tool.setDamageValue(13);
        inv.setItem(0, tool.copy());
        inv.setItem(1, new ItemStack(Items.DIRT));
        pickBlock(t, p);
        t.assertTrue(inv.getSelectedSlot() == 1 && inv.getItem(2).isEmpty(), "Vanilla first");
        inv.setItem(1, ItemStack.EMPTY);
        inv.setItem(2, new ItemStack(Items.STONE));
        pickBlock(t, p);
        t.assertTrue(inv.getSelectedSlot() == 1 && inv.getItem(2).is(Items.STONE), "Occupied slot protected");
        inv.setItem(2, ItemStack.EMPTY);
        pickBlock(t, p);
        t.assertTrue(inv.getSelectedSlot() == 2 && p.getMainHandItem().getCount() == 3, "Select empty allowed slot");
        pickBlock(t, p);
        t.assertTrue(ItemStack.matches(inv.getItem(0), tool) && p.getData(BUILD).remaining() == 1, "Repeated picks are free");
        t.succeed();
    }

    public static void buildingModule(GameTestHelper t) {
        var p = wearer(t);
        var cargo = NonNullList.withSize(28, ItemStack.EMPTY);
        cargo.set(0, new ItemStack(Items.OAK_LOG));
        cargo.set(27, CreateEmc.MODULE.toStack());
        Building.save(p.getData(BACK), cargo);
        t.setBlock(BASE, Blocks.OAK_PLANKS);
        p.setData(BUILD, new Settings(1, 1, EXCHANGE, 100));
        pickBlock(t, p);
        t.assertTrue(p.getMainHandItem().isEmpty(), "No crafting permission");
        p.setData(BUILD, new Settings(1, 1, CRAFT, 0));
        pickBlock(t, p);
        p.getData(BACK).get(DataComponents.CONTAINER).copyInto(cargo);
        t.assertTrue(p.getMainHandItem().is(Items.OAK_PLANKS) && cargo.get(0).is(Items.OAK_PLANKS)
                && cargo.get(0).getCount() == 3 && cargo.get(27).is(CreateEmc.MODULE.get()), "Pack surplus");
        t.assertValueEqual(p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc(), BALANCE, "Zero budget");
        t.succeed();
    }

    public static void buildingFullInventory(GameTestHelper t) {
        var p = wearer(t);
        var inv = p.getInventory();
        var cargo = NonNullList.withSize(28, ItemStack.EMPTY);
        for (int i = 0; i < 27; i++) cargo.set(i, new ItemStack(Items.DIRT, 64));
        cargo.set(0, new ItemStack(Items.OAK_LOG, 2));
        cargo.set(27, CreateEmc.MODULE.toStack());
        Building.save(p.getData(BACK), cargo);
        for (int i = 9; i < 36; i++) inv.setItem(i, new ItemStack(Items.DIRT, 64));
        var original = p.getData(BACK).copy();
        p.setData(BUILD, new Settings(1, 1, CRAFT, 0));
        t.setBlock(BASE, Blocks.OAK_PLANKS);
        pickBlock(t, p);
        t.assertTrue(ItemStack.matches(original, p.getData(BACK)) && inv.countItem(Items.OAK_PLANKS) == 0,
                "Do not consume a log or spill surplus into other hotbar slots");
        inv.setItem(11, ItemStack.EMPTY);
        pickBlock(t, p);
        t.assertTrue(inv.getItem(11).getCount() == 3 && inv.countItem(Items.OAK_PLANKS) == 4, "Pack surplus into free slot");
        t.succeed();
    }

    private static BackpackMenu openKits(ServerPlayer player) {
        var menu = new BackpackMenu(4, player.getInventory(), WORN, 123);
        player.containerMenu = menu;
        request(menu, BackpackNetwork.VIEW, 3, 0);
        request(menu, SELECT, 0, 0);
        return menu;
    }

    private static void request(BackpackMenu menu, int action, int index, int value) {
        menu.action((ServerPlayer)menu.owner, new BackpackNetwork.Action(menu.session, menu.sequence + 1, action, index, value));
    }

    public static void presetRepeat(GameTestHelper t) {
        var p = wearer(t);
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var menu = openKits(p);
        p.getInventory().setItem(0, new ItemStack(Items.DIRT, 2));
        menu.cargo.setItem(0, new ItemStack(Items.DIRT, 3));
        request(menu, ADD, HOTBAR, 0);
        request(menu, SET, 0, 9);
        t.assertTrue(menu.quote.rows().getFirst().external() == 4, "Default is stock only");
        request(menu, SOURCE, 0, EXCHANGE);
        var row = menu.quote.rows().getFirst();
        t.assertTrue(row.have() == 5 && row.available() == 4 && row.external() == 0
                && menu.quote.cost().intValueExact() == 4 && wallet.getEmc().equals(BALANCE), "Only quote the difference");
        var saved = p.getData(PRESETS);
        var ops = p.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
        var encoded = Presets.CODEC.encodeStart(ops, saved).getOrThrow();
        p.setData(PRESETS, Presets.CODEC.parse(ops, encoded).getOrThrow());
        t.assertValueEqual(p.getData(PRESETS), saved, "Round trip preserves goals and sources");
        menu = openKits(p);
        int quote = menu.quote.sequence();
        request(menu, PREPARE, 0, quote);
        request(menu, PREPARE, 0, quote);
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(menu.cargo.countItem(Items.DIRT) == 7 && wallet.getEmc().intValueExact() == 96, "No duplicate spending");
        menu.cargo.removeItem(0, 3);
        request(menu, SELECT, 0, 0);
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(menu.cargo.countItem(Items.DIRT) == 7 && wallet.getEmc().intValueExact() == 93,
                "Reuse after consumption");
        t.succeed();
    }

    public static void presetGuards(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        var inv = p.getInventory();
        var box = new ItemStack(Items.IRON_BLOCK);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND))));
        inv.setItem(9, box);
        request(menu, ADD, PLAYER, 0);
        t.assertTrue(menu.quote.rows().isEmpty(), "Do not save container data");
        var named = new ItemStack(Items.DIRT, 2);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Variant"));
        inv.setItem(10, named);
        inv.setItem(11, new ItemStack(Items.DIRT, 8));
        request(menu, ADD, PLAYER + 1, 0);
        request(menu, ADD, PLAYER + 1, 0);
        request(menu, SET, 0, 3);
        request(menu, SET, 0, MAX + 1);
        request(menu, SOURCE, 0, EXCHANGE);
        t.assertTrue(menu.quote.rows().size() == 1 && menu.quote.rows().getFirst().external() == 1
                && menu.quote.cost().signum() == 0, "Exact variants are physical only");
        request(menu, SELECT, 1, 0);
        request(menu, ADD, PLAYER + 2, 0);
        request(menu, SET, 0, 16);
        request(menu, SOURCE, 0, EXCHANGE);
        inv.setItem(11, new ItemStack(Items.DIRT, 12));
        request(menu, PREPARE, 1, menu.quote.sequence());
        t.assertTrue(menu.quote.cost().intValueExact() == 4 && menu.cargo.isEmpty(), "Refresh stale quote without charging");
        menu.action(p, new BackpackNetwork.Action(124, menu.sequence + 1, PREPARE, 1, menu.quote.sequence()));
        request(menu, REMOVE, 0, 0);
        t.assertTrue(menu.quote.rows().isEmpty() && p.getData(PRESETS).getFirst().lines().size() == 1
                && p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc().equals(BALANCE), "Independent slots, session guard");
        t.succeed();
    }

    public static void presetBatch(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        p.getInventory().setItem(9, new ItemStack(Items.OAK_PLANKS));
        p.getInventory().setItem(10, new ItemStack(Items.OAK_LOG));
        request(menu, ADD, PLAYER, 0);
        request(menu, SET, 0, 2);
        request(menu, ADD, PLAYER + 1, 0);
        request(menu, SOURCE, 0, CRAFT);
        t.assertTrue(menu.quote.rows().getFirst().available() == 0, "Later target cannot be spent");
        p.getInventory().setItem(10, new ItemStack(Items.OAK_LOG, 2));
        request(menu, SELECT, 0, 0);
        t.assertTrue(menu.quote.rows().getFirst().available() == 1, "Use the spare log");
        menu.cargo.removeItemNoUpdate(27);
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(menu.cargo.isEmpty() && p.getInventory().countItem(Items.OAK_LOG) == 2, "Recheck module");
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        request(menu, SELECT, 0, 0);
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(p.getInventory().countItem(Items.OAK_LOG) == 1 && menu.cargo.countItem(Items.OAK_PLANKS) == 4
                && p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc().equals(BALANCE), "Keep all batch surplus");
        t.succeed();
    }

    public static void presetIntermediates(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        p.getInventory().setItem(9, new ItemStack(Items.STICK));
        p.getInventory().setItem(10, new ItemStack(Items.OAK_PLANKS));
        request(menu, ADD, PLAYER, 0);
        request(menu, ADD, PLAYER + 1, 0);
        p.getInventory().setItem(9, new ItemStack(Items.OAK_LOG));
        p.getInventory().setItem(10, ItemStack.EMPTY);
        request(menu, SET, 1, 2);
        request(menu, SOURCE, 0, CRAFT);
        t.assertTrue(menu.quote.cost().signum() == 0 && menu.quote.rows().getLast().available() == 2,
                "Surplus planks from making sticks cover the second row");
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(menu.cargo.countItem(Items.STICK) == 4 && menu.cargo.countItem(Items.OAK_PLANKS) == 2
                && p.getInventory().countItem(Items.OAK_LOG) == 0, "Only one log required");
        t.succeed();
    }

    public static void presetLimits(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        wallet.setEmc(BigInteger.valueOf(3));
        p.getInventory().setItem(0, new ItemStack(Items.DIRT));
        request(menu, ADD, HOTBAR, 0);
        request(menu, SET, 0, 8);
        request(menu, SOURCE, 0, EXCHANGE);
        var row = menu.quote.rows().getFirst();
        t.assertTrue(row.available() == 3 && row.external() == 4, "Show only affordable amount");
        for (int i = 0; i < 27; i++) {
            menu.cargo.setItem(i, new ItemStack(Items.STONE, 64));
            p.getInventory().setItem(i + 9, new ItemStack(Items.STONE, 64));
        }
        request(menu, SELECT, 0, 0);
        t.assertTrue(menu.quote.rows().getFirst().available() == 0, "No space");
        menu.cargo.removeItem(0, 64);
        request(menu, SELECT, 0, 0);
        request(menu, PREPARE, 0, menu.quote.sequence());
        t.assertTrue(menu.cargo.countItem(Items.DIRT) == 3 && wallet.getEmc().signum() == 0, "Partial delivery");
        t.succeed();
    }

    public static void restrictedBackpack(GameTestHelper t) {
        var p = wearer(t);
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        wallet.addKnowledge(new ItemStack(Items.OAK_PLANKS));
        var menu = openKits(p);
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        p.getInventory().setItem(9, new ItemStack(Items.OAK_BUTTON));
        request(menu, ADD, PLAYER, 0);
        p.getInventory().setItem(9, new ItemStack(Items.OAK_LOG));
        request(menu, SOURCE, 0, CRAFT);
        t.assertTrue(menu.quote.rows().getFirst().available() == 1, "Baseline recipe");
        try (var ignored = new SourceFixture("minecraft:oak_planks,minecraft:oak_button,minecraft:dirt",
                "minecraft:oak_planks")) {
            request(menu, PREPARE, 0, menu.quote.sequence());
            var row = menu.quote.rows().getFirst();
            t.assertTrue(row.external() == 1 && row.available() == 0 && menu.quote.cost().signum() == 0,
                    "Reload invalidates nested purchase and module route");
            var shop = new Fabrication(menu, p, wallet, Prices.of(p));
            t.assertTrue(shop.deliver(ItemInfo.fromItem(Items.OAK_PLANKS), CURSOR, true) == 0
                    && menu.getCarried().isEmpty(), "Reject stale catalog click");
            menu.cargo.setItem(0, new ItemStack(Items.OAK_PLANKS));
            request(menu, SELECT, 0, 0);
            request(menu, PREPARE, 0, menu.quote.sequence());
            t.assertTrue(menu.cargo.countItem(Items.OAK_BUTTON) == 1 && menu.cargo.countItem(Items.OAK_PLANKS) == 0
                    && p.getInventory().countItem(Items.OAK_LOG) == 1, "Physical input usable");
            p.closeContainer();
            p.setData(BUILD, new Settings(1, 1, EXCHANGE, 10));
            Building.refill(p, new ItemStack(Items.DIRT), 0);
            t.assertTrue(p.getMainHandItem().isEmpty() && wallet.getEmc().equals(BALANCE)
                    && p.getData(BUILD).remaining() == 10, "No automatic debit");
            p.getInventory().setItem(9, new ItemStack(Items.DIRT));
            Building.refill(p, new ItemStack(Items.DIRT), 0);
            t.assertTrue(p.getMainHandItem().is(Items.DIRT) && wallet.getEmc().equals(BALANCE), "Move existing stock");
        }
        t.succeed();
    }

    public static void controllerLine(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        var data = TechnologyData.get(t.getLevel());
        data.unlock(p.getUUID(), Tech.PRESS);
        data.unlock(p.getUUID(), Tech.MIX);
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        var substrate = ItemInfo.fromItem(Items.BARRIER);
        var sheet = AllItems.COPPER_SHEET.get();
        t.assertTrue(Prices.of(p).value(substrate) == 0, "No EMC assigned to substrate");
        t.setBlock(BASE.south(), CreateEmc.CRATE.get());
        var box = t.getBlockEntity(BASE.south(), CrateEntity.class);
        box.claim(p);
        box.slots().set(CrateEntity.MODULE, ItemResource.of(CreateEmc.MODULE.get()), 1);
        box.slots().set(0, ItemResource.of(Items.COPPER_INGOT), 8);
        box.setStockTarget(new ItemStack(sheet));
        t.setBlock(BASE, AllBlocks.BASIN.get());
        var basin = t.getBlockEntity(BASE, BasinBlockEntity.class);
        var recipe = t.getLevel().getServer().getRecipeManager().byKey(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.RECIPE,
                net.minecraft.resources.Identifier.parse("create_emc:controller_fixture"))).orElseThrow().value();
        var result = ((BasinRecipe)recipe).getRollableResults().getFirst().getStack();
        var controller = ItemInfo.fromStack(result);
        t.assertTrue(!box.prices().routes(controller).isEmpty(), "Mixer route initially available");
        try (var ignored = new SourceFixture("minecraft:barrier,minecraft:paper,create:copper_sheet",
                "minecraft:barrier,minecraft:paper")) {
            p.getInventory().setItem(9, substrate.createStack().copyWithCount(3));
            request(menu, ADD, PLAYER, 0);
            request(menu, SET, 0, 4);
            request(menu, SOURCE, 0, CRAFT);
            var row = menu.quote.rows().getFirst();
            t.assertTrue(row.have() == 3 && row.external() == 1 && row.reason().equals(
                    Component.translatable("create_emc.planner.physical_only")), "Request one real substrate");
            menu.cargo.setItem(0, substrate.createStack());
            request(menu, SELECT, 0, 0);
            t.assertTrue(menu.quote.rows().getFirst().external() == 0, "Ready for trial");
            box.startOrder(0, 8);
            CrateMenuGameTests.stockTick(box);
            t.assertTrue(box.stockCount() == 8 && box.availableEmc() == 0, "Press eight real ingots");
            box.slots().set(1, ItemResource.of(p.getInventory().removeItem(9, 3)), 3);
            box.slots().set(2, ItemResource.of(menu.cargo.removeItem(0, 1)), 1);
            t.assertTrue(box.prices().exchange(controller) == 0 && box.prices().routes(controller).isEmpty()
                    && box.planner().acquire(box.snapshot(), result, 4, false) == null, "Final variant requires a physical mixer");
            try (var tx = Transaction.openRoot()) {
                for (int slot = 0; slot < 3; slot++) {
                    var input = box.automation(Direction.UP);
                    var item = input.getResource(slot);
                    int count = input.extract(slot, item, 64, tx);
                    basin.inputInventory.setStackInSlot(slot, item.toStack(count));
                }
                tx.commit();
            }
        }
        t.setBlock(BASE.above(2), AllBlocks.MECHANICAL_MIXER.get());
        t.setBlock(BASE.above(2).east(), AllBlocks.COGWHEEL.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        t.setBlock(BASE.above().east(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        var motor = t.getBlockEntity(BASE.above().east(), com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity.class);
        motor.generatedSpeed.setValue(128);
        basin.notifyChangeOfContents();
        t.succeedWhen(() -> {
            var output = basin.getOutputInventory().getStackInSlot(0);
            t.assertTrue(ItemStack.matches(result.copyWithCount(4), output), "Four correct custom controllers, got " + output);
            t.assertTrue(!BasinRecipe.match(basin, recipe) && box.snapshot().stock().isEmpty()
                    && p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc().equals(BALANCE),
                    "No fifth cycle, no personal EMC");
        });
    }

    public static void presetController(GameTestHelper t) {
        var p = wearer(t);
        var menu = openKits(p);
        t.assertTrue(Prices.of(p).exchange(ItemInfo.fromItem(Items.BARRIER)) == 0, "Test substrate has no price");
        p.getInventory().setItem(9, new ItemStack(Items.BARRIER, 3));
        p.getInventory().setItem(10, new ItemStack(AllItems.COPPER_SHEET.get(), 8));
        request(menu, ADD, PLAYER, 0);
        request(menu, ADD, PLAYER + 1, 0);
        request(menu, SET, 0, 4);
        request(menu, SOURCE, 0, CRAFT);
        var row = menu.quote.rows().getFirst();
        t.assertTrue(row.have() == 3 && row.external() == 1 && row.available() == 0, "T09 missing one substrate");
        menu.cargo.setItem(0, new ItemStack(Items.BARRIER));
        request(menu, SELECT, 0, 0);
        t.assertTrue(menu.quote.rows().stream().allMatch(r -> r.external() == 0 && r.available() == 0), "All stock present");
        t.setBlock(BASE, AllBlocks.BASIN.get());
        var basin = t.getBlockEntity(BASE, BasinBlockEntity.class);
        basin.inputInventory.setStackInSlot(0, p.getInventory().removeItem(9, 3));
        basin.inputInventory.setStackInSlot(1, menu.cargo.removeItem(0, 1));
        basin.inputInventory.setStackInSlot(2, p.getInventory().removeItem(10, 8));
        var recipe = t.getLevel().getServer().getRecipeManager().byKey(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.RECIPE,
                net.minecraft.resources.Identifier.parse("create_emc:controller_fixture"))).orElseThrow().value();
        for (int n = 0; n < 4; n++) t.assertTrue(BasinRecipe.apply(basin, recipe), "Process a controller");
        var output = basin.getOutputInventory().getStackInSlot(0);
        t.assertTrue(output.is(Items.PAPER) && output.getCount() == 4 && output.has(DataComponents.CUSTOM_DATA)
                && output.get(DataComponents.CUSTOM_DATA).copyTag().getIntOr("controller", 0) == 122, "Four exact controllers");
        t.assertTrue(!BasinRecipe.apply(basin, recipe) && p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).getEmc().equals(BALANCE),
                "No fifth controller or personal charge");
        t.succeed();
    }

    public static void buildingSession(GameTestHelper t) {
        var p = wearer(t);
        var m = new BackpackMenu(4, p.getInventory(), WORN, 123);
        p.containerMenu = m;
        m.action(p, new BackpackNetwork.Action(123, 1, BackpackNetwork.VIEW, 2, 0));
        var good = new Settings(1, 8, EXCHANGE, 100);
        m.configure(p, new BackpackNetwork.Configure(123, 2, new Settings(512, 0, 3, -1)));
        m.configure(p, new BackpackNetwork.Configure(124, 3, good));
        t.assertTrue(p.getData(BUILD).equals(Settings.OFF), "Invalid settings and stale menu rejected");
        m.configure(p, new BackpackNetwork.Configure(123, 3, good));
        m.configure(p, new BackpackNetwork.Configure(123, 3, Settings.OFF));
        t.assertTrue(p.getData(BUILD).equals(good), "Duplicate ignored");
        m.configure(p, new BackpackNetwork.Configure(123, 4, Settings.OFF));
        t.assertTrue(p.getData(BUILD).equals(Settings.OFF), "Stop");
        t.succeed();
    }
}
