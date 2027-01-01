package dev.createemc.backpack;

import static dev.createemc.backpack.Building.*;
import static dev.createemc.backpack.EnergyBackpack.*;

import com.mojang.authlib.GameProfile;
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
