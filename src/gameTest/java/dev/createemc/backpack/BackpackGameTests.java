package dev.createemc.backpack;

import static dev.createemc.backpack.BackpackMenu.*;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.TransmutationContainer;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import com.yaskulsky.equivox.gameObjs.container.slots.transmutation.SlotConsume;
import com.yaskulsky.equivox.gameObjs.registries.PEDataComponentTypes;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.RecipeTestInputs;
import dev.createemc.tech.*;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

public final class BackpackGameTests {
    private static ItemStack roundTrip(ItemStack stack, net.minecraft.core.HolderLookup.Provider registry) {
        var ops = registry.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
        return ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, stack).getOrThrow()).getOrThrow();
    }

    private static ServerPlayer user(GameTestHelper test) {
        var p = FakePlayerFactory.get(test.getLevel(), new GameProfile(UUID.randomUUID(), "BackpackTest"));
        p.getInventory().setItem(0, CreateEmc.BACKPACK.toStack());
        p.containerMenu = new BackpackMenu(3, p.getInventory(), 0, 123);
        return p;
    }

    public static void mechanicalOnlyAndPersonalPrice(GameTestHelper t) {
        var level = t.getLevel();
        var recipe = (MechanicalCraftingRecipe)level.getServer().getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, CreateEmc.BACKPACK.getId())).orElseThrow().value();
        var parts = recipe.getPattern().ingredients();
        t.assertTrue(recipe.getPattern().width() == 5 && recipe.getPattern().height() == 5 && parts.stream().filter(i -> !i.isEmpty()).count() == 21, "Crafter shape");
        t.assertTrue(parts.get(12).orElseThrow().test(com.yaskulsky.equivox.gameObjs.registries.PEItems.TRANSMUTATION_TABLET.get().getDefaultInstance()), "Portable tablet");
        var cells = RecipeTestInputs.samples(recipe, level);
        t.assertFalse(recipe.matches(CraftingInput.of(5, 5, cells), level), "No vanilla craft");
        var star = cells.get(11).copy();
        star.set(PEDataComponentTypes.STORED_EMC.get(), 1L);
        t.assertFalse(parts.get(11).orElseThrow().test(star) || parts.get(13).orElseThrow().test(star), "Reject charged stars");
        star.set(PEDataComponentTypes.STORED_EMC.get(), 0L);
        t.assertTrue(parts.get(11).orElseThrow().test(star), "Allow drained star");
        CustomData.update(DataComponents.CUSTOM_DATA, star,
                tag -> tag.putInt("create_emc:remainder", 1));
        t.assertFalse(parts.get(11).orElseThrow().test(star), "Reject even fractional stored charge");
        var crate = CreateEmc.CRATE_ITEM.toStack();
        crate.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND))));
        t.assertFalse(parts.get(17).orElseThrow().test(crate), "Reject loaded crates");
        var pack = CreateEmc.BACKPACK.toStack();
        var p = user(t);
        t.assertTrue(pack.has(DataComponents.DAMAGE_RESISTANT) && pack.getMaxStackSize() == 1 && !pack.isDamageableItem() && pack.getRarity() == Rarity.EPIC, "Properties");
        t.assertTrue(Prices.of(p).stack(pack) == 0, "Mechanical skill required");
        TechnologyData.get(level).unlock(p.getUUID(), Tech.MECHANICAL);
        var prices = Prices.of(p);
        t.assertTrue(prices.routes(ItemInfo.fromStack(pack)).isEmpty(), "No automatic production");
        var all = UUID.randomUUID();
        TechnologyData.get(level).unlock(all, Tech.ALL);
        var complete = Prices.get(level, all);
        long materials = cells.stream().mapToLong(complete::stack).sum();
        t.assertTrue(prices.stack(pack) > 0 && prices.sell(pack) > 0 && prices.stack(pack) == materials,
                "Mechanical price " + prices.stack(pack) + " expected " + materials);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        menu.setCarried(pack.copy());
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().isEmpty() && wallet.hasKnowledge(pack), "Learn empty pack");
        wallet.setEmc(BigInteger.valueOf(materials));
        t.assertTrue(menu.order(p, ItemInfo.fromStack(pack), CURSOR, true) == 1
                && ItemStack.matches(menu.getCarried(), pack) && wallet.getEmc().signum() == 0, "Buy empty shell only");
        pack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(CreateEmc.MODULE.toStack())));
        t.assertTrue(prices.stack(pack) == 0 && prices.sell(pack) == 0, "No duplication or accidental recycling");
        menu.setCarried(pack.copy());
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        t.assertTrue(ItemStack.matches(menu.getCarried(), pack), "Loaded pack remains on cursor");
        t.succeed();
    }

    public static void sharedBalanceAndStaleOrders(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var dirt = ItemInfo.fromItem(Items.DIRT);
        wallet.addKnowledge(dirt);
        wallet.setEmc(BigInteger.valueOf(64));
        menu.setCarried(new ItemStack(Items.DIRT, 48));
        t.assertTrue(menu.order(p, dirt, CURSOR, false) == 16 && menu.getCarried().getCount() == 64, "Fill cursor");
        t.assertValueEqual(wallet.getEmc(), BigInteger.valueOf(48), "Partial charge");
        t.assertTrue(menu.order(p, dirt, CURSOR, false) == 0 && menu.order(p, dirt, HOTBAR, true) == 0, "No space or locked slot");
        t.assertTrue(menu.order(p, dirt, 1, true) == 1 && menu.getSlot(1).hasItem(), "Deliver to grid");
        t.assertTrue(menu.order(p, dirt, HOTBAR + 2, true) == 1 && p.getInventory().getItem(2).is(Items.DIRT), "Deliver to hotbar");
        p.getInventory().setItem(0, CreateEmc.BACKPACK.toStack());
        t.assertTrue(menu.order(p, dirt, SHIFT, false) == 0 && !menu.stillValid(p), "Reject swapped pack");
        t.assertValueEqual(wallet.getEmc(), BigInteger.valueOf(46), "No double charge");
        t.succeed();
    }

    public static void storageCraftAndEquip(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        menu.storageView = true;
        var tool = new ItemStack(Items.IRON_PICKAXE);
        tool.setDamageValue(15);
        tool.set(DataComponents.CUSTOM_NAME, Component.literal("Workshop"));
        menu.setCarried(tool.copy());
        menu.clicked(STORAGE + 26, 0, ContainerInput.PICKUP, p);
        var copy = roundTrip(menu.bag, p.registryAccess());
        t.assertTrue(ItemStack.matches(copy.get(DataComponents.CONTAINER).getTemplateInSlot(26).orElseThrow().create(), tool), "Save components");
        t.assertFalse(menu.getSlot(STORAGE).mayPlace(CreateEmc.BACKPACK.toStack()), "No nesting");
        menu.getSlot(1).set(new ItemStack(Items.OAK_LOG, 2));
        menu.clicked(0, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().is(Items.OAK_PLANKS) && menu.getCarried().getCount() == 4, "Manual crafting");
        menu.removed(p);
        menu.removed(p);
        t.assertTrue(p.getInventory().countItem(Items.OAK_LOG) == 1 && p.getInventory().countItem(Items.OAK_PLANKS) == 4, "Return grid once");
        p.getInventory().setItem(38, new ItemStack(Items.IRON_CHESTPLATE));
        t.assertTrue(EnergyBackpack.equip(p, 0) && p.getData(EnergyBackpack.BACK) == menu.bag, "Wear the complete bag");
        t.assertTrue(p.getInventory().getItem(38).is(Items.IRON_CHESTPLATE), "Chest armor untouched");
        p.getInventory().setItem(0, CreateEmc.BACKPACK.toStack());
        t.assertFalse(EnergyBackpack.equip(p, 0), "One back slot");
        t.assertTrue(EnergyBackpack.equip(p, -1) && p.getInventory().countItem(CreateEmc.BACKPACK.get()) == 2, "Unequip");
        t.succeed();
    }

    public static void automaticBatchAndRemoval(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var planks = ItemInfo.fromItem(Items.OAK_PLANKS);
        menu.cargo.setItem(0, new ItemStack(Items.OAK_LOG));
        t.assertTrue(menu.order(p, planks, CURSOR, false) == 0, "Module required");
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        t.assertTrue(menu.order(p, planks, CURSOR, true) == 1, "One from four");
        t.assertTrue(wallet.hasKnowledge(planks) && menu.cargo.countItem(Items.OAK_PLANKS) == 3, "Learn and preserve surplus");
        menu.cargo.setItem(27, ItemStack.EMPTY);
        t.assertTrue(wallet.hasKnowledge(planks) && wallet.getEmc().signum() == 0, "Retain knowledge");
        t.succeed();
    }

    private static BackpackMenu fullWithLogs(ServerPlayer p, int logs) {
        var menu = (BackpackMenu)p.containerMenu;
        for (int i = 1; i < 36; i++) p.getInventory().setItem(i, new ItemStack(Items.BEDROCK, 64));
        for (int i = 1; i < 27; i++) menu.cargo.setItem(i, new ItemStack(Items.BEDROCK, 64));
        menu.cargo.setItem(0, new ItemStack(Items.OAK_LOG, logs));
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        return menu;
    }

    public static void noSpaceNoLearningOrConsumption(GameTestHelper t) {
        var p = user(t);
        var menu = fullWithLogs(p, 2);
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var planks = ItemInfo.fromItem(Items.OAK_PLANKS);
        wallet.setEmc(BigInteger.TEN);
        t.assertTrue(menu.order(p, planks, CURSOR, true) == 0, "Surplus cannot fit");
        t.assertTrue(!wallet.hasKnowledge(planks) && menu.cargo.countItem(Items.OAK_LOG) == 2
                && menu.getCarried().isEmpty() && wallet.getEmc().equals(BigInteger.TEN), "Atomic failure");
        t.succeed();
    }

    public static void backpackRetriesRecipeWithoutBottle(GameTestHelper t) {
        var p = user(t);
        var menu = fullWithLogs(p, 1);
        menu.cargo.setItem(0, new ItemStack(Items.HONEY_BOTTLE, 2));
        menu.cargo.setItem(1, new ItemStack(Items.DEBUG_STICK));
        var item = ItemInfo.fromItem(Items.COMMAND_BLOCK);
        var shop = new Fabrication(menu, p, p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY), Prices.of(p));
        var preview = shop.preview(item, 1);
        t.assertTrue(preview != null && preview.materials().containsKey(ItemInfo.fromItem(Items.DEBUG_STICK)), "Preview a packable recipe");
        t.assertTrue(menu.order(p, item, CURSOR, true) == 1 && menu.getCarried().is(Items.COMMAND_BLOCK)
                && menu.cargo.countItem(Items.HONEY_BOTTLE) == 2 && menu.cargo.countItem(Items.DEBUG_STICK) == 0,
                "Retry another recipe when a glass bottle cannot fit");
        t.succeed();
    }

    public static void fullBagCanDeliverWholeBatchesToCursor(GameTestHelper t) {
        var p = user(t);
        var menu = fullWithLogs(p, 4);
        var planks = ItemInfo.fromItem(Items.OAK_PLANKS);
        menu.setCarried(new ItemStack(Items.OAK_PLANKS, 54));
        t.assertValueEqual(menu.order(p, planks, CURSOR, true), 0, "One plank leaves no space for three spares");
        t.assertValueEqual(menu.order(p, planks, CURSOR, false), 8, "Ten free spaces can hold two complete batches");
        t.assertValueEqual(menu.getCarried().getCount(), 62, "Do not discard the surplus of a third batch");
        t.assertValueEqual(menu.cargo.countItem(Items.OAK_LOG), 2, "Use exactly two logs");
        t.assertValueEqual(menu.cargo.countItem(Items.OAK_PLANKS), 0, "No unaccounted output");
        t.succeed();
    }

    public static void shiftCraftCanFreeItsOwnDestination(GameTestHelper t) {
        var p = user(t);
        var menu = fullWithLogs(p, 3);
        menu.getSlot(PLAYER).set(menu.cargo.removeItemNoUpdate(0));
        menu.cargo.setItem(0, new ItemStack(Items.BEDROCK, 64));
        var planks = ItemInfo.fromItem(Items.OAK_PLANKS);
        t.assertValueEqual(menu.order(p, planks, SHIFT, false), 12, "Only using all three logs frees the delivery slot");
        t.assertTrue(ItemStack.matches(menu.getSlot(PLAYER).getItem(), new ItemStack(Items.OAK_PLANKS, 12)),
                "Deliver into the vacated slot");
        t.assertTrue(p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).hasKnowledge(planks), "Learn delivered planks");
        t.succeed();
    }

    public static void fullBagFallsBackToPaidExchangeWithoutLosingMaterials(GameTestHelper t) {
        var p = user(t);
        var menu = fullWithLogs(p, 2);
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var planks = ItemInfo.fromItem(Items.OAK_PLANKS);
        var unit = BigInteger.valueOf(Prices.of(p).exchange(planks));
        t.assertTrue(unit.signum() > 0 && wallet.addKnowledge(planks), "Known planks have a direct quote");
        wallet.setEmc(unit.subtract(BigInteger.ONE));
        t.assertValueEqual(menu.order(p, planks, CURSOR, true), 0, "No space for spares and insufficient EMC");
        t.assertValueEqual(wallet.getEmc(), unit.subtract(BigInteger.ONE), "Failed exchange keeps the wallet");
        wallet.setEmc(unit);
        t.assertValueEqual(menu.order(p, planks, CURSOR, true), 1, "Buy one when a batch cannot fit");
        t.assertTrue(wallet.getEmc().signum() == 0 && menu.cargo.countItem(Items.OAK_LOG) == 2
                && ItemStack.matches(menu.getCarried(), new ItemStack(Items.OAK_PLANKS)), "No double payment");
        t.succeed();
    }

    public static void staleCatalogCannotSpendAfterForgetting(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var dirt = ItemInfo.fromItem(Items.DIRT);
        wallet.addKnowledge(dirt);
        wallet.setEmc(BigInteger.TEN);
        menu.broadcastChanges();
        t.assertTrue(wallet.removeKnowledge(dirt), "Remove the only catalog item");
        menu.action(p, new BackpackNetwork.Action(menu.session, 1, BackpackNetwork.ONE, 0, CURSOR));
        t.assertTrue(menu.getCarried().isEmpty() && wallet.getEmc().equals(BigInteger.TEN), "Stale offer cannot bill");
        wallet.addKnowledge(ItemInfo.fromItem(Items.DIAMOND));
        wallet.setEmc(BigInteger.valueOf(10000));
        menu.broadcastChanges();
        menu.action(p, new BackpackNetwork.Action(menu.session, 2, BackpackNetwork.ONE, 0, CURSOR));
        t.assertTrue(menu.getCarried().isEmpty() && wallet.getEmc().equals(BigInteger.valueOf(10000)),
                "A new item cannot inherit the old catalog index");
        menu.action(p, new BackpackNetwork.Action(menu.session, 3, BackpackNetwork.ONE, 1, CURSOR));
        t.assertTrue(menu.getCarried().is(Items.DIAMOND) && wallet.getEmc().intValueExact() == 1808,
                "A fresh order uses the new index and current price");
        t.succeed();
    }

    public static void processCreditsSurviveReopeningAndStayProtected(GameTestHelper t) {
        var p = user(t);
        var first = (BackpackMenu)p.containerMenu;
        TechnologyData.get(t.getLevel()).unlock(p.getUUID(), Tech.ALL);
        first.cargo.setItem(27, CreateEmc.MODULE.toStack());
        first.cargo.setItem(0, AllItems.ZINC_INGOT.asStack());
        first.cargo.setItem(1, new ItemStack(Items.COPPER_INGOT));
        first.cargo.setItem(2, new ItemStack(Items.CHARCOAL));
        var brass = ItemInfo.fromItem(AllItems.BRASS_INGOT.get());
        t.assertValueEqual(first.order(p, brass, CURSOR, true), 1, "First heated batch");
        var registry = p.registryAccess();
        var credits = ProcessCredits.read(first.bag, registry);
        t.assertFalse(credits.isEmpty(), "Retain unused fuel");
        first.cargo.removeItem(27, 1);
        first.cargo.removeItem(0, 64);
        t.assertTrue(first.cargo.isEmpty() && payout(Prices.of(p), first.bag) == 0, "Fuel alone protects the bag from resale");
        first.removed(p);
        var copy = roundTrip(first.bag, registry);
        p.getInventory().setItem(0, copy);
        var second = new BackpackMenu(4, p.getInventory(), 0, 124);
        p.containerMenu = second;
        t.assertValueEqual(ProcessCredits.read(copy, registry), credits, "Exact fractional credit across save/load");
        second.cargo.setItem(27, CreateEmc.MODULE.toStack());
        second.cargo.setItem(0, AllItems.ZINC_INGOT.asStack());
        second.cargo.setItem(1, new ItemStack(Items.COPPER_INGOT));
        t.assertValueEqual(second.order(p, brass, CURSOR, true), 1, "Reused fuel without any EMC or new charcoal");
        t.assertFalse(ProcessCredits.read(copy, registry).equals(credits), "Second batch spent part of the credit");
        t.succeed();
    }

    public static void recursiveManufactureAndBook(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        menu.setCarried(Tech.PRESS.book.toStack());
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        t.assertTrue((Prices.of(p).mask & Tech.PRESS.bit()) != 0 && menu.getCarried().isEmpty(), "Learn pressing");
        menu.cargo.setItem(27, CreateEmc.MODULE.toStack());
        menu.cargo.setItem(0, new ItemStack(Items.OAK_LOG));
        var table = ItemInfo.fromItem(Items.CRAFTING_TABLE);
        t.assertTrue(menu.order(p, table, SHIFT, true) == 1 && p.getInventory().countItem(Items.CRAFTING_TABLE) == 1,
                "Log to planks to workbench");
        t.assertTrue(wallet.hasKnowledge(table) && wallet.hasKnowledge(new ItemStack(Items.OAK_PLANKS)), "Learn intermediates");
        menu.cargo.setItem(0, new ItemStack(Items.IRON_INGOT));
        var sheet = ItemInfo.fromItem(com.simibubi.create.AllItems.IRON_SHEET.get());
        t.assertTrue(menu.order(p, sheet, CURSOR, true) == 1 && wallet.hasKnowledge(sheet), "Press a sheet");
        t.succeed();
    }

    public static void exchangeRequiresRealResaleValue(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        menu.setCarried(Tech.PRESS.book.toStack());
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 1, false, CURSOR, true, menu.getCarried().copy()));
        t.assertTrue(menu.getCarried().is(Tech.PRESS.book.get()) && wallet.getEmc().signum() == 0
                && Prices.of(p).mask == 0, "No EMC, no deposit or implicit book use");
        menu.setCarried(new ItemStack(Items.DIRT, 16));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 2, false, RECYCLE, false, menu.getCarried().copy()));
        t.assertTrue(menu.getCarried().isEmpty() && wallet.getEmc().intValueExact() == 16
                && wallet.hasKnowledge(new ItemStack(Items.DIRT)), "Deposit and learn");
        TechnologyData.get(t.getLevel()).unlock(p.getUUID(), Tech.ALL);
        var slab = new ItemStack(Items.BLACKSTONE_SLAB, 4);
        t.assertValueEqual(Prices.of(p).stack(slab), 0L, "Sub-unit purchase is unavailable");
        menu.getSlot(PLAYER).set(slab);
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 3, false, PLAYER, false, slab.copy()));
        t.assertTrue(!menu.getSlot(PLAYER).hasItem() && wallet.getEmc().intValueExact() == 24,
                "Backpack pays native 2 EMC per slab independently of the purchase quote");
        t.succeed();
    }

    public static void pickupNeverSells(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        for (var item : List.of(new ItemStack(Items.DIRT, 7), new ItemStack(Items.IRON_PICKAXE), Tech.PRESS.book.toStack())) {
            menu.getSlot(PLAYER).set(item.copy());
            menu.clicked(PLAYER, 0, ContainerInput.PICKUP, p);
            t.assertTrue(ItemStack.matches(menu.getCarried(), item) && wallet.getEmc().signum() == 0, "Ordinary pickup");
            menu.clicked(PLAYER, 0, ContainerInput.PICKUP, p);
        }
        menu.setCarried(Tech.PRESS.book.toStack());
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        menu.setCarried(Tech.PRESS.book.toStack());
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().is(Tech.PRESS.book.get()) && (Prices.of(p).mask & Tech.PRESS.bit()) != 0,
                "Only the first book is consumed");
        t.succeed();
    }

    public static void quickMovesFollowActiveTab(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        menu.getSlot(PLAYER).set(new ItemStack(Items.DIRT, 16));
        menu.clicked(PLAYER, 0, ContainerInput.QUICK_MOVE, p);
        t.assertTrue(menu.getSlot(PLAYER).hasItem() && wallet.getEmc().signum() == 0, "Unverified quick moves never sell");
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 1, false, PLAYER, false, menu.getSlot(PLAYER).getItem().copy()));
        t.assertTrue(!menu.getSlot(PLAYER).hasItem() && menu.cargo.isEmpty() && wallet.getEmc().intValueExact() == 16,
                "Exchange quick move must credit the wallet exactly once");
        menu.getSlot(HOTBAR + 1).set(Tech.PRESS.book.toStack());
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 2, false, HOTBAR + 1, false, Tech.PRESS.book.toStack()));
        t.assertTrue(menu.getSlot(HOTBAR + 1).hasItem() && menu.cargo.isEmpty() && Prices.of(p).mask == 0,
                "No payout must not fall back to storage or learning");
        menu.action(p, new BackpackNetwork.Action(menu.session, 3, BackpackNetwork.VIEW, 1, 0));
        menu.getSlot(PLAYER).set(new ItemStack(Items.DIRT, 12));
        menu.clicked(PLAYER, 0, ContainerInput.QUICK_MOVE, p);
        menu.clicked(HOTBAR + 1, 0, ContainerInput.QUICK_MOVE, p);
        t.assertTrue(menu.cargo.countItem(Items.DIRT) == 12 && menu.cargo.getItem(1).is(Tech.PRESS.book.get())
                && wallet.getEmc().intValueExact() == 16, "Storage must transfer valued and unvalued items");
        menu.clicked(STORAGE, 0, ContainerInput.QUICK_MOVE, p);
        t.assertTrue(p.getInventory().countItem(Items.DIRT) == 12 && menu.cargo.countItem(Items.DIRT) == 0
                && wallet.getEmc().intValueExact() == 16, "Withdraw from physical storage");
        t.succeed();
    }

    public static void rejectStaleAndDuplicateSales(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var slot = menu.getSlot(HOTBAR + 1);
        slot.set(new ItemStack(Items.DIRT, 5));
        var one = new BackpackNetwork.Transfer(menu.session, 1, false, slot.index, true, slot.getItem().copy());
        menu.transfer(p, one);
        menu.transfer(p, one);
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 2, false, slot.index, true, one.expected()));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session + 1, 3, false, slot.index, false, slot.getItem().copy()));
        var renamed = slot.getItem().copy();
        renamed.set(DataComponents.CUSTOM_NAME, Component.literal("Different"));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 3, false, slot.index, false, renamed));
        t.assertTrue(slot.getItem().getCount() == 4 && wallet.getEmc().intValueExact() == 1 && menu.cargo.isEmpty(),
                "A second release, old count, different data or session must not sell");
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 4, false, slot.index, false, slot.getItem().copy()));
        t.assertTrue(!slot.hasItem() && wallet.getEmc().intValueExact() == 5 && menu.cargo.isEmpty(), "Sell actual remainder");
        t.succeed();
    }

    public static void hiddenSlotsAndDelayedClicksAreInert(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        wallet.setEmc(BigInteger.TEN);
        wallet.addKnowledge(new ItemStack(Items.DIRT));
        menu.broadcastChanges();
        menu.cargo.setItem(0, new ItemStack(Items.DIRT, 4));
        menu.getSlot(PLAYER).set(new ItemStack(Items.DIRT, 6));
        menu.clicked(STORAGE, 0, ContainerInput.PICKUP, p);
        menu.clicked(STORAGE, 1, ContainerInput.SWAP, p);
        menu.clicked(STORAGE, 0, ContainerInput.QUICK_MOVE, p);
        t.assertTrue(menu.getCarried().isEmpty() && menu.cargo.countItem(Items.DIRT) == 4, "Hidden physical slots");
        menu.setCarried(new ItemStack(Items.DIRT));
        menu.clicked(PLAYER + 1, 0, ContainerInput.PICKUP_ALL, p);
        t.assertTrue(menu.getCarried().getCount() == 7 && menu.cargo.countItem(Items.DIRT) == 4, "No hidden pick-all");
        menu.action(p, new BackpackNetwork.Action(menu.session, 1, BackpackNetwork.VIEW, 1, 0));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 2, false, RECYCLE, false, menu.getCarried().copy()));
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        menu.action(p, new BackpackNetwork.Action(menu.session, 3, BackpackNetwork.ONE, 0, CURSOR));
        t.assertTrue(menu.getCarried().getCount() == 7 && wallet.getEmc().equals(BigInteger.TEN),
                "No stale deposits, consume slot or virtual withdrawals in storage");
        menu.clicked(PLAYER, 0, ContainerInput.PICKUP, p);
        menu.action(p, new BackpackNetwork.Action(menu.session, 4, BackpackNetwork.VIEW, 0, 0));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 5, true, PLAYER, false, menu.getSlot(PLAYER).getItem().copy()));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 6, false, STORAGE, false, menu.getSlot(STORAGE).getItem().copy()));
        t.assertTrue(menu.cargo.countItem(Items.DIRT) == 4 && p.getInventory().countItem(Items.DIRT) == 7
                && wallet.getEmc().equals(BigInteger.TEN), "No delayed storage click or sale from hidden cargo");
        t.succeed();
    }

    public static void rejectReplayedAndCrossSessionActions(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        wallet.addKnowledge(new ItemStack(Items.DIRT));
        wallet.setEmc(BigInteger.valueOf(64));
        menu.broadcastChanges();
        var buy = new BackpackNetwork.Action(menu.session, 1, BackpackNetwork.ONE, 0, CURSOR);
        menu.action(p, buy);
        menu.action(p, buy);
        menu.action(p, new BackpackNetwork.Action(801, 2, BackpackNetwork.ONE, 0, CURSOR));
        t.assertTrue(menu.getCarried().getCount() == 1 && wallet.getEmc().intValueExact() == 63, "Only one payment");
        menu.action(p, new BackpackNetwork.Action(menu.session, 2, BackpackNetwork.FAVORITE, 0, 0));
        t.assertTrue(p.getData(EnergyBackpack.STARS).size() == 1, "Star saved to player");
        t.succeed();
    }

    public static void starChargerUsesOnlyAvailableBalance(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var slot = menu.getSlot(CHARGER);
        wallet.setEmc(BigInteger.valueOf(37));
        menu.setCarried(new ItemStack(Items.DIRT, 3));
        menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().getCount() == 3 && !slot.hasItem() && wallet.getEmc().intValueExact() == 37,
                "Only Klein Stars may enter the charger");
        var star = PEItems.KLEIN_STAR_EIN.asStack();
        var holder = PEItems.KLEIN_STAR_EIN.get();
        star.set(DataComponents.CUSTOM_NAME, Component.literal("Power"));
        star.set(PEDataComponentTypes.STORED_EMC.get(), 5L);
        menu.setCarried(star.copy());
        menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().isEmpty() && holder.getStoredEmc(slot.getItem()) == 42 &&
                wallet.getEmc().signum() == 0 && menu.cargo.isEmpty(), "Charge up to the wallet balance");
        menu.getSlot(PLAYER).set(new ItemStack(Items.DIRT, 9));
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 1, false, PLAYER, false, menu.getSlot(PLAYER).getItem().copy()));
        menu.action(p, new BackpackNetwork.Action(menu.session, 2, BackpackNetwork.VIEW, 1, 0));
        menu.broadcastChanges();
        t.assertTrue(holder.getStoredEmc(slot.getItem()) == 42 && wallet.getEmc().intValueExact() == 9,
                "No further payment on sales, tab switches or sync");
        menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
        menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
        star.set(PEDataComponentTypes.STORED_EMC.get(), 51L);
        t.assertTrue(ItemStack.matches(star, slot.getItem()) && wallet.getEmc().signum() == 0, "Reinsert from storage");
        menu.removed(p);
        menu.removed(p);
        t.assertTrue(!slot.hasItem() && p.getInventory().countItem(holder) == 1
                && p.getInventory().getNonEquipmentItems().stream().anyMatch(stack -> ItemStack.matches(star, stack)), "Return named star exactly once");
        t.succeed();
    }

    public static void starCapacityAndFullWallet(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var slot = menu.getSlot(CHARGER);
        var funds = BigInteger.ONE.shiftLeft(80);
        for (var item : List.of(PEItems.KLEIN_STAR_EIN, PEItems.KLEIN_STAR_ZWEI, PEItems.KLEIN_STAR_DREI,
                PEItems.KLEIN_STAR_VIER, PEItems.KLEIN_STAR_SPHERE, PEItems.KLEIN_STAR_OMEGA)) {
            var star = item.asStack();
            long capacity = item.get().getMaximumEmc(star);
            long shell = Prices.of(p).stack(star);
            t.assertTrue(shell > 0, "Empty star has EMC");
            star.set(PEDataComponentTypes.STORED_EMC.get(), capacity - 7);
            wallet.setEmc(funds);
            menu.setCarried(star);
            menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
            t.assertTrue(item.get().getStoredEmc(slot.getItem()) == capacity && wallet.getEmc().equals(funds.subtract(BigInteger.valueOf(7))),
                    "Only pay for the last seven EMC");
            menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
            menu.clicked(CHARGER, 0, ContainerInput.PICKUP, p);
            t.assertTrue(wallet.getEmc().equals(funds.subtract(BigInteger.valueOf(7))), "Full star cannot overcharge");
            menu.clicked(CHARGER, 0, ContainerInput.QUICK_MOVE, p);
            t.assertTrue(!slot.hasItem() && p.getInventory().countItem(item.get()) == 1, "Shift returns to player without sale");
            var charged = p.getInventory().getNonEquipmentItems().stream().filter(s -> s.is(item.get())).findFirst().orElseThrow();
            t.assertTrue(payout(Prices.of(p), charged) == shell + capacity, "Full charge and shell quoted once");
        }
        t.succeed();
    }

    public static void chargedStarMatchesTableResale(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        var wallet = p.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        var star = PEItems.KLEIN_STAR_EIN.asStack();
        long shell = payout(Prices.of(p), star);
        star.set(PEDataComponentTypes.STORED_EMC.get(), 137L);
        long total = shell + 137;
        t.assertTrue(shell > 0 && IEMCProxy.INSTANCE.getSellValue(star) == total, "Equivox shell plus 137 stored");
        var fire = new SlotConsume(new TransmutationInventory(p), 0, 0, 0);
        fire.set(star.copy());
        t.assertTrue(wallet.getEmc().longValueExact() == total, "Equivox table payout");
        menu.getSlot(PLAYER).set(star.copy());
        var sale = new BackpackNetwork.Transfer(menu.session, 1, false, PLAYER, false, star.copy());
        menu.transfer(p, sale);
        menu.transfer(p, sale);
        t.assertTrue(wallet.getEmc().longValueExact() == total * 2 && !menu.getSlot(PLAYER).hasItem(), "Inventory sale exactly once");
        menu.setCarried(star.copy());
        menu.transfer(p, new BackpackNetwork.Transfer(menu.session, 2, false, CURSOR, false, star.copy()));
        t.assertTrue(ItemStack.matches(menu.getCarried(), star) && wallet.getEmc().longValueExact() == total * 2,
                "Legacy grid deposit rejected");
        menu.clicked(RECYCLE, 0, ContainerInput.PICKUP, p);
        t.assertTrue(menu.getCarried().isEmpty() && wallet.getEmc().longValueExact() == total * 3,
                "Only the recycle slot pays for shell and charge");
        t.assertTrue(menu.order(p, ItemInfo.fromItem(star.getItem()), CURSOR, true) == 1
                && PEItems.KLEIN_STAR_EIN.get().getStoredEmc(menu.getCarried()) == 0, "Rebuy empty star only");
        star.set(PEDataComponentTypes.STORED_EMC.get(), Long.MAX_VALUE);
        t.assertTrue(payout(Prices.of(p), star) == 0, "Reject impossible charge");
        t.succeed();
    }

    public static void impossibleStarChargeCannotBeSoldAtTable(GameTestHelper t) {
        var p = user(t);
        var table = new TransmutationContainer(4, p.getInventory());
        var star = PEItems.KLEIN_STAR_EIN.asStack();
        long max = PEItems.KLEIN_STAR_EIN.get().getMaximumEmc(star);
        for (long stored : new long[]{max + 1, -1, Long.MIN_VALUE, Long.MAX_VALUE}) {
            star.set(PEDataComponentTypes.STORED_EMC.get(), stored);
            t.assertValueEqual(payout(Prices.of(p), star), 0L, "No backpack payout for " + stored);
            t.assertValueEqual(Prices.machineSale(t.getLevel(), star), 0L, "No automatic sale for " + stored);
            t.assertFalse(table.getSlot(0).mayPlace(star), "No input slot learning for " + stored);
            t.assertFalse(table.getSlot(9).mayPlace(star), "No fire slot sale for " + stored);
            table.getSlot(27).set(star.copy());
            table.quickMoveStack(p, 27);
            t.assertTrue(ItemStack.matches(table.getSlot(27).getItem(), star), "Shift sale preserves invalid star");
            t.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), 0L, "No credit for invalid charge");
        }
        t.assertFalse(table.transmutationInventory.provider.hasKnowledge(PEItems.KLEIN_STAR_EIN.asStack()),
                "Rejected stars must not teach their shell");
        star.set(PEDataComponentTypes.STORED_EMC.get(), max);
        t.assertTrue(table.getSlot(9).mayPlace(star), "Full star is still valid");
        table.getSlot(27).set(star.copy());
        table.quickMoveStack(p, 27);
        // Equivox routes holders to an available input slot before trying to sell them.
        t.assertTrue(!table.getSlot(27).hasItem() && ItemStack.matches(table.getSlot(0).getItem(), star),
                "Shift-click moves a valid star intact into the first input slot");
        t.assertValueEqual(table.transmutationInventory.provider.getEmc(), BigInteger.ZERO, "No sale on transfer");
        table.getSlot(9).set(table.getSlot(0).remove(1));
        t.assertValueEqual(table.transmutationInventory.provider.getEmc(), BigInteger.valueOf(Prices.of(p).sell(star)),
                "Fire slot pays for the shell and stored charge exactly once");
        t.succeed();
    }

    public static void wornPackDropsOnlyOnce(GameTestHelper t) {
        var p = user(t);
        var menu = (BackpackMenu)p.containerMenu;
        menu.cargo.setItem(0, new ItemStack(Items.DIAMOND, 3));
        menu.removed(p);
        EnergyBackpack.equip(p, 0);
        var drops = new ArrayList<net.minecraft.world.entity.item.ItemEntity>();
        var event = new net.neoforged.neoforge.event.entity.living.LivingDropsEvent(p, p.damageSources().generic(), drops, false);
        EnergyBackpack.onDeath(event);
        EnergyBackpack.onDeath(event);
        t.assertTrue(drops.size() == 1 && p.getData(EnergyBackpack.BACK).isEmpty()
                && drops.getFirst().getItem().get(DataComponents.CONTAINER).getTemplateInSlot(0).orElseThrow().count() == 3, "One loaded drop");
        t.succeed();
    }
}
