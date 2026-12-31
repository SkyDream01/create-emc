package dev.createemc;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import dev.createemc.tech.*;
import com.simibubi.create.content.schematics.SchematicItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.foundation.utility.CreatePaths;
import dev.createemc.cannon.CannonSupply;
import dev.createemc.cannon.EmcChecklist;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateMenu;
import dev.createemc.emc.Knowledge;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.api.capabilities.block_entity.IEmcStorage.EmcAction;
import moze_intel.projecte.gameObjs.block_entities.CondenserBlockEntity;
import moze_intel.projecte.gameObjs.block_entities.RelayMK1BlockEntity;
import moze_intel.projecte.gameObjs.registries.PEBlocks;
import moze_intel.projecte.gameObjs.registries.PEItems;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

@GameTestHolder(CreateEmc.ID)
@PrefixGameTestTemplate(false)
@net.neoforged.fml.common.EventBusSubscriber(modid = CreateEmc.ID)
public final class CrateGameTests {
    private static final BlockPos CRATE = new BlockPos(2, 1, 2);

    @net.neoforged.bus.api.SubscribeEvent
    public static void initializeEmc(ServerStartedEvent event) {
        // The headless server has no login sync. Map EMC before any test caches prices.
        if (Knowledge.value(ItemInfo.fromItem(Items.DIAMOND)) == 0)
            NeoForge.EVENT_BUS.post(new OnDatapackSyncEvent(event.getServer().getPlayerList(), null));
    }

