package dev.createemc;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.schematics.SchematicItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.simibubi.create.foundation.utility.CreatePaths;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.gameObjs.registries.PEBlocks;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.cannon.CannonSupply;
import dev.createemc.cannon.EmcChecklist;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateMenu;
import dev.createemc.emc.Knowledge;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemUtil;
import net.neoforged.neoforge.transfer.transaction.Transaction;

@EventBusSubscriber(modid = CreateEmc.ID)
public final class CrateGameTests {
    private static final BlockPos CRATE = new BlockPos(2, 1, 2);
    private static final Identifier STRUCTURE = id("crate_test");
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("crate_migrates_legacy_slots_and_exposes_double_chest_storage", CrateGameTests::crateMigratesLegacySlotsAndExposesDoubleChestStorage),
            Map.entry("revised_recipes_use_new_ingredients_and_return_the_stone", CrateGameTests::revisedRecipesUseNewIngredientsAndReturnTheStone),
            Map.entry("creative_items_use_the_dedicated_tab", CrateGameTests::creativeItemsUseTheDedicatedTab),
            Map.entry("emc_book_formats_counts_and_paginates_like_create", CrateGameTests::emcBookFormatsCountsAndPaginatesLikeCreate),
            Map.entry("wireless_conversion_expands_to_base_ingredients", CrateGameTests::wirelessConversionExpandsToBaseIngredients),
            Map.entry("recipe_choice_leaves_materials_for_following_slots", CrateGameTests::recipeChoiceLeavesMaterialsForFollowingSlots),
            Map.entry("exchange_charges_only_extracted_items", CrateGameTests::exchangeChargesOnlyExtractedItems),
            Map.entry("standalone_crafts_and_learns_intermediate_and_result", CrateGameTests::standaloneCraftsAndLearnsIntermediateAndResult),
            Map.entry("cannon_requires_finished_crushing_wheel", CrateGameTests::cannonRequiresFinishedCrushingWheel),
            Map.entry("cannon_exchanges_learned_gunpowder", CrateGameTests::cannonExchangesLearnedGunpowder),
            Map.entry("checklist_deducts_stored_base_ingredients", CrateGameTests::checklistDeductsStoredBaseIngredients),
            Map.entry("collectors_push_and_condensers_supply_on_demand", CrateGameTests::collectorsPushAndCondensersSupplyOnDemand),
            Map.entry("cannon_crafts_blueprint_block", CrateGameTests::cannonPrintsBothChecklistsAndCraftsBlueprintBlock)
    );

    @SubscribeEvent
    public static void registerFunctions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry ->
                TESTS.forEach((name, function) -> registry.register(id(name), function)));
    }

    @SubscribeEvent
    public static void registerTests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("game_tests"), new TestEnvironmentDefinition.AllOf(List.of()));
        TESTS.keySet().forEach(name -> {
            int timeout = name.startsWith("cannon_") ? 180 : 100;
            var data = new TestData<>(environment, Level.OVERWORLD, STRUCTURE, timeout, 0, true,
                    Rotation.NONE, false, 1, 1, true, 5);
            var function = ResourceKey.create(Registries.TEST_FUNCTION, id(name));
            event.registerTest(id(name), new FunctionGameTestInstance(function, data));
        });
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(CreateEmc.ID, name);
    }

    public static void crateMigratesLegacySlotsAndExposesDoubleChestStorage(GameTestHelper test) {
        var crate = crate(test, Items.COBBLESTONE).crate;
        var registries = test.getLevel().registryAccess();
        var star = PEItems.KLEIN_STAR_EIN.asStack();
        var module = CreateEmc.MODULE.get().getDefaultInstance();
        var target = new ItemStack(Items.STONE);
        var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
        var inventory = saved.child("Items");
        inventory.putInt("Size", 30);
        var items = inventory.childrenList("Items");
        int index = 26;
        for (var stack : List.of(new ItemStack(Items.IRON_INGOT, 64), star, module, target)) {
            var entry = items.addChild();
            entry.putInt("Slot", index++);
            // Keep the original flat layout and integer slot independent of the current save codec.
            entry.putString("id", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
            entry.putInt("count", stack.getCount());
        }
        saved.putBoolean("Running", true);
        crate.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved.buildResult()));

        test.assertTrue(ItemStack.matches(ItemUtil.getStack(crate.slots(), CrateEntity.STAR), star), "Legacy star slot");
        test.assertTrue(ItemStack.matches(ItemUtil.getStack(crate.slots(), CrateEntity.MODULE), module), "Legacy module slot");
        test.assertTrue(ItemStack.matches(crate.target(), target) && crate.running(), "Legacy target and running state");
        test.assertValueEqual(total(crate, Items.IRON_INGOT), 64L, "Legacy storage");
        test.assertTrue(ItemUtil.getStack(crate.slots(), 27).isEmpty(), "Expansion starts with empty storage slots");

        var automation = crate.automation(null);
        test.assertValueEqual(automation.size(), 55, "54 physical slots and one virtual output");
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(automation.insert(53, ItemResource.of(Items.GOLD_INGOT), 64, transaction),
                    64, "Automation should be able to fill the last physical slot");
            transaction.commit();
        }
        crate.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, crate.saveWithoutMetadata(registries)));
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

    public static void revisedRecipesUseNewIngredientsAndReturnTheStone(GameTestHelper test) {
        var level = test.getLevel();
        var stone = PEItems.PHILOSOPHERS_STONE.asStack();
        stone.set(DataComponents.CUSTOM_NAME, Component.literal("Catalyst"));
        CraftingInput crateInput = CraftingInput.of(3, 3, List.of(
                AllItems.BRASS_SHEET.asStack(), stone, AllItems.BRASS_SHEET.asStack(),
                AllBlocks.ANDESITE_CASING.asStack(), new ItemStack(PEBlocks.ALCHEMICAL_CHEST), AllBlocks.ANDESITE_CASING.asStack(),
                AllItems.BRASS_SHEET.asStack(), AllItems.PRECISION_MECHANISM.asStack(), AllItems.BRASS_SHEET.asStack()));
        var recipes = level.getServer().getRecipeManager();
        var crateRecipe = recipes.getRecipeFor(RecipeType.CRAFTING, crateInput, level).orElseThrow().value();
        test.assertTrue(crateRecipe.assemble(crateInput).is(CreateEmc.CRATE_ITEM.get()), "Crate recipe output");
        var leftovers = crateRecipe.getRemainingItems(crateInput);
        test.assertTrue(ItemStack.matches(leftovers.get(1), stone), "The Philosopher's Stone is returned with its components");
        test.assertValueEqual(leftovers.stream().filter(stack -> !stack.isEmpty()).count(), 1L, "Only the stone is returned");

        CraftingInput moduleInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, AllItems.BRASS_SHEET.asStack(), ItemStack.EMPTY,
                AllItems.IRON_SHEET.asStack(), new ItemStack(Items.CRAFTER), AllItems.ELECTRON_TUBE.asStack(),
                ItemStack.EMPTY, AllItems.PRECISION_MECHANISM.asStack(), ItemStack.EMPTY));
        var moduleRecipe = recipes.getRecipeFor(RecipeType.CRAFTING, moduleInput, level).orElseThrow().value();
        test.assertTrue(moduleRecipe.assemble(moduleInput).is(CreateEmc.MODULE.get()),
                "An iron sheet and electron tube match the module recipe");
        test.succeed();
    }

    public static void creativeItemsUseTheDedicatedTab(GameTestHelper test) {
        var parameters = new CreativeModeTab.ItemDisplayParameters(test.getLevel().enabledFeatures(), false,
                test.getLevel().registryAccess());
        var tab = CreateEmc.CREATIVE_TAB.get();
        var redstone = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(CreativeModeTabs.REDSTONE_BLOCKS);
        tab.buildContents(parameters);
        redstone.buildContents(parameters);
        var crate = CreateEmc.CRATE_ITEM.get().getDefaultInstance();
        var module = CreateEmc.MODULE.get().getDefaultInstance();
        test.assertTrue(tab.contains(crate) && tab.contains(module), "The EMC tab should contain both items");
        test.assertFalse(redstone.contains(crate) || redstone.contains(module), "The EMC items should be absent from the redstone tab");
        test.succeed();
    }

    public static void emcBookFormatsCountsAndPaginatesLikeCreate(GameTestHelper test) {
        crate(test, Items.IRON_INGOT);
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var checklist = new EmcChecklist(test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class));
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

    public static void wirelessConversionExpandsToBaseIngredients(GameTestHelper test) {
        Item linked = BuiltInRegistries.ITEM.getOptional(Identifier.fromNamespaceAndPath("create_connected", "linked_transmitter"))
                .orElse(Items.STRUCTURE_VOID);
        if (linked != Items.STRUCTURE_VOID) {
            var recipes = test.getLevel().getServer().getRecipeManager();
            for (String variant : List.of("linked_transmitter", "redstone_link")) {
                var recipe = Identifier.fromNamespaceAndPath("create_connected", "crafting/kinetics/" + variant + "_from_conversion");
                test.assertTrue(recipes.byKey(ResourceKey.create(Registries.RECIPE, recipe)).isPresent(), "Create: Connected's conversion recipe must be available: " + recipe);
            }
        }
        CrateEntity crate = crate(test, linked).crate;
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        Item terminal = AllBlocks.REDSTONE_LINK.get().asItem();
        Item coil = AllItems.TRANSMITTER.get();
        Item casing = AllBlocks.ANDESITE_CASING.get().asItem();
        Item plate = AllItems.COPPER_SHEET.get();
        var missing = crate.planner().acquire(crate.snapshot(), new ItemStack(linked), 1, true).missing();
        test.assertValueEqual(missing.getOrDefault(ItemInfo.fromItem(casing), 0L), 1L, "Andesite casing required for the direct terminal recipe");
        test.assertValueEqual(missing.getOrDefault(ItemInfo.fromItem(plate), 0L), 3L, "Copper sheets required to craft the coil");
        test.assertFalse(missing.containsKey(ItemInfo.fromItem(linked)) || missing.containsKey(ItemInfo.fromItem(terminal))
                || missing.containsKey(ItemInfo.fromItem(coil)), "The forecast should expand the wireless parts");

        State materials = new State(List.of(new ItemStack(plate, 3), new ItemStack(Items.LIGHTNING_ROD.weathering().unaffected()),
                new ItemStack(Items.REDSTONE), new ItemStack(casing), new ItemStack(linked)));
        State plan = crate.planner().craftOnce(materials, new ItemStack(linked));
        test.assertTrue(plan != null, "The controller must be craftable from its base ingredients");
        test.assertValueEqual(plan.stock().get(ItemInfo.fromItem(linked)), 2L, "Crafting must add to stock rather than recycle the existing transmitter");
        test.assertValueEqual(plan.stock().get(ItemInfo.fromItem(terminal)), 1L, "One terminal left from the two-item recipe");
        test.succeed();
    }

    public static void recipeChoiceLeavesMaterialsForFollowingSlots(GameTestHelper test) {
        Fixture fixture = crate(test, Items.REPEATING_COMMAND_BLOCK);
        CrateEntity crate = fixture.crate;
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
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

    public static void exchangeChargesOnlyExtractedItems(GameTestHelper test) {
        Fixture fixture = crate(test, Items.DIAMOND);
        CrateEntity crate = fixture.crate;
        var info = ItemInfo.fromItem(Items.DIAMOND);
        long unit = Knowledge.value(info);
        test.assertTrue(unit > 0, "Equivox must have mapped diamonds");
        ItemStack star = PEItems.KLEIN_STAR_EIN.asStack();
        var battery = star.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY);
        battery.insertEmc(star, unit * 2, EmcAction.EXECUTE);
        setSlot(crate, CrateEntity.STAR, star);

        var output = test.getLevel().getCapability(Capabilities.Item.BLOCK, crate.getBlockPos(), Direction.DOWN);
        var diamond = ItemResource.of(Items.DIAMOND);
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(CrateEntity.STORAGE, diamond, 64, transaction), 0,
                    "Unlearned diamonds must not be exchanged");
        }
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(info));
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(CrateEntity.STORAGE, ItemResource.of(Items.EMERALD), 1, transaction),
                    0, "The requested item must match the target");
            test.assertValueEqual(output.extract(CrateEntity.STORAGE, diamond, 64, transaction), 2, "Simulated output");
            test.assertValueEqual(output.extract(CrateEntity.STORAGE, diamond, 1, transaction), 0, "The reservation holds the EMC");
        }
        test.assertValueEqual(crate.availableEmc(), unit * 2, "EMC after simulation");
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(CrateEntity.STORAGE, diamond, 1, transaction), 1, "Extracted diamonds");
            transaction.commit();
        }
        test.assertValueEqual(crate.availableEmc(), unit, "EMC after one diamond");
        test.succeed();
    }

    public static void standaloneCraftsAndLearnsIntermediateAndResult(GameTestHelper test) {
        Fixture fixture = crate(test, Items.STICK);
        CrateEntity crate = fixture.crate;
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(crate, 0, new ItemStack(Items.OAK_LOG));
        crate.toggleRunning();
        test.succeedWhen(() -> {
            test.assertValueEqual(total(crate, Items.STICK), 4L, "Crafted sticks");
            test.assertValueEqual(total(crate, Items.OAK_PLANKS), 2L, "Leftover planks");
            var learned = Knowledge.learned(test.getLevel(), fixture.owner);
            test.assertTrue(learned.test(ItemInfo.fromItem(Items.STICK)), "The result should be learned");
            test.assertTrue(learned.test(ItemInfo.fromItem(Items.OAK_PLANKS)), "The intermediate should be learned");
        });
    }

    public static void cannonExchangesLearnedGunpowder(GameTestHelper test) {
        Fixture fixture = crate(test, Items.DIAMOND);
        CrateEntity crate = fixture.crate;
        var powder = ItemInfo.fromItem(Items.GUNPOWDER);
        long price = Knowledge.exchangeValue(powder);
        test.assertTrue(price > 0, "Gunpowder must have an EMC price");
        crate.insertEmc(price * 2, EmcAction.EXECUTE);
        setSlot(crate, 0, new ItemStack(Items.STONE));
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

    public static void cannonRequiresFinishedCrushingWheel(GameTestHelper test) {
        Item target = AllBlocks.CRUSHING_WHEEL.asItem();
        CrateEntity crate = crate(test, target).crate;
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(crate, 0, AllItems.ANDESITE_ALLOY.asStack(16));
        setSlot(crate, 1, new ItemStack(Items.OAK_PLANKS, 4));
        setSlot(crate, 2, new ItemStack(Items.STONE));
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
            setSlot(crate, 3, new ItemStack(target));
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
                                                          net.minecraft.world.level.block.Block block, String filename) {
        BlockPos cannonPos = CRATE.east();
        test.setBlock(cannonPos, AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(cannonPos, SchematicannonBlockEntity.class);
        BlockPos source = new BlockPos(5, 1, 2);
        test.setBlock(source.below(), Blocks.STONE);
        test.setBlock(target.below(), Blocks.STONE);
        test.setBlock(source, block);
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(test.getLevel(), test.absolutePos(source), new BlockPos(1, 1, 1), false, List.of());
        var directory = CreatePaths.UPLOADED_SCHEMATICS_DIR.resolve(CreateEmc.ID + "_test");
        try {
            Files.createDirectories(directory);
            NbtIo.writeCompressed(template.save(new CompoundTag()), directory.resolve(filename));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        ItemStack blueprint = SchematicItem.create(test.getLevel(), filename, directory.getFileName().toString());
        blueprint.set(AllDataComponents.SCHEMATIC_DEPLOYED, true);
        blueprint.set(AllDataComponents.SCHEMATIC_ANCHOR, test.absolutePos(target));
        cannon.inventory.setStackInSlot(0, blueprint);
        return cannon;
    }

    public static void checklistDeductsStoredBaseIngredients(GameTestHelper test) {
        Fixture fixture = crate(test, Items.KNOWLEDGE_BOOK);
        CrateEntity crate = fixture.crate;
        var redstone = ItemInfo.fromItem(Items.REDSTONE);
        var base = ItemInfo.fromItem(Items.DEBUG_STICK);
        test.assertValueEqual(Knowledge.value(base), 0L, "EMC of the test ingredient");
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(redstone));
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(crate, 0, new ItemStack(Items.DEBUG_STICK));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var demand = new StackRequirement(new ItemStack(Items.KNOWLEDGE_BOOK), ItemUseType.CONSUME);
        var estimate = CannonSupply.estimate(cannon, List.of(crate), List.of(new CannonSupply.Demand(demand, 1)));
        test.assertValueEqual(estimate.missing().get(base), 2L, "Two of the three base ingredients are still missing");
        test.assertValueEqual(estimate.emc(), BigInteger.valueOf(Knowledge.value(redstone)), "Cost of the learned material");
        test.assertValueEqual(total(crate, Items.DEBUG_STICK), 1L, "The checklist must leave inventory intact");
        setSlot(crate, 1, new ItemStack(Items.KNOWLEDGE_BOOK));
        State preview = crate.planner().previewCraft(crate.snapshot(), crate.target());
        test.assertTrue(preview != null, "A supported recipe can be previewed when ingredients are missing");
        test.assertValueEqual(preview.missing().get(base), 2L, "Preview still plans a new batch when the target is already in storage");
        test.assertValueEqual(preview.cost(), estimate.emc(), "Preview includes the EMC for the learned ingredient");
        test.assertValueEqual(total(crate, Items.DEBUG_STICK), 1L, "The preview must leave inventory intact");
        test.assertValueEqual(total(crate, Items.KNOWLEDGE_BOOK), 1L, "The preview must not produce items");
        test.succeed();
    }

    public static void collectorsPushAndCondensersSupplyOnDemand(GameTestHelper test) {
        Fixture fixture = crate(test, Items.COBBLESTONE);
        CrateEntity crate = fixture.crate;
        Knowledge.learn(test.getLevel(), fixture.owner, Set.of(ItemInfo.fromItem(Items.COBBLESTONE)));
        BlockPos machine = CRATE.east();
        test.setBlock(machine, PEBlocks.CONDENSER.getBlock());
        var condenser = test.getBlockEntity(machine, com.yaskulsky.equivox.gameObjs.block_entities.CondenserBlockEntity.class);
        CompoundTag tag = condenser.saveWithoutMetadata(test.getLevel().registryAccess());
        tag.putLong("emc", 128L);
        condenser.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, test.getLevel().registryAccess(), tag));
        try (var transaction = Transaction.openRoot()) {
            int extracted = crate.automation(null).extract(CrateEntity.STORAGE, ItemResource.of(Items.COBBLESTONE), 3, transaction);
            test.assertValueEqual(extracted, 3, "Condenser funds a simulated extraction");
        }
        test.assertValueEqual(condenser.getStoredEmc(), 128L, "Aborted extraction restores condenser EMC");
        test.assertTrue(crate.exchangeToStorage(false), "Adjacent condenser should fund a direct exchange");
        test.assertValueEqual(condenser.getStoredEmc(), 127L, "Remaining condenser EMC");

        test.setBlock(machine, PEBlocks.COLLECTOR_MK3.getBlock());
        test.setBlock(machine.above(), Blocks.GLOWSTONE);
        test.succeedWhen(() -> test.assertTrue(crate.getStoredEmc() > 0, "The collector should push EMC into the crate"));
    }

    public static void cannonPrintsBothChecklistsAndCraftsBlueprintBlock(GameTestHelper test) {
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
            setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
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
                    "Cannon crafting should grant Equivox knowledge");
        });
    }

    private record Fixture(CrateEntity crate, UUID owner) {}

    private static Fixture crate(GameTestHelper test, Item target) {
        if (Knowledge.value(ItemInfo.fromItem(Items.DIAMOND)) == 0) {
            // The headless test server does not perform the dedicated server's initial data pack sync.
            NeoForge.EVENT_BUS.post(new OnDatapackSyncEvent(test.getLevel().getServer().getPlayerList(), null));
        }
        test.setBlock(CRATE, CreateEmc.CRATE.get());
        CrateEntity crate = test.getBlockEntity(CRATE, CrateEntity.class);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        crate.claim(player);
        crate.setTarget(new ItemStack(target));
        return new Fixture(crate, player.getUUID());
    }

    private static void setSlot(CrateEntity crate, int slot, ItemStack stack) {
        crate.slots().set(slot, ItemResource.of(stack), stack.getCount());
    }

    private static long total(CrateEntity crate, Item item) {
        return crate.snapshot().stock().getOrDefault(ItemInfo.fromItem(item), 0L);
    }
}