    @GameTest(template = "crate_test")
    public static void invalidAutomationRequestsLeaveStockIntact(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var handler = crate.automation(Direction.DOWN);
        var stone = new ItemStack(Items.STONE, 12);
        crate.slots().setStackInSlot(0, stone.copy());
        Knowledge.learn(test.getLevel(), f.owner, Set.of(ItemInfo.fromItem(Items.DIAMOND)));
        crate.insertEmc(8192, EmcAction.EXECUTE);
        for (int count : new int[]{0, -1, Integer.MIN_VALUE}) {
            for (boolean simulate : new boolean[]{true, false}) {
                test.assertTrue(handler.extractItem(0, count, simulate).isEmpty(), "Reject non-positive physical extraction");
                test.assertTrue(handler.extractItem(CrateEntity.STORAGE, count, simulate).isEmpty(), "Reject non-positive exchange");
                test.assertTrue(ItemStack.matches(handler.getStackInSlot(0), stone), "Stock changed for amount " + count);
            }
        }
        test.assertValueEqual(crate.getStoredEmc(), 8192L, "No charge for rejected requests");
        test.assertFalse(handler.isItemValid(-1, stone), "Negative index is not a physical slot");
        test.assertTrue(handler.insertItem(-1, stone, false) == stone && handler.extractItem(-1, 1, false).isEmpty(),
                "Reject stale slot indices without throwing");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void invalidPlanningAmountsCannotCreateStock(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        var input = crate.snapshot();
        var planner = crate.planner();
        for (long count : new long[]{-1, Long.MIN_VALUE}) {
            test.assertTrue(planner.acquire(input, crate.target(), count, false) == null, "Reject negative demand");
            test.assertTrue(planner.acquire(input, crate.target(), count, true) == null, "Reject negative forecast");
        }
        test.assertTrue(planner.acquire(input, crate.target(), 0, false).stock().isEmpty(), "Zero is a no-op");
        test.assertTrue(input.stock().isEmpty(), "Planning preserves the original snapshot");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void durabilityReservationsRespectToolCount(GameTestHelper test) {
        var tool = new ItemStack(Items.IRON_PICKAXE);
        tool.setDamageValue(tool.getMaxDamage() - 3);
        var key = ItemInfo.fromStack(tool);
        var stock = new State(List.of(tool));
        for (long uses : new long[]{0, -1, -3, Long.MIN_VALUE}) {
            test.assertValueEqual(stock.useDurability(s -> s.is(Items.IRON_PICKAXE), uses), 0L, "Invalid uses " + uses);
            test.assertValueEqual(stock.stock(), java.util.Map.of(key, 1L), "Invalid demand must not create tools");
        }
        test.assertValueEqual(stock.useDurability(s -> s.is(Items.IRON_PICKAXE), 2), 2L, "Wear one tool");
        test.assertValueEqual(stock.useDurability(s -> s.is(Items.IRON_PICKAXE), Long.MAX_VALUE), 1L, "Only one use remains");
        test.assertTrue(stock.stock().isEmpty(), "Broken tool removed");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonIgnoresNonPositiveDemands(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        net.minecraft.world.level.block.entity.BarrelBlockEntity barrel = test.getBlockEntity(CRATE.east(2));
        barrel.setItem(0, new ItemStack(Items.STONE, 3));
        var stone = new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME);
        var estimate = CannonSupply.estimate(cannon, List.of(crate), List.of(
                new CannonSupply.Demand(stone, -2), new CannonSupply.Demand(stone, 0),
                new CannonSupply.Demand(stone, 4)));
        test.assertValueEqual(estimate.missing(), java.util.Map.of(ItemInfo.fromItem(Items.STONE), 1L),
                "Three real stones cannot fulfill a four-stone request");
        test.assertValueEqual(barrel.getItem(0).getCount(), 3, "Estimate must leave the barrel untouched");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void crateMenuPredictsSpecialSlotsLikeTheServer(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var server = new CrateMenu(1, player.getInventory(), crate);
        var client = new CrateMenu(1, player.getInventory());
        for (int slot : new int[]{0, CrateEntity.STAR, CrateEntity.MODULE, CrateEntity.TARGET}) {
            for (var stack : List.of(new ItemStack(Items.STONE, 64), PEItems.KLEIN_STAR_EIN.asStack(),
                    new ItemStack(CreateEmc.MODULE.get(), 4))) {
                test.assertValueEqual(client.getSlot(slot).mayPlace(stack), server.getSlot(slot).mayPlace(stack),
                        "Client admission for slot " + slot + " and " + stack);
                test.assertValueEqual(client.getSlot(slot).getMaxStackSize(stack), server.getSlot(slot).getMaxStackSize(stack),
                        "Client stack limit for slot " + slot);
            }
        }
        client.getSlot(CrateEntity.SLOTS).set(new ItemStack(Items.STONE, 8));
        client.quickMoveStack(player, CrateEntity.SLOTS);
        test.assertTrue(client.getSlot(0).getItem().getCount() == 8 && !client.getSlot(CrateEntity.STAR).hasItem(),
                "Shift-click predicts physical storage");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void fullCrateChargesForRemainingSpaceOnly(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var diamond = ItemInfo.fromItem(Items.DIAMOND);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        long unit = crate.prices().exchange(diamond);
        for (int i = 0; i < CrateEntity.STORAGE; i++) crate.slots().setStackInSlot(i, new ItemStack(Items.STONE, 64));
        crate.slots().setStackInSlot(0, new ItemStack(Items.DIAMOND, 62));
        crate.insertEmc(Long.MAX_VALUE, EmcAction.EXECUTE);
        test.assertValueEqual(crate.insertEmc(1, EmcAction.EXECUTE), 0L, "Full EMC buffer cannot overflow");
        test.assertTrue(crate.exchangeToStorage(true), "Fill last two spaces");
        test.assertFalse(crate.exchangeToStorage(false), "Reject exchange into full storage");
        test.assertValueEqual(total(crate, Items.DIAMOND), 64L, "Stack remains within its limit");
        test.assertValueEqual(crate.availableEmc(), Long.MAX_VALUE - 2 * unit, "Charge exactly twice");
        var menu = new CrateMenu(1, test.makeMockPlayer(GameType.SURVIVAL).getInventory(), crate);
        menu.broadcastChanges();
        test.assertValueEqual(menu.availableEmc(), crate.availableEmc(), "Expose full 64-bit balance");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonRechecksModuleAndReturnsExternalItems(GameTestHelper test) {
        var f = crate(test, Items.STICK);
        var crate = f.crate;
        var module = CreateEmc.MODULE.get().getDefaultInstance();
        crate.slots().setStackInSlot(CrateEntity.MODULE, module);
        crate.slots().setStackInSlot(0, new ItemStack(Items.OAK_PLANKS, 2));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        net.minecraft.world.level.block.entity.BarrelBlockEntity barrel = test.getBlockEntity(CRATE.east(2));
        barrel.setItem(0, new ItemStack(Items.STONE, 3));
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE, 2), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.STICK), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(crate), demands);
        test.assertTrue(shot.permits(demands.getLast()), "A module can supply sticks from planks");
        crate.slots().setStackInSlot(CrateEntity.MODULE, ItemStack.EMPTY);
        test.assertFalse(shot.commit(), "Cannot manufacture after the module is removed");
        test.assertValueEqual(barrel.getItem(0).getCount(), 3, "Roll back external extraction");
        test.assertValueEqual(total(crate, Items.OAK_PLANKS), 2L, "Keep physical ingredients");
        test.assertFalse(crate.learning().test(ItemInfo.fromItem(Items.STICK)), "Do not learn from failed shot");
        crate.slots().setStackInSlot(CrateEntity.MODULE, module);
        test.assertTrue(CannonSupply.planShot(cannon, List.of(crate), demands).commit(), "Supply after reinstall");
        test.assertValueEqual(barrel.getItem(0).getCount(), 1, "Consume exactly two stones");
        test.assertValueEqual(total(crate, Items.STICK), 3L, "Retain spare sticks");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void crateMigratesLegacySlotsAndExposesDoubleChestStorage(GameTestHelper test) {
        var crate = crate(test, Items.COBBLESTONE).crate;
        var registries = test.getLevel().registryAccess();
        var legacy = new ItemStackHandler(30);
        var star = PEItems.KLEIN_STAR_EIN.asStack();
        var module = CreateEmc.MODULE.get().getDefaultInstance();
        var target = new ItemStack(Items.STONE);
        legacy.setStackInSlot(26, new ItemStack(Items.IRON_INGOT, 64));
        legacy.setStackInSlot(27, star);
        legacy.setStackInSlot(28, module);
        legacy.setStackInSlot(29, target);
        var saved = new CompoundTag();
        saved.put("Items", legacy.serializeNBT(registries));
        saved.putBoolean("Running", true);
        crate.loadWithComponents(saved, registries);

        test.assertTrue(ItemStack.matches(crate.slots().getStackInSlot(CrateEntity.STAR), star), "Legacy star slot");
        test.assertTrue(ItemStack.matches(crate.slots().getStackInSlot(CrateEntity.MODULE), module), "Legacy module slot");
        test.assertTrue(ItemStack.matches(crate.target(), target) && crate.running(), "Legacy target and running state");
        test.assertValueEqual(total(crate, Items.IRON_INGOT), 64L, "Legacy storage");
        test.assertTrue(crate.slots().getStackInSlot(27).isEmpty(), "Expansion starts with empty storage slots");

        var automation = crate.automation(null);
        test.assertValueEqual(automation.getSlots(), 55, "54 physical slots and one virtual output");
        test.assertTrue(automation.insertItem(53, new ItemStack(Items.GOLD_INGOT, 64), false).isEmpty(),
                "Automation should be able to fill the last physical slot");
        crate.loadWithComponents(crate.saveWithoutMetadata(registries), registries);
        test.assertValueEqual(total(crate, Items.GOLD_INGOT), 64L, "Expanded storage survives a save and reload");
        test.assertTrue(crate.hasModule() && ItemStack.matches(crate.target(), target), "Current slots survive a save and reload");

        var menu = new CrateMenu(1, test.makeMockPlayer(GameType.SURVIVAL).getInventory(), crate);
        var first = menu.getSlot(0);
        for (int i = 0; i < 54; i++) {
            var slot = menu.getSlot(i);
            test.assertTrue(slot.x == first.x + i % 9 * 18 && slot.y == first.y + i / 9 * 18,
                    "One contiguous 9-by-6 grid at slot " + i);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void revisedRecipesUseNewIngredientsAndReturnTheStone(GameTestHelper test) {
        var level = test.getLevel();
        var stone = PEItems.PHILOSOPHERS_STONE.asStack();
        stone.set(DataComponents.CUSTOM_NAME, Component.literal("Catalyst"));
        CraftingInput crateInput = CraftingInput.of(3, 3, List.of(
                AllItems.BRASS_SHEET.asStack(), stone, AllItems.BRASS_SHEET.asStack(),
                AllBlocks.ANDESITE_CASING.asStack(), new ItemStack(PEBlocks.ALCHEMICAL_CHEST), AllBlocks.ANDESITE_CASING.asStack(),
                AllItems.BRASS_SHEET.asStack(), AllItems.PRECISION_MECHANISM.asStack(), AllItems.BRASS_SHEET.asStack()));
        var recipes = level.getRecipeManager();
        var crateRecipe = recipes.getRecipeFor(RecipeType.CRAFTING, crateInput, level).orElseThrow().value();
        test.assertTrue(crateRecipe.assemble(crateInput, level.registryAccess()).is(CreateEmc.CRATE_ITEM.get()), "Crate recipe output");
        var leftovers = crateRecipe.getRemainingItems(crateInput);
        test.assertTrue(ItemStack.matches(leftovers.get(1), stone), "The Philosopher's Stone is returned with its components");
        test.assertValueEqual(leftovers.stream().filter(stack -> !stack.isEmpty()).count(), 1L, "Only the stone is returned");

        CraftingInput moduleInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, AllItems.BRASS_SHEET.asStack(), ItemStack.EMPTY,
                AllItems.IRON_SHEET.asStack(), new ItemStack(Items.CRAFTER), AllItems.ELECTRON_TUBE.asStack(),
                ItemStack.EMPTY, AllItems.PRECISION_MECHANISM.asStack(), ItemStack.EMPTY));
        var moduleRecipe = recipes.getRecipeFor(RecipeType.CRAFTING, moduleInput, level).orElseThrow().value();
        test.assertTrue(moduleRecipe.assemble(moduleInput, level.registryAccess()).is(CreateEmc.MODULE.get()),
                "An iron sheet and electron tube match the module recipe");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void allSurvivalItemsHaveWorkingRecipes(GameTestHelper test) {
        var level = test.getLevel();
        var recipes = level.getRecipeManager();
        int checked = 0;
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals(CreateEmc.ID)) continue;
            var item = BuiltInRegistries.ITEM.get(id);
            var holder = recipes.byKey(id);
            if (item == Tech.ALL.book.get()) {
                test.assertTrue(holder.isEmpty(), "All-technologies book is creative only");
                continue;
            }
            test.assertTrue(holder.isPresent() && holder.get().value() instanceof CraftingRecipe, "Crafting recipe for " + id);
            var recipe = (CraftingRecipe) holder.get().value();
            var grid = new java.util.ArrayList<ItemStack>();
            for (var ingredient : recipe.getIngredients()) {
                if (ingredient.isEmpty()) grid.add(ItemStack.EMPTY);
                else {
                    test.assertTrue(ingredient.getItems().length > 0, "Missing ingredient for " + id);
                    grid.add(ingredient.getItems()[0].copy());
                }
            }
            while (grid.size() < 9) grid.add(ItemStack.EMPTY);
            var input = RecipeTestInputs.grid(recipe, grid);
            test.assertTrue(recipe.matches(input, level), "Working layout for " + id);
            test.assertTrue(ItemStack.matches(recipe.assemble(input, level.registryAccess()), item.getDefaultInstance()),
                    "One unmodified output for " + id);
            if (item instanceof net.minecraft.world.item.BlockItem) {
                var remaining = recipe.getRemainingItems(input);
                test.assertTrue(remaining.get(1).is(PEItems.PHILOSOPHERS_STONE.get())
                        && remaining.stream().filter(s -> !s.isEmpty()).count() == 1, "Return only the stone for " + id);
            }
            checked++;
        }
        test.assertValueEqual(checked, 19, "Five blocks, one backpack, one module and twelve technology books");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void creativeItemsUseTheDedicatedTab(GameTestHelper test) {
        var parameters = new CreativeModeTab.ItemDisplayParameters(test.getLevel().enabledFeatures(), false,
                test.getLevel().registryAccess());
        var tab = CreateEmc.CREATIVE_TAB.get();
        var redstone = BuiltInRegistries.CREATIVE_MODE_TAB.get(CreativeModeTabs.REDSTONE_BLOCKS);
        tab.buildContents(parameters);
        redstone.buildContents(parameters);
        test.assertValueEqual(tab.getDisplayItems().size(), 20, "Complete creative inventory");
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals(CreateEmc.ID)) continue;
            var stack = BuiltInRegistries.ITEM.get(id).getDefaultInstance();
            test.assertTrue(tab.contains(stack), "Missing from the EMC tab " + id);
            test.assertFalse(redstone.contains(stack), "Unexpected redstone tab entry " + id);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void emcBookFormatsCountsAndPaginatesLikeCreate(GameTestHelper test) {
        crate(test, Items.IRON_INGOT);
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var checklist = new EmcChecklist(test.getBlockEntity(CRATE.east()));
        checklist.require(new ItemRequirement(ItemUseType.CONSUME, List.of(new ItemStack(Items.IRON_INGOT, 175),
                new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.DIAMOND), new ItemStack(Items.EMERALD),
                new ItemStack(Items.REDSTONE), new ItemStack(Items.LAPIS_LAZULI), new ItemStack(Items.DIRT),
                new ItemStack(Items.COBBLESTONE))));
        var pages = checklist.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT).pages();
        var firstPage = pages.getFirst().raw();
        var ironEntry = firstPage.getSiblings().stream()
                .filter(line -> line.getString().endsWith("\n x175 | 2\u25A4 +47")).findFirst().orElseThrow();
        var parts = ironEntry.getSiblings();
        test.assertValueEqual(parts.get(0).getStyle().getColor(), TextColor.fromLegacyFormat(ChatFormatting.BLUE), "Item name color");
        test.assertValueEqual(parts.get(1).getStyle().getColor(), TextColor.fromLegacyFormat(ChatFormatting.BLACK), "Count color");
        test.assertValueEqual(parts.get(2).getStyle().getColor(), TextColor.fromLegacyFormat(ChatFormatting.GRAY), "Stack breakdown color");
        var secondPage = pages.get(1).raw();
        test.assertValueEqual(secondPage.getSiblings().stream().filter(line -> line.getString().contains("\n x")).count(),
                5L, "Material entries on the second page");
        test.assertTrue(secondPage.getString().endsWith("\n >>>"), "The middle page should show the continuation marker");
        test.assertValueEqual(pages.size(), 3, "The book should contain just the EMC pages");
        test.assertFalse(pages.getLast().raw().getString().contains(">>>"), "The last EMC page should end the book");
        var clipboard = checklist.createWrittenClipboard().get(AllDataComponents.CLIPBOARD_CONTENT);
        test.assertValueEqual(clipboard.pages().size(), 2, "The clipboard should contain just the EMC pages");
        test.setBlock(CRATE, Blocks.AIR);
        test.assertFalse(checklist.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT).pages().getFirst().raw()
                .getString().contains("create_emc.checklist.title"), "A cannon without an energy crate should keep Create's checklist");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void wirelessConversionExpandsToBaseIngredients(GameTestHelper test) {
        Item linked = BuiltInRegistries.ITEM.getOptional(ResourceLocation.fromNamespaceAndPath("create_connected", "linked_transmitter"))
                .orElse(Items.STRUCTURE_VOID);
        if (linked != Items.STRUCTURE_VOID) {
            var recipes = test.getLevel().getRecipeManager();
            for (String variant : List.of("linked_transmitter", "redstone_link")) {
                var recipe = ResourceLocation.fromNamespaceAndPath("create_connected", "crafting/kinetics/" + variant + "_from_conversion");
                test.assertTrue(recipes.byKey(recipe).isPresent(), "Create: Connected's conversion recipe must be available: " + recipe);
            }
        }
        CrateEntity crate = crate(test, linked).crate;
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        Item terminal = AllBlocks.REDSTONE_LINK.get().asItem();
        Item coil = AllItems.TRANSMITTER.get();
        Item casing = AllBlocks.ANDESITE_CASING.get().asItem();
        Item plate = AllItems.COPPER_SHEET.get();
        var missing = crate.planner().acquire(crate.snapshot(), new ItemStack(linked), 1, true).missing();
        test.assertValueEqual(missing.getOrDefault(ItemInfo.fromItem(casing), 0L), 1L, "Andesite casing required for the direct terminal recipe");
        test.assertValueEqual(missing.getOrDefault(ItemInfo.fromItem(plate), 0L), 3L, "Copper sheets required to craft the coil");
        test.assertFalse(missing.containsKey(ItemInfo.fromItem(linked)) || missing.containsKey(ItemInfo.fromItem(terminal))
                || missing.containsKey(ItemInfo.fromItem(coil)), "The forecast should expand the wireless parts");

        State materials = new State(List.of(new ItemStack(plate, 3), new ItemStack(Items.LIGHTNING_ROD),
                new ItemStack(Items.REDSTONE), new ItemStack(casing), new ItemStack(linked)));
        State plan = crate.planner().craftOnce(materials, new ItemStack(linked));
        test.assertTrue(plan != null, "The controller must be craftable from its base ingredients");
        test.assertValueEqual(plan.stock().get(ItemInfo.fromItem(linked)), 2L, "Crafting must add to stock rather than recycle the existing transmitter");
        test.assertValueEqual(plan.stock().get(ItemInfo.fromItem(terminal)), 1L, "One terminal left from the two-item recipe");
        test.succeed();
    }

    @GameTest(template = "crate_test", timeoutTicks = 180)
    public static void cannonResumesAfterIngredientRefill(GameTestHelper test) throws IOException {
        var f = crate(test, Items.DIAMOND);
        var c = f.crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        var destination = new BlockPos(5, 1, 5);
        var cannon = loadBlueprint(test, destination, Blocks.CRAFTING_TABLE, "automatic_workbench.nbt");
        test.runAfterDelay(5, () -> {
            cannon.inventory.setStackInSlot(4, new ItemStack(Items.GUNPOWDER));
            cannon.state = SchematicannonBlockEntity.State.RUNNING;
        });
        test.runAfterDelay(45, () -> {
            test.assertTrue(cannon.state == SchematicannonBlockEntity.State.PAUSED && cannon.missingItem != null
                    && cannon.missingItem.is(Items.CRAFTING_TABLE), "Wait for missing materials");
            test.assertBlockPresent(Blocks.AIR, destination);
            test.assertFalse(c.learning().test(ItemInfo.fromItem(Items.CRAFTING_TABLE)), "No speculative learning");
            c.slots().setStackInSlot(0, new ItemStack(Items.OAK_LOG));
        });
        test.succeedWhen(() -> {
            test.assertBlockPresent(Blocks.CRAFTING_TABLE, destination);
            test.assertTrue(c.snapshot().stock().isEmpty() && c.target().is(Items.DIAMOND), "One log, no change to standalone target");
            test.assertTrue(c.learning().test(ItemInfo.fromItem(Items.OAK_PLANKS))
                    && c.learning().test(ItemInfo.fromItem(Items.CRAFTING_TABLE)), "Learn the committed chain");
        });
    }

    @GameTest(template = "crate_test")
    public static void plannerReadsKnowledgeOnEachRequest(GameTestHelper test) {
        var c = crate(test, Items.DIAMOND).crate;
        var key = ItemInfo.fromItem(Items.DIAMOND);
        var knowledge = new java.util.HashSet<ItemInfo>();
        var price = BigInteger.valueOf(c.prices().exchange(key));
        var planner = new CraftingPlanner(test.getLevel(), c.prices(), knowledge::contains, false, price);
        var stock = c.snapshot();
        test.assertTrue(planner.supply(stock, key, 1, false) == null, "Cannot buy an unknown item");
        knowledge.add(key);
        var plan = planner.supply(stock, key, 1, false);
        test.assertTrue(plan != null && plan.cost().equals(price), "Forget a cached negative after learning");
        knowledge.clear();
        test.assertFalse(plan.authorized(c.prices(), knowledge::contains), "Check purchase permission again");
        test.assertTrue(planner.supply(stock, key, 1, false) == null, "Invalidate a cached positive after forgetting");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonRejectsReplacedExternalSource(GameTestHelper test) {
        var c = crate(test, Items.STICK).crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, new ItemStack(Items.OAK_PLANKS, 2));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        var pos = CRATE.east(2);
        test.setBlock(pos, Blocks.BARREL);
        net.minecraft.world.level.block.entity.BarrelBlockEntity barrel = test.getBlockEntity(pos);
        barrel.setItem(0, new ItemStack(Items.STONE));
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.STICK), ItemUseType.CONSUME));
        var stale = CannonSupply.planShot(cannon, List.of(c), demands);
        test.setBlock(pos, Blocks.AIR);
        test.setBlock(pos, Blocks.BARREL);
        net.minecraft.world.level.block.entity.BarrelBlockEntity replacement = test.getBlockEntity(pos);
        replacement.setItem(0, new ItemStack(Items.STONE));
        test.assertFalse(stale.commit(), "A replacement with identical contents needs a fresh plan");
        test.assertTrue(total(c, Items.OAK_PLANKS) == 2 && replacement.getItem(0).getCount() == 1, "No partial extraction");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(c), demands).commit()
                && replacement.getItem(0).isEmpty() && total(c, Items.STICK) == 3, "Retry against the new source");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonKeepsOneManufacturingSupplier(GameTestHelper test) {
        var c = crate(test, Items.CHAIN_COMMAND_BLOCK).crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        test.setBlock(CRATE.east(2), CreateEmc.CRATE.get());
        CrateEntity other = test.getBlockEntity(CRATE.east(2));
        var crates = List.of(c, other);
        for (var crate : crates) crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, new ItemStack(Items.REDSTONE));
        other.slots().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
        var a = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var b = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        test.assertFalse(CannonSupply.planShot(cannon, crates, List.of(a, b)).commit(), "Cannot pool manufacturing suppliers");
        test.assertTrue(total(c, Items.REDSTONE) == 1 && total(other, Items.GOLD_INGOT) == 1, "Neither crate paid");
        c.slots().setStackInSlot(1, new ItemStack(Items.GOLD_INGOT));
        var estimate = CannonSupply.estimate(cannon, crates, List.of(new CannonSupply.Demand(a, 1), new CannonSupply.Demand(b, 1)));
        test.assertTrue(estimate.missing().isEmpty() && !c.commit(estimate.plan()), "Forecast cannot authorize a payment");
        test.assertTrue(CannonSupply.planShot(cannon, crates, List.of(a, b)).commit(), "Refill and replan");
        test.assertTrue(c.snapshot().stock().isEmpty() && total(other, Items.GOLD_INGOT) == 1, "Only the complete supplier pays");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonCombinesToolUses(GameTestHelper test) {
        var f = crate(test, Items.SHEARS);
        var c = f.crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        var key = ItemInfo.fromItem(Items.SHEARS);
        var price = c.prices().exchange(key);
        test.assertTrue(price > 0, "Shears have a quote");
        Knowledge.learn(test.getLevel(), f.owner, Set.of(key));
        c.insertEmc(price, EmcAction.EXECUTE);
        var tool = new StackRequirement(new ItemStack(Items.SHEARS), ItemUseType.DAMAGE);
        var preview = CannonSupply.estimate(cannon, List.of(c), List.of(new CannonSupply.Demand(tool, 2)));
        test.assertValueEqual(preview.emc(), BigInteger.valueOf(price), "One tool for two uses");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(c), List.of(tool, tool)).commit(), "Charge once");
        var worn = new ItemStack(Items.SHEARS);
        worn.setDamageValue(2);
        test.assertValueEqual(c.snapshot().stock(), Map.of(ItemInfo.fromStack(worn), 1L), "Return one worn pair");
        test.assertValueEqual(c.snapshot().stock(), preview.plan().stock(), "Same wear in the checklist");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonBacktracksAcrossTargets(GameTestHelper test) {
        var c = crate(test, Items.CHAIN_COMMAND_BLOCK).crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        var flexible = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var fixed = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        for (var order : List.of(List.of(flexible, fixed), List.of(fixed, flexible))) {
            c.slots().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
            test.assertFalse(CannonSupply.planShot(cannon, List.of(c), order).commit(), "No double allocation");
            test.assertValueEqual(total(c, Items.GOLD_INGOT), 1L, "Failed shot leaves the gold");
            c.slots().setStackInSlot(1, new ItemStack(Items.REDSTONE));
            var preview = CannonSupply.estimate(cannon, List.of(c), order.stream().map(s -> new CannonSupply.Demand(s, 1)).toList());
            test.assertTrue(preview.missing().isEmpty() && preview.emc().signum() == 0
                    && preview.plan().made().size() == 2 && preview.plan().stock().isEmpty(), "One joint forecast");
            test.assertValueEqual(total(c, Items.REDSTONE), 1L, "No preview reservation");
            var shot = CannonSupply.planShot(cannon, List.of(c), order);
            test.assertTrue(shot.permits(flexible) && shot.permits(fixed) && shot.commit() && shot.commit(), "Both orders work");
            test.assertTrue(c.snapshot().stock().isEmpty(), "Use each ingredient exactly once");
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cheapestCompleteShot(GameTestHelper test) {
        var f = crate(test, Items.CHAIN_COMMAND_BLOCK);
        var c = f.crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        var redstone = ItemInfo.fromItem(Items.REDSTONE);
        var gold = ItemInfo.fromItem(Items.GOLD_INGOT);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(redstone, gold));
        long high = c.prices().exchange(gold), low = c.prices().exchange(redstone);
        test.assertTrue(high > low && low > 0, "Different prices");
        c.insertEmc(high, EmcAction.EXECUTE);
        c.slots().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        var a = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var b = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        var preview = CannonSupply.estimate(cannon, List.of(c), List.of(new CannonSupply.Demand(a, 1), new CannonSupply.Demand(b, 1)));
        test.assertValueEqual(preview.plan().bought(), Map.of(redstone, 1L), "Buy redstone even though gold is initially free");
        test.assertValueEqual(preview.emc(), BigInteger.valueOf(low), "Compare complete costs");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(c), List.of(a, b)).commit(), "Single settlement");
        test.assertValueEqual(c.getStoredEmc(), high - low, "Forecast matches bill");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void unevenPlankStocksFillLargeGrids(GameTestHelper test) {
        var c = crate(test, Items.CRAFTING_TABLE).crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        for (int i = 0; i < 16; i++) c.slots().setStackInSlot(i, new ItemStack(i < 8 ? Items.OAK_PLANKS : Items.BIRCH_PLANKS, i == 15 ? 63 : 64));
        c.slots().setStackInSlot(16, new ItemStack(Items.OAK_PLANKS));
        var target = ItemInfo.fromItem(Items.CRAFTING_TABLE);
        var plan = c.planner().supply(c.snapshot(), target, 256, false);
        test.assertTrue(plan != null && plan.stock().isEmpty() && plan.cost().signum() == 0, "513 oak plus 511 birch");
        test.assertValueEqual(plan.made(), Map.of(target, 256L), "No conversion or surplus");
        test.assertValueEqual(plan.materials(), c.snapshot().stock(), "Actual grid input counts");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void overlappingTagsAndLargeBatches(GameTestHelper test) {
        var c = crate(test, Items.LIGHT).crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        var p = c.planner();
        var stock = new State(List.of(new ItemStack(Items.GOLD_INGOT, 40), new ItemStack(Items.REDSTONE, 40),
                new ItemStack(Items.DIAMOND, 40)));
        var plan = p.supply(stock, ItemInfo.fromItem(Items.LIGHT), 40, false);
        test.assertTrue(plan != null && plan.stock().isEmpty() && plan.materials().size() == 3, "Reassign overlapping tags by capacity");
        var sources = Set.of(ItemInfo.fromItem(Items.GOLD_INGOT), ItemInfo.fromItem(Items.REDSTONE));
        var target = ItemInfo.fromItem(Items.REINFORCED_DEEPSLATE);
        test.assertTrue(c.prices().craftable(sources).contains(target), "Foreign recipe remains discoverable");
        var mixed = new State(List.of(new ItemStack(Items.GOLD_INGOT, 153), new ItemStack(Items.REDSTONE, 147)));
        var requests = java.util.Collections.nCopies(300, new CraftingPlanner.Request(target, 1, false));
        var combined = p.acquireAll(mixed, requests, false, s -> true);
        test.assertTrue(combined != null && combined.stock().isEmpty(), "Merge identical requests and split at stock boundaries");
        test.assertValueEqual(combined.made(), Map.of(target, 300L), "Exact batch total");
        test.assertValueEqual(mixed.stock().get(ItemInfo.fromItem(Items.REDSTONE)), 147L, "Immutable planning input");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cyclesAndLimitsAreNotLeaves(GameTestHelper test) {
        var c = crate(test, Items.STRUCTURE_BLOCK).crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, c.target().copy());
        var p = c.planner();
        var target = ItemInfo.fromItem(Items.STRUCTURE_BLOCK);
        var stock = c.snapshot();
        test.assertTrue(p.acquire(stock, c.target(), 1, false).stock().isEmpty(), "An existing unit can be delivered");
        test.assertTrue(p.supply(stock, target, 1, false) == null && p.craftOnce(stock, c.target()) == null,
                "Existing copies cannot seed a circular order");
        var loop = p.supply(stock, target, 1, true);
        test.assertTrue(loop.blocked().containsValue(CraftingPlanner.Problem.CYCLE) && !c.commit(loop), "Identify a closed loop");
        var leaf = p.supply(stock, ItemInfo.fromItem(Items.DEBUG_STICK), 1, true);
        test.assertTrue(leaf.blocked().isEmpty() && leaf.missing().size() == 1, "Ordinary shortage");
        int depth = Rules.depth.get();
        try {
            Rules.depth.set(1);
            var limit = p.supply(stock, target, 1, true);
            test.assertTrue(limit.blocked().containsValue(CraftingPlanner.Problem.LIMIT) && !c.commit(limit), "Identify depth cut");
        } finally {
            Rules.depth.set(depth);
        }
        c.slots().setStackInSlot(1, new ItemStack(Items.SPAWNER));
        var retry = p.craftOnce(c.snapshot(), c.target());
        test.assertTrue(retry != null && c.commit(retry) && total(c, Items.STRUCTURE_BLOCK) == 2, "A new input breaks the loop");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void crateTriesAnotherRecipeWhenFull(GameTestHelper test) {
        var f = crate(test, Items.COMMAND_BLOCK);
        var c = f.crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        for (int i = 2; i < CrateEntity.STORAGE; i++) c.slots().setStackInSlot(i, new ItemStack(Items.BEDROCK, 64));
        c.slots().setStackInSlot(0, new ItemStack(Items.HONEY_BOTTLE, 2));
        c.slots().setStackInSlot(1, new ItemStack(Items.DEBUG_STICK));
        var preview = c.planner().craftOnce(c.snapshot(), c.target(), true, c::canFit);
        var plan = c.planner().craftOnce(c.snapshot(), c.target(), false, c::canFit);
        test.assertTrue(plan != null && preview.stock().equals(plan.stock()) && !plan.stock().containsKey(ItemInfo.fromItem(Items.GLASS_BOTTLE)),
                "Choose a recipe whose returns fit");
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.PRESS);
        test.assertFalse(c.commit(plan), "Reject a plan after the personal recipe index changes");
        test.assertTrue(c.commit(c.planner().craftOnce(c.snapshot(), c.target(), false, c::canFit)), "Replan on current permissions");
        test.assertTrue(total(c, Items.HONEY_BOTTLE) == 2 && total(c, Items.COMMAND_BLOCK) == 1, "Only use the second recipe");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void recipeChoiceLeavesMaterialsForFollowingSlots(GameTestHelper test) {
        Fixture fixture = crate(test, Items.REPEATING_COMMAND_BLOCK);
        CrateEntity crate = fixture.crate;
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        State materials = new State(List.of(new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.REDSTONE)));
        var plan = crate.planner().craftOnce(materials, new ItemStack(Items.REPEATING_COMMAND_BLOCK));
        test.assertTrue(plan != null, "The later slot must trigger retrying the first ingredient's alternate recipe");
        test.assertValueEqual(plan.stock(), java.util.Map.of(ItemInfo.fromItem(Items.REPEATING_COMMAND_BLOCK), 1L),
                "The alternate recipe should leave the gold for the second slot");

        var gold = ItemInfo.fromItem(Items.GOLD_INGOT);
        var redstone = ItemInfo.fromItem(Items.REDSTONE);
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(gold, redstone));
        crate.insertEmc(Knowledge.value(gold), EmcAction.EXECUTE);
        var cheaper = crate.planner().craftOnce(crate.snapshot(), new ItemStack(Items.COMMAND_BLOCK_MINECART));
        test.assertValueEqual(cheaper.cost(), BigInteger.valueOf(Knowledge.value(redstone)), "Prefer the cheaper of two workable recipes");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void markedOutputSurvivesReloadAndResumesAfterRefill(GameTestHelper test) {
        var f = crate(test, Items.STONE);
        var crate = f.crate;
        var sample = new ItemStack(Items.DIAMOND, 8);
        var diamond = ItemInfo.fromStack(sample);
        long price = crate.prices().exchange(diamond);
        test.assertTrue(crate.setOutputMark(sample), "Mark diamonds");
        test.assertValueEqual(sample.getCount(), 8, "Keep the sample");
        test.assertFalse(crate.setOutputMark(new ItemStack(Items.BARRIER)), "Reject items without EMC");
        var registries = test.getLevel().registryAccess();
        crate.loadWithComponents(crate.saveWithoutMetadata(registries), registries);
        test.assertTrue(crate.target().is(Items.STONE), "Keep the crafting target");
        var output = crate.automation(Direction.DOWN);
        int slot = CrateEntity.STORAGE;
        crate.insertEmc(price * 2 + 1, EmcAction.EXECUTE);
        test.assertTrue(output.getStackInSlot(slot).isEmpty(), "Knowledge required");
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        test.assertTrue(output.extractItem(slot, 1, true).is(Items.DIAMOND), "Keep the valid mark");
        test.assertValueEqual(output.extractItem(slot, 64, false).getCount(), 2, "Only affordable items");
        test.assertTrue(output.extractItem(slot, 1, false).isEmpty(), "Pause at low EMC");
        test.assertValueEqual(crate.getStoredEmc(), 1L, "Keep the remainder");
        crate.insertEmc(price, EmcAction.EXECUTE);
        test.assertTrue(output.extractItem(slot, 1, false).is(Items.DIAMOND), "Resume after refill");
        crate.setOutputMark(ItemStack.EMPTY);
        crate.insertEmc(price, EmcAction.EXECUTE);
        test.assertFalse(output.getStackInSlot(slot).is(Items.DIAMOND), "Clear the mark");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void exchangeChargesOnlyExtractedItems(GameTestHelper test) {
        Fixture fixture = crate(test, Items.DIAMOND);
        CrateEntity crate = fixture.crate;
        var info = ItemInfo.fromItem(Items.DIAMOND);
        long unit = Knowledge.value(info);
        test.assertTrue(unit > 0, "ProjectE must have mapped diamonds");
        ItemStack star = PEItems.KLEIN_STAR_EIN.asStack();
        var battery = star.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY);
        battery.insertEmc(star, unit * 2, EmcAction.EXECUTE);
        crate.slots().setStackInSlot(CrateEntity.STAR, star);

        var output = test.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, crate.getBlockPos(), Direction.DOWN);
        test.assertTrue(output.extractItem(CrateEntity.STORAGE, 64, true).isEmpty(), "Unlearned diamonds must not be exchanged");
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(info));
        test.assertValueEqual(output.extractItem(CrateEntity.STORAGE, 64, true).getCount(), 2, "Simulated output");
        test.assertValueEqual(battery.getStoredEmc(star), unit * 2, "EMC after simulation");
        test.assertValueEqual(output.extractItem(CrateEntity.STORAGE, 1, false).getCount(), 1, "Extracted diamonds");
        test.assertValueEqual(battery.getStoredEmc(star), unit, "EMC after one diamond");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void cannonRejectsChangedStockBeforeSpendingEmc(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var c = f.crate;
        var otherPos = CRATE.east(2);
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(otherPos, CreateEmc.CRATE.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        CrateEntity other = test.getBlockEntity(otherPos);
        other.slots().setStackInSlot(0, new ItemStack(Items.STONE));
        var diamond = ItemInfo.fromItem(Items.DIAMOND);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        long price = c.prices().exchange(diamond);
        c.insertEmc(price, EmcAction.EXECUTE);
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.DIAMOND), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(c, other), demands);
        other.automation(Direction.UP).extractItem(0, 1, false);
        other.automation(Direction.UP).insertItem(0, new ItemStack(Items.GOLD_INGOT), false);
        test.assertFalse(shot.commit(), "Stale shot must not consume a replaced stack");
        test.assertValueEqual(total(other, Items.GOLD_INGOT), 1L, "Keep the newly inserted item");
        test.assertValueEqual(c.getStoredEmc(), price, "No charge on stale supply");
        other.slots().setStackInSlot(1, new ItemStack(Items.STONE));
        var retry = CannonSupply.planShot(cannon, List.of(c, other), demands);
        test.assertTrue(retry.commit() && retry.commit(), "Retry succeeds exactly once");
        test.assertValueEqual(c.getStoredEmc(), 0L, "One diamond charged");
        test.assertValueEqual(total(other, Items.STONE), 0L, "One stone consumed");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void standaloneCraftsAndLearnsIntermediateAndResult(GameTestHelper test) {
        Fixture fixture = crate(test, Items.STICK);
        CrateEntity crate = fixture.crate;
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        crate.slots().setStackInSlot(0, new ItemStack(Items.OAK_LOG));
        crate.toggleRunning();
        test.succeedWhen(() -> {
            test.assertValueEqual(total(crate, Items.STICK), 4L, "Crafted sticks");
            test.assertValueEqual(total(crate, Items.OAK_PLANKS), 2L, "Leftover planks");
            var learned = Knowledge.learned(test.getLevel(), fixture.owner);
            test.assertTrue(learned.test(ItemInfo.fromItem(Items.STICK)), "The result should be learned");
            test.assertTrue(learned.test(ItemInfo.fromItem(Items.OAK_PLANKS)), "The intermediate should be learned");
        });
    }

    @GameTest(template = "crate_test", timeoutTicks = 180)
    public static void cannonExchangesLearnedGunpowder(GameTestHelper test) throws IOException {
        Fixture fixture = crate(test, Items.DIAMOND);
        CrateEntity crate = fixture.crate;
        var powder = ItemInfo.fromItem(Items.GUNPOWDER);
        long price = Knowledge.exchangeValue(powder);
        test.assertTrue(price > 0, "Gunpowder must have an EMC price");
        crate.insertEmc(price * 2, EmcAction.EXECUTE);
        crate.slots().setStackInSlot(0, new ItemStack(Items.STONE));
        BlockPos target = new BlockPos(5, 1, 5);
        var cannon = loadBlueprint(test, target, Blocks.STONE, "stone.nbt");
        test.runAfterDelay(5, () -> {
            test.assertValueEqual(cannon.remainingFuel, 0, "Unknown gunpowder cannot fuel the cannon");
            test.assertValueEqual(crate.getStoredEmc(), price * 2, "No charge before learning");
            Knowledge.learn(test.getLevel(), fixture.owner, Set.of(powder));
            cannon.inventory.setStackInSlot(4, new ItemStack(Items.GUNPOWDER));
        });
        test.runAfterDelay(10, () -> {
            test.assertValueEqual(cannon.remainingFuel, cannon.getShotsPerGunpowder(), "Physical fuel first");
            test.assertValueEqual(crate.getStoredEmc(), price * 2, "Physical fuel costs no EMC");
            cannon.remainingFuel = 0;
            cannon.state = SchematicannonBlockEntity.State.RUNNING;
        });
        test.succeedWhen(() -> {
            test.assertBlockPresent(Blocks.STONE, target);
            test.assertValueEqual(crate.getStoredEmc(), price, "Charge for exactly one gunpowder");
            test.assertValueEqual(cannon.remainingFuel, cannon.getShotsPerGunpowder() - 1, "One shot fired");
        });
    }

    @GameTest(template = "crate_test", timeoutTicks = 180)
    public static void cannonRequiresFinishedCrushingWheel(GameTestHelper test) throws IOException {
        Item target = AllBlocks.CRUSHING_WHEEL.asItem();
        CrateEntity crate = crate(test, target).crate;
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        crate.slots().setStackInSlot(0, AllItems.ANDESITE_ALLOY.asStack(16));
        crate.slots().setStackInSlot(1, new ItemStack(Items.OAK_PLANKS, 4));
        crate.slots().setStackInSlot(2, new ItemStack(Items.STONE));
        test.assertTrue(crate.planner().previewCraft(crate.snapshot(), crate.target()) == null,
                "Mechanical recipes must not appear in workbench previews");
        test.assertTrue(crate.planner().craftOnce(crate.snapshot(), crate.target()) == null,
                "A full set of mechanical ingredients must not enable standalone crafting");
        BlockPos destination = new BlockPos(5, 1, 5);
        var cannon = loadBlueprint(test, destination, AllBlocks.CRUSHING_WHEEL.get(), "crushing_wheel.nbt");
        test.runAfterDelay(5, () -> {
            var book = cannon.checklist.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT);
            test.assertTrue(book.pages().stream().anyMatch(page -> page.raw().getString()
                    .contains(crate.target().getHoverName().getString() + "\n x1 |")), "Book must list one finished wheel");
            cannon.inventory.setStackInSlot(4, new ItemStack(Items.GUNPOWDER));
            cannon.state = SchematicannonBlockEntity.State.RUNNING;
        });
        test.runAfterDelay(45, () -> {
            test.assertTrue(cannon.state == SchematicannonBlockEntity.State.PAUSED
                    && cannon.missingItem != null && cannon.missingItem.is(target), "Cannon must wait for the wheel");
            test.assertBlockPresent(Blocks.AIR, destination);
            crate.slots().setStackInSlot(3, new ItemStack(target));
            var demand = new StackRequirement(new ItemStack(target), ItemUseType.CONSUME);
            var estimate = CannonSupply.estimate(cannon, List.of(crate), List.of(new CannonSupply.Demand(demand, 2)));
            test.assertValueEqual(estimate.missing().getOrDefault(ItemInfo.fromItem(target), 0L), 1L,
                    "One stored wheel cannot supply two placements");
        });
        test.succeedWhen(() -> {
            test.assertBlockPresent(AllBlocks.CRUSHING_WHEEL.get(), destination);
            test.assertValueEqual(total(crate, target), 0L, "Consumed the supplied wheel");
            test.assertValueEqual(total(crate, AllItems.ANDESITE_ALLOY.get()), 16L, "Preserved alloy");
            test.assertValueEqual(total(crate, Items.OAK_PLANKS), 4L, "Preserved planks");
            test.assertValueEqual(total(crate, Items.STONE), 1L, "Preserved stone");
        });
    }

    private static SchematicannonBlockEntity loadBlueprint(GameTestHelper test, BlockPos target,
                                                          net.minecraft.world.level.block.Block block, String filename) throws IOException {
        BlockPos cannonPos = CRATE.east();
        test.setBlock(cannonPos, AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(cannonPos);
        BlockPos source = new BlockPos(5, 1, 2);
        test.setBlock(source.below(), Blocks.STONE);
        test.setBlock(target.below(), Blocks.STONE);
        test.setBlock(source, block);
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(test.getLevel(), test.absolutePos(source), new BlockPos(1, 1, 1), false, null);
        var directory = CreatePaths.UPLOADED_SCHEMATICS_DIR.resolve(CreateEmc.ID + "_test");
        Files.createDirectories(directory);
        NbtIo.writeCompressed(template.save(new CompoundTag()), directory.resolve(filename));
        ItemStack blueprint = SchematicItem.create(test.getLevel(), filename, directory.getFileName().toString());
        blueprint.set(AllDataComponents.SCHEMATIC_DEPLOYED, true);
        blueprint.set(AllDataComponents.SCHEMATIC_ANCHOR, test.absolutePos(target));
        cannon.inventory.setStackInSlot(0, blueprint);
        return cannon;
    }

    @GameTest(template = "crate_test")
    public static void checklistDeductsStoredBaseIngredients(GameTestHelper test) {
        Fixture fixture = crate(test, Items.KNOWLEDGE_BOOK);
        CrateEntity crate = fixture.crate;
        var redstone = ItemInfo.fromItem(Items.REDSTONE);
        var base = ItemInfo.fromItem(Items.DEBUG_STICK);
        test.assertValueEqual(Knowledge.value(base), 0L, "EMC of the test ingredient");
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(redstone));
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        crate.slots().setStackInSlot(0, new ItemStack(Items.DEBUG_STICK));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east());
        var demand = new StackRequirement(new ItemStack(Items.KNOWLEDGE_BOOK), ItemUseType.CONSUME);
        var estimate = CannonSupply.estimate(cannon, List.of(crate), List.of(new CannonSupply.Demand(demand, 1)));
        test.assertValueEqual(estimate.missing().get(base), 2L, "Two of the three base ingredients are still missing");
        test.assertValueEqual(estimate.emc(), BigInteger.valueOf(Knowledge.value(redstone)), "Cost of the learned material");
        test.assertValueEqual(total(crate, Items.DEBUG_STICK), 1L, "The checklist must leave inventory intact");
        crate.slots().setStackInSlot(1, new ItemStack(Items.KNOWLEDGE_BOOK));
        State preview = crate.planner().previewCraft(crate.snapshot(), crate.target());
        test.assertTrue(preview != null, "A supported recipe can be previewed when ingredients are missing");
        test.assertValueEqual(preview.missing().get(base), 2L, "Preview still plans a new batch when the target is already in storage");
        test.assertValueEqual(preview.cost(), estimate.emc(), "Preview includes the EMC for the learned ingredient");
        test.assertValueEqual(total(crate, Items.DEBUG_STICK), 1L, "The preview must leave inventory intact");
        test.assertValueEqual(total(crate, Items.KNOWLEDGE_BOOK), 1L, "The preview must not produce items");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void collectorsPushAndCondensersSupplyOnDemand(GameTestHelper test) {
        Fixture fixture = crate(test, Items.COBBLESTONE);
        CrateEntity crate = fixture.crate;
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(ItemInfo.fromItem(Items.COBBLESTONE)));
        BlockPos machine = CRATE.east();
        test.setBlock(machine, PEBlocks.CONDENSER.getBlock());
        var condenser = (moze_intel.projecte.gameObjs.block_entities.CondenserBlockEntity) test.getBlockEntity(machine);
        CompoundTag tag = condenser.saveWithoutMetadata(test.getLevel().registryAccess());
        tag.putLong("emc", 128L);
        condenser.loadWithComponents(tag, test.getLevel().registryAccess());
        test.assertTrue(crate.exchangeToStorage(false), "Adjacent condenser should fund a direct exchange");
        test.assertValueEqual(condenser.getStoredEmc(), 127L, "Remaining condenser EMC");

        test.setBlock(machine, PEBlocks.COLLECTOR_MK3.getBlock());
        test.setBlock(machine.above(), Blocks.GLOWSTONE);
        test.succeedWhen(() -> test.assertTrue(crate.getStoredEmc() > 0, "The collector should push EMC into the crate"));
    }

    @GameTest(template = "crate_test", timeoutTicks = 180)
    public static void cannonPrintsBothChecklistsAndCraftsBlueprintBlock(GameTestHelper test) throws IOException {
        Fixture fixture = crate(test, Items.OAK_PRESSURE_PLATE);
        CrateEntity crate = fixture.crate;
        var crateOwner = fixture.owner;
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        Knowledge.learn(test.getLevel(), crateOwner, Set.of(plank));
        long unit = Knowledge.value(plank);
        crate.insertEmc(unit * 2, EmcAction.EXECUTE);
        BlockPos target = new BlockPos(5, 1, 5);
        var cannon = loadBlueprint(test, target, Blocks.OAK_PRESSURE_PLATE, "pressure_plate.nbt");

        test.runAfterDelay(5, () -> {
            test.assertTrue(cannon.printer.isLoaded(), "Cannon must load the blueprint");
            var book = cannon.checklist.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT);
            test.assertTrue(book.pages().getFirst().raw().getSiblings().stream().anyMatch(line ->
                            line.getContents() instanceof TranslatableContents translation && translation.getKey().equals("create_emc.checklist.unlearned")),
                    "Book should report the unlearned block before installation");
            crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
            var clipboard = cannon.checklist.createWrittenClipboard().get(AllDataComponents.CLIPBOARD_CONTENT);
            test.assertTrue(clipboard.pages().getFirst().get(1).text.getContents() instanceof TranslatableContents total
                            && total.getArgs()[0].equals(Long.toString(unit * 2)),
                    "Clipboard should price the learned planks");
            cannon.inventory.setStackInSlot(4, new ItemStack(Items.GUNPOWDER));
            cannon.state = SchematicannonBlockEntity.State.RUNNING;
        });
        test.succeedWhen(() -> {
            test.assertBlockPresent(Blocks.OAK_PRESSURE_PLATE, target);
            test.assertValueEqual(crate.getStoredEmc(), 0L, "Exact charge for the two planks");
            test.assertTrue(Knowledge.learned(test.getLevel(), crateOwner).test(ItemInfo.fromItem(Items.OAK_PRESSURE_PLATE)),
                    "Cannon crafting should grant ProjectE knowledge");
        });
    }

    @GameTest(template = "crate_test")
    public static void technologyProgression(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_SHEET.get());
        var level = test.getLevel();
        var data = TechnologyData.get(level);
        var other = UUID.randomUUID();
        var iron = ItemInfo.fromItem(AllItems.IRON_SHEET.get());
        var brass = ItemInfo.fromItem(AllItems.BRASS_INGOT.get());
        var sheet = ItemInfo.fromItem(AllItems.BRASS_SHEET.get());
        var before = f.crate.prices();
        test.assertTrue(before.routes(iron).stream().noneMatch(r -> r.required() != 0), "Press must be locked");
        test.assertTrue(data.unlock(f.owner, Tech.PRESS), "Unlock press");
        test.assertFalse(data.unlock(f.owner, Tech.PRESS), "Never consume a second copy");
        test.assertValueEqual(f.crate.prices().value(iron), 256L, "Pressed iron");
        test.assertValueEqual(data.mask(other), 0, "UUID isolation");
        data.unlock(f.owner, Tech.MIX);
        var p = f.crate.prices();
        long copper = p.value(ItemInfo.fromItem(Items.COPPER_INGOT));
        long zinc = p.value(ItemInfo.fromItem(AllItems.ZINC_INGOT.get()));
        long charcoal = p.value(ItemInfo.fromItem(Items.CHARCOAL));
        test.assertValueEqual(zinc, 128L, "Zinc retains its configured ingot price");
        test.assertTrue(charcoal > 0, "Fuel must have a price");
        long mixed = ((copper + zinc) * 94 + charcoal) / 188L;
        var nugget = ItemInfo.fromItem(AllItems.BRASS_NUGGET.get());
        test.assertValueEqual(p.exchange(nugget), mixed / 9, "Nine nuggets share one heated ingot");
        test.assertValueEqual(mixed, 128L, "Copper and zinc plus shared heating produce two ingots");
        test.assertValueEqual(p.value(brass), mixed, "Nugget packing cannot discount the heated ingot");
        test.assertValueEqual(p.sell(brass.createStack()), mixed, "Brass uses one price in both directions");
        test.assertValueEqual(p.value(sheet), mixed, "Downstream pressing");
        data.unlock(other, Tech.MIX);
        data.unlock(other, Tech.PRESS);
        test.assertValueEqual(Prices.get(level, other).value(sheet), mixed, "Unlock order");
        var saved = data.save(new CompoundTag(), level.registryAccess());
        saved.put("invalid-owner", new CompoundTag());
        var copy = TechnologyData.load(saved, level.registryAccess());
        test.assertValueEqual(copy.mask(other), data.mask(other), "Technology save/load");
        test.assertFalse(f.crate.learning().test(sheet), "A technology is not item knowledge");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void assemblyWeightsAndBooks(GameTestHelper test) {
        var f = crate(test, AllItems.PRECISION_MECHANISM.get());
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.ALL);
        var p = f.crate.prices();
        for (var tech : Tech.values()) {
            var book = tech.book.get();
            test.assertValueEqual(p.value(ItemInfo.fromItem(book)), 0L, "Books never have EMC");
            test.assertValueEqual(!p.routes(ItemInfo.fromItem(book)).isEmpty(), tech != Tech.ALL, "Book recipe " + tech);
        }
        var seq = p.routes(ItemInfo.fromItem(AllItems.PRECISION_MECHANISM.get())).stream()
                .filter(r -> (r.required() & Tech.ASSEMBLY.bit()) != 0).findFirst().orElseThrow();
        test.assertTrue((seq.required() & Tech.DEPLOY.bit()) != 0, "Requires deployer");
        var cost = seq.cost(i -> switch (BuiltInRegistries.ITEM.getKey(i.getItem().value()).getPath()) {
            case "golden_sheet" -> 2048;
            case "cogwheel" -> 16;
            case "large_cogwheel" -> 32;
            case "iron_nugget" -> 28;
            default -> -1;
        });
        test.assertValueEqual(Route.ceil(cost.multiply(seq.attempts())), BigInteger.valueOf(3035), "One probability roll");
        test.assertValueEqual(Route.ceil(Route.fuel(1600, 3201)), BigInteger.valueOf(3), "Long batch");
        test.assertValueEqual(Route.ceil(Route.decimal(.75f).reciprocal().multiply(100)), BigInteger.valueOf(134), "Ceiling");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void crateDropsRetainUnusedFuelEvenWithoutEmc(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_INGOT.get());
        var c = f.crate;
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.MIX);
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, AllItems.ZINC_INGOT.asStack());
        c.slots().setStackInSlot(1, new ItemStack(Items.COPPER_INGOT));
        c.slots().setStackInSlot(2, new ItemStack(Items.CHARCOAL));
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan) && !c.snapshot().balances().isEmpty(), "Partially used charcoal");
        for (long balance : new long[]{0, 37}) {
            c.insertEmc(balance, EmcAction.EXECUTE);
            var drop = Block.getDrops(c.getBlockState(), level, c.getBlockPos(), c).getFirst();
            var data = drop.get(DataComponents.BLOCK_ENTITY_DATA);
            test.assertTrue(data != null, "Process credits must survive even with an empty EMC buffer");
            var tag = data.copyTag();
            test.assertFalse(tag.contains("Items") || tag.contains("Owner"), "No inventory duplication or owner transfer");
            var restored = new CrateEntity(c.getBlockPos(), c.getBlockState());
            restored.loadWithComponents(tag, level.registryAccess());
            test.assertValueEqual(restored.getStoredEmc(), balance, "Restore exact EMC");
            test.assertValueEqual(restored.snapshot().balances(), c.snapshot().balances(), "Restore the exact fuel fraction");
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void heatedManufacturing(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_SHEET.get());
        var c = f.crate;
        var data = TechnologyData.get(test.getLevel());
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, AllItems.ZINC_INGOT.asStack());
        c.slots().setStackInSlot(1, new ItemStack(Items.COPPER_INGOT));
        c.slots().setStackInSlot(2, new ItemStack(Items.CHARCOAL));
        data.unlock(f.owner, Tech.PRESS);
        test.assertTrue(c.planner().craftOnce(c.snapshot(), c.target()) == null, "Locked mixer");
        test.assertValueEqual(total(c, Items.COPPER_INGOT), 1L, "Failed plan is atomic");
        data.unlock(f.owner, Tech.MIX);
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Multi-step manufacturing");
        test.assertValueEqual(total(c, AllItems.BRASS_SHEET.get()), 1L, "One pressed sheet");
        test.assertValueEqual(total(c, AllItems.BRASS_INGOT.get()), 1L, "Keep second ingot");
        test.assertValueEqual(total(c, Items.CHARCOAL), 0L, "Consume fuel once");
        test.assertTrue(!c.snapshot().balances().isEmpty(), "Retain fuel credit");
        var before = c.snapshot().balances();
        var registry = test.getLevel().registryAccess();
        c.loadWithComponents(c.saveWithoutMetadata(registry), registry);
        test.assertValueEqual(c.snapshot().balances(), before, "Fuel credit survives save/load");
        c.slots().setStackInSlot(4, AllItems.ZINC_INGOT.asStack());
        c.slots().setStackInSlot(5, new ItemStack(Items.COPPER_INGOT));
        c.setTarget(AllItems.BRASS_INGOT.asStack());
        var next = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(next != null && c.commit(next), "Saved credit powers the next batch without another charcoal");
        test.assertValueEqual(total(c, AllItems.BRASS_INGOT.get()), 3L, "Two additional ingots");
        test.assertTrue(!c.snapshot().balances().equals(before), "Second batch spends stored credit");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void livePriceRefresh(GameTestHelper test) {
        crate(test, Items.BOOK);
        var level = test.getLevel();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "RefreshTest"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var slot = table.getSlot(9);
        var other = UUID.randomUUID();
        var data = TechnologyData.get(level);
        var propeller = AllItems.PROPELLER.asStack();
        var initial = Prices.of(player);
        test.assertValueEqual(initial.stack(propeller), 0L, "Locked product before learning");
        var saved = Prices.client;
        try {
            for (var tech : List.of(Tech.PRESS, Tech.DEPLOY, Tech.MIX, Tech.ALL)) {
                data.unlock(other, tech);
                var cached = Prices.get(level, other);
                var book = tech.book.get().getDefaultInstance();
                if (tech == Tech.DEPLOY) {
                    table.getSlot(27).set(book);
                    table.quickMoveStack(player, 27);
                } else slot.set(book);
                var prices = Prices.of(player);
                test.assertTrue(prices != cached && prices == Prices.get(level, other), "Replace shared cache on " + tech);
                test.assertTrue((prices.mask & tech.bit()) != 0, "Activate " + tech);
                var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), level.registryAccess());
                try {
                    Prices.Sync.CODEC.encode(buf, prices.snapshot());
                    Prices.Sync.CODEC.decode(buf).apply(player);
                } finally {
                    buf.release();
                }
                test.assertValueEqual(Prices.client.mask, prices.mask, "Client mask");
                test.assertTrue(Prices.client.extensions().equals(prices.extensions()), "Replace all overrides");
                for (var item : BuiltInRegistries.ITEM) {
                    if (item == Items.AIR) continue;
                    var info = ItemInfo.fromItem(item);
                    test.assertValueEqual(Prices.client.value(info), prices.value(info), "Price " + item);
                    test.assertValueEqual(Prices.client.sell(info.createStack()), prices.sell(info.createStack()), "Sale " + item);
                }
                test.assertTrue(Prices.client.stack(propeller) > 0 && slot.mayPlace(propeller), "Unlock downstream item");
                if (tech == Tech.PRESS) {
                    test.assertValueEqual(Prices.client.stack(propeller), 4 * prices.stack(AllItems.IRON_SHEET.asStack())
                            + prices.stack(AllItems.ANDESITE_ALLOY.asStack()), "Derived cost");
                    slot.set(propeller.copy());
                    test.assertTrue(table.transmutationInventory.provider.hasKnowledge(propeller), "Learn without relogging");
                }
                var before = table.transmutationInventory.getAvailableEmcAsLong();
                slot.set(new ItemStack(Items.DIRT));
                test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), before + 1, "Base payout");
            }
        } finally {
            Prices.client = saved;
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void foreignRecipesDoNotDiscountCrops(GameTestHelper test) {
        var level = test.getLevel();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "CropTest"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var fire = table.getSlot(9);
        for (var tech : List.of(Tech.PRESS, Tech.CUT, Tech.MILL, Tech.FAN)) fire.set(tech.book.toStack());
        var prices = Prices.of(player);
        var potato = ItemInfo.fromItem(Items.POTATO);
        test.assertTrue(prices.routes(potato).stream().anyMatch(r -> r.required() == Tech.PRESS.bit()
                && r.inputs().getFirst().choices().contains(ItemInfo.fromItem(Items.DIRT))),
                "The foreign pressing fixture remains available for automation");
        for (var crop : List.of(Items.POTATO, Items.BAKED_POTATO, Items.POISONOUS_POTATO, Items.CARROT, Items.BEETROOT)) {
            var info = ItemInfo.fromItem(crop);
            test.assertValueEqual(prices.exchange(info), 64L, "Unrelated recipes cannot discount " + crop);
            test.assertValueEqual(prices.sell(info.createStack()), 64L, "Native payout for " + crop);
        }
        test.assertTrue(fire.mayPlace(potato.createStack()), "Accept potatoes after learning fan processing");
        fire.set(potato.createStack().copyWithCount(64));
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), 4096L, "Full potato stack");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void learnDirt(GameTestHelper test) {
        for (boolean shift : new boolean[]{false, true}) {
            var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "DirtTest"));
            var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
            var dirt = new ItemStack(Items.DIRT);
            var prices = Prices.of(player);
            // The fixture uses a jigsaw block in place of Prefab's dirt stairs.
            var stairs = new ItemStack(Items.JIGSAW);
            test.assertValueEqual(prices.stack(stairs), 2L, "Round stair purchase up for the reverse recipe");
            test.assertTrue(4 * prices.sell(stairs) <= 6 * prices.stack(dirt), "Crafting stairs cannot mint EMC");
            test.assertFalse(table.transmutationInventory.provider.hasKnowledge(dirt), "Fresh knowledge");
            test.assertTrue(table.getSlot(9).mayPlace(dirt), "Accept dirt in fire slot");
            test.assertTrue(table.getSlot(0).mayPlace(dirt), "Accept dirt in input");
            if (shift) {
                table.getSlot(27).set(dirt.copy());
                table.quickMoveStack(player, 27);
                test.assertFalse(table.getSlot(27).hasItem(), "Shift-click consumes dirt");
            } else table.getSlot(9).set(dirt.copy());
            test.assertTrue(table.transmutationInventory.provider.hasKnowledge(dirt), "Learn dirt, shift=" + shift);
            test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), 1L, "Dirt payout");
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void removedCrateRejectsCachedAutomationAndEmc(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var handler = crate.automation(Direction.NORTH);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(ItemInfo.fromItem(Items.DIAMOND)));
        crate.insertEmc(8192, EmcAction.EXECUTE);
        test.assertTrue(handler.getStackInSlot(CrateEntity.STORAGE).is(Items.DIAMOND), "Output before removal");
        test.setBlock(CRATE, Blocks.AIR);
        var stack = new ItemStack(Items.STONE);
        test.assertTrue(handler.extractItem(CrateEntity.STORAGE, 1, false).isEmpty()
                && handler.insertItem(0, stack, false) == stack, "Old capability cannot transfer items");
        test.assertValueEqual(crate.insertEmc(20, EmcAction.SIMULATE), 0L, "Do not advertise removed receiver");
        test.assertValueEqual(crate.insertEmc(20, EmcAction.EXECUTE), 0L, "Never transfer into removed crate");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void invalidSavedCrateCannotResumeWithoutAModule(GameTestHelper test) {
        var crate = crate(test, Items.STICK).crate;
        var registry = test.getLevel().registryAccess();
        var saved = crate.saveWithoutMetadata(registry);
        saved.putBoolean("Running", true);
        saved.putLong("Buffer", Long.MIN_VALUE);
        crate.loadWithComponents(saved, registry);
        test.assertFalse(crate.running(), "Stale running flag without module");
        test.assertValueEqual(crate.availableEmc(), 0L, "Negative saved buffer");
        crate.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        test.assertFalse(crate.running(), "Installing the module cannot silently start a job");
        crate.toggleRunning();
        crate.setTarget(ItemStack.EMPTY);
        test.assertFalse(crate.running(), "Clearing the target stops a job");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void staleTableOutputRequiresKnowledgeForBothClickPaths(GameTestHelper test) {
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "StaleOutput"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var inv = table.transmutationInventory;
        var sample = new ItemStack(Items.DIAMOND);
        long unit = Prices.of(player).stack(sample);
        inv.addEmc(BigInteger.valueOf(unit * 2));
        inv.provider.addKnowledge(sample);
        inv.writeIntoOutputSlot(0, sample);
        test.assertTrue(inv.provider.removeKnowledge(sample) && table.getSlot(11).hasItem(), "Stale displayed item");
        test.assertTrue(table.getSlot(11).remove(1).isEmpty(), "Normal pickup checks knowledge");
        table.quickMoveStack(player, 11);
        test.assertValueEqual(inv.getAvailableEmcAsLong(), unit * 2, "Shift pickup must not bill forgotten items");
        test.assertFalse(player.getInventory().contains(sample), "No forgotten output delivered");
        inv.provider.addKnowledge(sample);
        inv.writeIntoOutputSlot(0, sample);
        table.quickMoveStack(player, 11);
        test.assertValueEqual(inv.getAvailableEmcAsLong(), 0L, "Normal shift purchase remains available");
        test.assertValueEqual(player.getInventory().countItem(Items.DIAMOND), 2, "Buy exactly the affordable amount");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void renamedSlabsKeepNativeResale(GameTestHelper test) {
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "NamedSlab"));
        TechnologyData.get(test.getLevel()).unlock(player.getUUID(), Tech.ALL);
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var slab = new ItemStack(Items.BLACKSTONE_SLAB, 4);
        slab.set(DataComponents.CUSTOM_NAME, Component.literal("Keep me"));
        long unit = IEMCProxy.INSTANCE.getSellValue(slab);
        test.assertTrue(unit > 0 && Prices.of(player).sell(slab) == unit, "Keep ProjectE value on renamed slabs");
        test.assertTrue(table.getSlot(9).mayPlace(slab), "Sub-unit purchase price cannot block resale");
        table.getSlot(27).set(slab.copy());
        table.quickMoveStack(player, 27);
        test.assertFalse(table.getSlot(27).hasItem(), "Shift-click sells all slabs");
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), 4L * unit, "Native slab payout");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void transmutationTableAcceptsBooks(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "BookTest"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var slot = table.getSlot(9);
        var press = Tech.PRESS.book.get().getDefaultInstance();
        test.assertTrue(slot.mayPlace(press), "Book in ProjectE fire slot");
        slot.set(press);
        test.assertFalse(slot.mayPlace(press), "Reject duplicate");
        test.assertTrue((Prices.of(player).mask & Tech.PRESS.bit()) != 0, "Learned via table");
        var sheet = AllItems.IRON_SHEET.asStack();
        test.assertTrue(slot.mayPlace(sheet), "Derived item learning");
        test.assertTrue(table.getSlot(0).mayPlace(sheet), "Personal EMC recognized by input slots");
        var inv = table.transmutationInventory;
        inv.addEmc(BigInteger.valueOf(256));
        inv.writeIntoOutputSlot(0, sheet);
        test.assertTrue(table.getSlot(11).getItem().isEmpty(), "Requires item knowledge");
        slot.set(sheet);
        test.assertValueEqual(inv.getAvailableEmcAsLong(), 512L, "First iron sheet pays 256 EMC");
        inv.writeIntoOutputSlot(0, sheet);
        test.assertTrue(table.getSlot(11).remove(1).is(sheet.getItem()), "Exchange via ProjectE");
        test.assertValueEqual(inv.getAvailableEmcAsLong(), 256L, "Buying the sheet back restores the initial balance");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void fluidAndSuperheat(GameTestHelper test) {
        var f = crate(test, Items.LAVA_BUCKET);
        var data = TechnologyData.get(test.getLevel());
        var c = f.crate;
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        data.unlock(f.owner, Tech.MIX);
        var lava = ItemInfo.fromItem(Items.LAVA_BUCKET);
        test.assertTrue(c.prices().routes(lava).stream().noneMatch(r -> (r.required() & Tech.SUPERHEAT.bit()) != 0),
                "Mixer alone cannot superheat");
        data.unlock(f.owner, Tech.SUPERHEAT);
        var boiling = c.prices().routes(lava).stream().filter(r -> (r.required() & Tech.SUPERHEAT.bit()) != 0).findFirst().orElseThrow();
        test.assertValueEqual(boiling.inputs().getFirst().units(), 20, "Twenty batches of 50 mB");
        test.assertValueEqual(boiling.charges().size(), 1, "No additional charcoal");
        for (var tech : List.of(Tech.PRESS, Tech.CRUSH, Tech.FILL)) data.unlock(f.owner, tech);
        var cake = ItemInfo.fromItem(AllItems.BLAZE_CAKE.get());
        var filling = c.prices().routes(cake).stream().filter(r -> (r.required() & Tech.FILL.bit()) != 0).findFirst().orElseThrow();
        var fee = filling.charges().getFirst();
        test.assertValueEqual(fee.amount().multiply(4).intValue(), 1, "Quarter bucket");
        test.assertValueEqual(fee.options().getFirst().value(i -> i.equals(lava) ? 1000 : 600), 400L, "Deduct empty bucket");
        test.assertTrue(c.prices().value(cake) > 0, "Recursive blaze cake cost");
        c.slots().setStackInSlot(0, new ItemStack(Items.COBBLESTONE, 20));
        c.slots().setStackInSlot(1, new ItemStack(Items.BUCKET));
        c.slots().setStackInSlot(2, AllItems.BLAZE_CAKE.asStack());
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Use stored cake");
        test.assertValueEqual(total(c, Items.LAVA_BUCKET), 1L, "Bucket of lava");
        test.assertValueEqual(total(c, Items.BUCKET), 0L, "No shell duplication");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void drainKeepsContainers(GameTestHelper test) {
        var honey = BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:honey_bucket"));
        var f = crate(test, honey);
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.DRAIN);
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, new ItemStack(Items.HONEY_BOTTLE, 4));
        c.slots().setStackInSlot(1, new ItemStack(Items.BUCKET));
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Drain into a bucket");
        test.assertValueEqual(total(c, Items.GLASS_BOTTLE), 4L, "Four bottles returned exactly once");
        test.assertValueEqual(total(c, honey), 1L, "One honey bucket");
        test.assertValueEqual(total(c, Items.BUCKET), 0L, "One empty bucket used");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void expectedAssemblyCharge(GameTestHelper test) {
        var f = crate(test, AllItems.PRECISION_MECHANISM.get());
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.ALL);
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, AllItems.GOLDEN_SHEET.asStack());
        c.slots().setStackInSlot(1, AllBlocks.COGWHEEL.asStack(5));
        c.slots().setStackInSlot(2, AllBlocks.LARGE_COGWHEEL.asStack(5));
        c.slots().setStackInSlot(3, new ItemStack(Items.IRON_NUGGET, 5));
        var p = c.prices();
        var r = p.routes(ItemInfo.fromItem(c.target().getItem())).stream()
                .filter(route -> (route.required() & Tech.ASSEMBLY.bit()) != 0).findFirst().orElseThrow();
        var full = r.cost(p::value);
        test.assertTrue(full != null, "Assembly components have EMC");
        var surcharge = Route.ceil(full.divide(4));
        c.insertEmc(surcharge.longValueExact(), EmcAction.EXECUTE);
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Expected-cost assembly");
        test.assertValueEqual(plan.cost(), surcharge, "One 25% supplement for 80% success");
        test.assertValueEqual(c.snapshot().stock().size(), 1, "No failure rewards or transitional items");
        test.assertValueEqual(total(c, AllItems.PRECISION_MECHANISM.get()), 1L, "One finished mechanism");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void deployerToolWear(GameTestHelper test) {
        var f = crate(test, AllItems.POLISHED_ROSE_QUARTZ.get());
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.DEPLOY);
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        c.slots().setStackInSlot(0, AllItems.ROSE_QUARTZ.asStack());
        c.slots().setStackInSlot(1, AllItems.SAND_PAPER.asStack());
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Polish with sandpaper");
        test.assertTrue(c.snapshot().stock().keySet().stream().anyMatch(i ->
                i.createStack().is(AllItems.SAND_PAPER.get()) && i.createStack().getDamageValue() == 1),
                "Sandpaper takes one damage");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void technologyOnlyCrateResale(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "CrateSale"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var fire = table.getSlot(9);
        fire.set(Tech.ALL.book.get().getDefaultInstance());
        var prices = Prices.of(player);
        var stack = CreateEmc.CRATE_ITEM.get().getDefaultInstance();
        var item = ItemInfo.fromStack(stack);
        test.assertValueEqual(Knowledge.value(item), 0L, "Crate has no native EMC");
        long payout = moze_intel.projecte.utils.EMCHelper.getEmcSellValue(prices.value(item));
        test.assertTrue(payout > 0 && payout <= prices.value(item), "Crate has a bounded positive payout");
        test.assertTrue(fire.mayPlace(stack), "Fire slot accepts crate");
        fire.set(stack);
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), payout, "Pay for first crate");
        table.getSlot(27).set(item.createStack().copyWithCount(2));
        table.quickMoveStack(player, 27);
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), payout * 3, "Shift sale pays for both crates");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void discountedExchangesAllowResaleProfit(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "PriceTest"));
        var table = new moze_intel.projecte.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var inv = table.transmutationInventory;
        table.getSlot(9).set(Tech.ALL.book.get().getDefaultInstance());
        var prices = Prices.of(player);
        var proxy = moze_intel.projecte.api.proxy.IEMCProxy.INSTANCE;
        var item = ItemInfo.fromItem(Items.OAK_PLANKS);
        long purchase = prices.exchange(item);
        long sale = proxy.getSellValue(item);
        test.assertTrue(purchase > 0 && sale > purchase, "Discounted plank with profitable resale");
        table.getSlot(9).set(item.createStack());
        long balance = sale;
        test.assertValueEqual(inv.getAvailableEmcAsLong(), balance, "Full payout for a fresh sample");
        for (int i = 0; i < 5; i++) {
            inv.writeIntoOutputSlot(0, item.createStack());
            var bought = table.getSlot(11).remove(1);
            test.assertTrue(bought.is(item.getItem()), "Discounted output is available");
            balance -= purchase;
            test.assertValueEqual(inv.getAvailableEmcAsLong(), balance, "Deduct only personal EMC");
            table.getSlot(9).set(bought);
            balance += sale;
            test.assertValueEqual(inv.getAvailableEmcAsLong(), balance, "Keep each purchase and resale spread");
        }
        var source = table.getSlot(27);
        source.set(item.createStack().copyWithCount(2));
        table.quickMoveStack(player, 27);
        test.assertTrue(!source.hasItem(), "Shift sale consumes both items");
        test.assertValueEqual(inv.getAvailableEmcAsLong(), balance + 2 * sale, "Full payout on shift sale");
        FluidFixture.run(() -> {
            var diamond = new ItemStack(Items.DIAMOND);
            test.assertTrue(proxy.getSellValue(diamond) < prices.stack(diamond), "Fixture applies a loss");
            test.assertValueEqual(prices.sell(diamond), proxy.getSellValue(diamond), "Keep lower ProjectE payout");
        });
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void batchRoundingOnlyAffectsPurchases(GameTestHelper test) {
        var f = crate(test, Items.OAK_PLANKS);
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.CUT);
        var p = f.crate.prices();
        long log = p.stack(new ItemStack(Items.STRIPPED_OAK_LOG));
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        test.assertValueEqual(p.exchange(plank), log / 6L, "Floor the unit purchase price");
        test.assertValueEqual(p.sell(plank.createStack()), 8L, "Keep native plank resale");
        FluidFixture.run(() -> test.assertValueEqual(p.sell(plank.createStack()), 7L, "90% of native 8 rounds down once"));
        test.assertValueEqual(p.exchange(ItemInfo.fromItem(Items.STICK)), 2L, "Vanilla crafting propagates purchase discounts");
        var slab = ItemInfo.fromItem(Items.BLACKSTONE_SLAB);
        test.assertValueEqual(p.exchange(slab), 2L, "Cutting alone leaves blackstone slabs priced");
        test.assertValueEqual(p.sell(slab.createStack()), 2L, "Cutting alone keeps the same payout");
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.ALL);
        var all = f.crate.prices();
        test.assertValueEqual(all.exchange(slab), 0L, "A half-EMC slab cannot be bought for a whole EMC");
        test.assertValueEqual(all.sell(slab.createStack()), 2L, "A sub-unit purchase quote preserves the original payout");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void zincAndBrassFollowIngotPrices(GameTestHelper test) {
        var f = crate(test, Items.BOOK);
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.ALL);
        var prices = f.crate.prices();
        for (String metal : List.of("zinc", "brass")) {
            for (var form : java.util.Map.of("ingot", 128L, "nugget", 14L, "block", 1152L).entrySet()) {
                var id = ResourceLocation.fromNamespaceAndPath("create", metal + "_" + form.getKey());
                var info = ItemInfo.fromItem(BuiltInRegistries.ITEM.getOptional(id).orElseThrow());
                test.assertValueEqual(prices.exchange(info), form.getValue().longValue(), "Exchange " + id);
                test.assertValueEqual(prices.sell(info.createStack()), form.getValue().longValue(), "Recycle " + id);
            }
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void nativeResaleSurvivesTechnologyChanges(GameTestHelper test) {
        var level = test.getLevel();
        for (int scenario = -1; scenario < Tech.values().length; scenario++) {
            var tech = scenario < 0 ? null : Tech.values()[scenario];
            var owner = UUID.randomUUID();
            if (tech != null) TechnologyData.get(level).unlock(owner, tech);
            var prices = Prices.get(level, owner);
            int checked = 0;
            for (var item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                var info = ItemInfo.fromItem(item);
                var stack = info.createStack();
                long original = IEMCProxy.INSTANCE.getSellValue(stack);
                if (original <= 0) continue;
                test.assertValueEqual(prices.sell(stack), original, tech + " native resale of " + info);
                checked++;
            }
            test.assertTrue(checked > 100, "Resale audit must cover the loaded pack");
            com.mojang.logging.LogUtils.getLogger().info("Checked {} native payouts at {}", checked, tech == null ? "base" : tech);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void conversionMaterialsKeepTheirValue(GameTestHelper test) {
        var f = crate(test, Items.GOLD_NUGGET);
        var c = f.crate;
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.ALL);
        var prices = c.prices();
        for (var item : List.of(Items.GOLD_INGOT, Items.IRON_INGOT, Items.COPPER_INGOT, Items.DIAMOND, Items.EMERALD)) {
            var info = ItemInfo.fromItem(item);
            test.assertValueEqual(prices.exchange(info), Knowledge.value(info), "Keep base value of " + item);
        }
        for (var item : List.of(Items.GOLD_INGOT, Items.IRON_INGOT, Items.COPPER_INGOT)) {
            var ingot = ItemInfo.fromItem(item);
            var nugget = prices.routes(ingot).stream().filter(r -> r.grid() != null && r.inputs().size() == 9
                            && r.inputs().stream().allMatch(i -> i.choices().equals(r.inputs().getFirst().choices())))
                    .findFirst().orElseThrow().inputs().getFirst().choices().getFirst();
            test.assertTrue(prices.exchange(nugget) * 9 >= prices.sell(ingot.createStack()), "Packing " + item);
            test.assertTrue(prices.sell(nugget.createStack()) * 9 <= prices.exchange(ingot), "Unpacking " + item);
        }
        c.slots().setStackInSlot(CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        Knowledge.learn(level, f.owner, Set.of(ItemInfo.fromItem(Items.RED_SAND)));
        c.insertEmc(27, EmcAction.EXECUTE);
        test.assertTrue(c.planner().craftOnce(c.snapshot(), c.target()) == null, "No cheap virtual red sand washing");
        c.slots().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT));
        var plan = c.planner().craftOnce(c.snapshot(), c.target());
        test.assertTrue(plan != null && c.commit(plan), "Existing ingots can still be unpacked");
        test.assertValueEqual(total(c, Items.GOLD_NUGGET), 9L, "All nuggets returned");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void automatedSalesUseNativePayouts(GameTestHelper test) {
        var f = crate(test, Items.BOOK);
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.ALL);
        var prices = f.crate.prices();
        var proxy = moze_intel.projecte.api.proxy.IEMCProxy.INSTANCE;
        var item = prices.extensions().stream().filter(i -> prices.value(i) > 0
                && proxy.getSellValue(i) > prices.value(i) && proxy.getSellValue(i) < 8192 && prices.sell(i.createStack()) > 0)
                .min(java.util.Comparator.comparing(ItemInfo::toString)).orElseThrow();
        long price = prices.exchange(item);
        Knowledge.learn(level, f.owner, Set.of(item));
        f.crate.setTarget(item.createStack());
        f.crate.insertEmc(price * 3, EmcAction.EXECUTE);
        var hopper = f.crate.automation(Direction.UP);
        var server = level.getServer();
        var previous = server.getSingleplayerProfile();
        try {
            server.setSingleplayerProfile(new com.mojang.authlib.GameProfile(f.owner, "SoloTest"));
            var pos = CRATE.east();
            for (var block : List.of(PEBlocks.CONDENSER.getBlock(), PEBlocks.CONDENSER_MK2.getBlock())) {
                test.setBlock(pos, block);
                CondenserBlockEntity condenser = test.getBlockEntity(pos);
                condenser.setLockInfoFromPacket(ItemInfo.fromItem(Items.DIAMOND));
                condenser.requiredEmc = 8192;
                condenser.getInput().setStackInSlot(0, hopper.extractItem(CrateEntity.STORAGE, 1, false));
                CondenserBlockEntity.tickServer(level, condenser.getBlockPos(), condenser.getBlockState(), condenser);
                test.assertValueEqual(condenser.getStoredEmc(), proxy.getSellValue(item), "Condenser retains native resale");
                var unsellable = Tech.FAN.book.toStack();
                test.assertValueEqual(prices.sell(unsellable), 0L, "Technology books cannot be recycled");
                condenser.getInput().setStackInSlot(0, unsellable);
                CondenserBlockEntity.tickServer(level, condenser.getBlockPos(), condenser.getBlockState(), condenser);
                test.assertTrue(condenser.getInput().getStackInSlot(0).is(Tech.FAN.book.get()),
                        "Do not destroy zero-payout inputs");
                var nugget = ItemInfo.fromItem(Items.GOLD_NUGGET);
                condenser.setLockInfoFromPacket(nugget);
                condenser.requiredEmc = Knowledge.value(nugget);
                CondenserBlockEntity.tickServer(level, condenser.getBlockPos(), condenser.getBlockState(), condenser);
                test.assertValueEqual(condenser.requiredEmc, prices.exchange(nugget), "Condenser respects the packing floor");
            }
            test.setBlock(pos, PEBlocks.RELAY.getBlock());
            RelayMK1BlockEntity relay = test.getBlockEntity(pos);
            relay.getInput().insertItem(0, hopper.extractItem(CrateEntity.STORAGE, 1, false), false);
            RelayMK1BlockEntity.tickServer(level, relay.getBlockPos(), relay.getBlockState(), relay);
            test.assertValueEqual(relay.getStoredEmc(), proxy.getSellValue(item), "Relay retains native resale");
            test.assertValueEqual(f.crate.getStoredEmc(), 0L, "Paid for all three extractions");
        } finally {
            server.setSingleplayerProfile(previous);
        }
        test.succeed();
    }

    private record Fixture(CrateEntity crate, UUID owner) {}

    private static Fixture crate(GameTestHelper test, Item target) {
        test.setBlock(CRATE, CreateEmc.CRATE.get());
        CrateEntity crate = test.getBlockEntity(CRATE);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        crate.claim(player);
        crate.setTarget(new ItemStack(target));
        return new Fixture(crate, player.getUUID());
    }

    private static long total(CrateEntity crate, Item item) {
        return crate.snapshot().stock().getOrDefault(ItemInfo.fromItem(item), 0L);
    }
}
