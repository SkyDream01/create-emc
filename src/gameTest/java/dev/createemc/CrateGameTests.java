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
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.gameObjs.block_entities.CondenserBlockEntity;
import com.yaskulsky.equivox.gameObjs.block_entities.RelayMK1BlockEntity;
import com.yaskulsky.equivox.gameObjs.registries.PEBlocks;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.backpack.BackpackGameTests;
import dev.createemc.backpack.BuildingGameTests;
import dev.createemc.cannon.CannonSupply;
import dev.createemc.cannon.EmcChecklist;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateMenu;
import dev.createemc.crate.CrateMenuGameTests;
import dev.createemc.crate.StockOrder.Status;
import static dev.createemc.crate.CrateMenuGameTests.stockTick;
import dev.createemc.emc.Knowledge;
import dev.createemc.energy.EnergyGameTests;
import dev.createemc.tech.*;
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
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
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
            Map.entry("pack_rule_sync", CrateGameTests::ruleSync),
            Map.entry("pack_heat", CrateGameTests::restrictedHeat),
            Map.entry("pack_independent_sources", CrateGameTests::independentSources),
            Map.entry("pack_intermediate", CrateGameTests::restrictedIntermediate),
            Map.entry("pack_cannon_reload", CrateGameTests::restrictedShot),
            Map.entry("pack_cannon_variant", CrateGameTests::exactShot),
            Map.entry("pack_external_process", CrateGameTests::externalProcess),
            Map.entry("pack_backpack", BuildingGameTests::restrictedBackpack),
            Map.entry("pack_controller_line", BuildingGameTests::controllerLine),
            Map.entry("stock_interleaves_with_shot", CrateGameTests::stockInterleavesWithShot),
            Map.entry("stock_waits_for_surplus_room", CrateGameTests::stockWaitsForSurplusRoom),
            Map.entry("fixed_progress_reload", CrateGameTests::fixedProgressReload),
            Map.entry("maintain_physical_only", CrateGameTests::maintainPhysicalOnly),
            Map.entry("stock_batch_surplus", CrateGameTests::stockBatchSurplus),
            Map.entry("stock_order_protocol", CrateMenuGameTests::stockOrderProtocol),
            Map.entry("crate_upgrade_118", CrateGameTests::crateUpgrade118),
            Map.entry("crate_supply_and_stock_are_independent", CrateGameTests::crateSupplyAndStockAreIndependent),
            Map.entry("preset_repeat", BuildingGameTests::presetRepeat),
            Map.entry("preset_guards", BuildingGameTests::presetGuards),
            Map.entry("preset_batch", BuildingGameTests::presetBatch),
            Map.entry("preset_controller", BuildingGameTests::presetController),
            Map.entry("preset_intermediates", BuildingGameTests::presetIntermediates),
            Map.entry("preset_limits", BuildingGameTests::presetLimits),
            Map.entry("checklist_sources", CrateGameTests::checklistSources),
            Map.entry("continuous_building", BuildingGameTests::continuousBuilding),
            Map.entry("building_budget", BuildingGameTests::buildingBudget),
            Map.entry("building_guards", BuildingGameTests::buildingGuards),
            Map.entry("building_variants", BuildingGameTests::buildingVariants),
            Map.entry("building_pick", BuildingGameTests::buildingPick),
            Map.entry("building_module", BuildingGameTests::buildingModule),
            Map.entry("building_full_inventory", BuildingGameTests::buildingFullInventory),
            Map.entry("building_session", BuildingGameTests::buildingSession),
            Map.entry("backpack_pickup_never_sells", BackpackGameTests::pickupNeverSells),
            Map.entry("cannon_resumes_after_ingredient_refill", CrateGameTests::cannonResumesAfterIngredientRefill),
            Map.entry("planner_reads_knowledge_on_each_request", CrateGameTests::plannerReadsKnowledgeOnEachRequest),
            Map.entry("cannon_rejects_replaced_external_source", CrateGameTests::cannonRejectsReplacedExternalSource),
            Map.entry("cannon_keeps_one_manufacturing_supplier", CrateGameTests::cannonKeepsOneManufacturingSupplier),
            Map.entry("cannon_combines_tool_uses", CrateGameTests::cannonCombinesToolUses),
            Map.entry("cannon_backtracks_across_targets", CrateGameTests::cannonBacktracksAcrossTargets),
            Map.entry("cheapest_complete_shot", CrateGameTests::cheapestCompleteShot),
            Map.entry("uneven_plank_stocks_fill_large_grids", CrateGameTests::unevenPlankStocksFillLargeGrids),
            Map.entry("overlapping_tags_and_large_batches", CrateGameTests::overlappingTagsAndLargeBatches),
            Map.entry("cycles_and_limits_are_not_leaves", CrateGameTests::cyclesAndLimitsAreNotLeaves),
            Map.entry("crate_tries_another_recipe_when_full", CrateGameTests::crateTriesAnotherRecipeWhenFull),
            Map.entry("backpack_retries_recipe_without_bottle", BackpackGameTests::backpackRetriesRecipeWithoutBottle),
            Map.entry("durability_reservations_respect_tool_count", CrateGameTests::durabilityReservationsRespectToolCount),
            Map.entry("cannon_ignores_non_positive_demands", CrateGameTests::cannonIgnoresNonPositiveDemands),
            Map.entry("mechanical_only_and_personal_price", BackpackGameTests::mechanicalOnlyAndPersonalPrice),
            Map.entry("shared_balance_and_stale_orders", BackpackGameTests::sharedBalanceAndStaleOrders),
            Map.entry("storage_craft_and_equip", BackpackGameTests::storageCraftAndEquip),
            Map.entry("automatic_batch_and_removal", BackpackGameTests::automaticBatchAndRemoval),
            Map.entry("no_space_no_learning_or_consumption", BackpackGameTests::noSpaceNoLearningOrConsumption),
            Map.entry("full_bag_can_deliver_whole_batches_to_cursor", BackpackGameTests::fullBagCanDeliverWholeBatchesToCursor),
            Map.entry("shift_craft_can_free_its_own_destination", BackpackGameTests::shiftCraftCanFreeItsOwnDestination),
            Map.entry("full_bag_falls_back_to_paid_exchange_without_losing_materials", BackpackGameTests::fullBagFallsBackToPaidExchangeWithoutLosingMaterials),
            Map.entry("stale_catalog_cannot_spend_after_forgetting", BackpackGameTests::staleCatalogCannotSpendAfterForgetting),
            Map.entry("process_credits_survive_reopening_and_stay_protected", BackpackGameTests::processCreditsSurviveReopeningAndStayProtected),
            Map.entry("recursive_manufacture_and_book", BackpackGameTests::recursiveManufactureAndBook),
            Map.entry("exchange_requires_real_resale_value", BackpackGameTests::exchangeRequiresRealResaleValue),
            Map.entry("quick_moves_follow_active_tab", BackpackGameTests::quickMovesFollowActiveTab),
            Map.entry("reject_stale_and_duplicate_sales", BackpackGameTests::rejectStaleAndDuplicateSales),
            Map.entry("hidden_slots_and_delayed_clicks_are_inert", BackpackGameTests::hiddenSlotsAndDelayedClicksAreInert),
            Map.entry("reject_replayed_and_cross_session_actions", BackpackGameTests::rejectReplayedAndCrossSessionActions),
            Map.entry("star_charger_uses_only_available_balance", BackpackGameTests::starChargerUsesOnlyAvailableBalance),
            Map.entry("star_capacity_and_full_wallet", BackpackGameTests::starCapacityAndFullWallet),
            Map.entry("charged_star_matches_table_resale", BackpackGameTests::chargedStarMatchesTableResale),
            Map.entry("impossible_star_charge_cannot_be_sold_at_table", BackpackGameTests::impossibleStarChargeCannotBeSoldAtTable),
            Map.entry("worn_pack_drops_only_once", BackpackGameTests::wornPackDropsOnlyOnce),
            Map.entry("invalid_stars_do_not_supply_or_absorb_energy", EnergyGameTests::invalidStarsDoNotSupplyOrAbsorbEnergy),
            Map.entry("star_charger_reserves_fractional_capacity", EnergyGameTests::starChargerReservesFractionalCapacity),
            Map.entry("table_respects_device_fraction_when_charging_star", EnergyGameTests::tableRespectsDeviceFractionWhenChargingStar),
            Map.entry("book_layouts_and_stations", TechnologyGameTests::bookLayoutsAndStations),
            Map.entry("books_consume_two_full_stars_of_their_tier", TechnologyGameTests::booksConsumeTwoFullStarsOfTheirTier),
            Map.entry("invalid_automation_requests_leave_stock_intact", CrateGameTests::invalidAutomationRequestsLeaveStockIntact),
            Map.entry("invalid_planning_amounts_cannot_create_stock", CrateGameTests::invalidPlanningAmountsCannotCreateStock),
            Map.entry("crate_menu_predicts_special_slots_like_the_server", CrateGameTests::crateMenuPredictsSpecialSlotsLikeTheServer),
            Map.entry("full_crate_charges_for_remaining_space_only", CrateGameTests::fullCrateChargesForRemainingSpaceOnly),
            Map.entry("cannon_rechecks_module_and_returns_external_items", CrateGameTests::cannonRechecksModuleAndReturnsExternalItems),
            Map.entry("all_survival_items_have_working_recipes", CrateGameTests::allSurvivalItemsHaveWorkingRecipes),
            Map.entry("crate_drops_retain_unused_fuel_even_without_emc", CrateGameTests::crateDropsRetainUnusedFuelEvenWithoutEmc),
            Map.entry("foreign_recipes_do_not_discount_crops", CrateGameTests::foreignRecipesDoNotDiscountCrops),
            Map.entry("learn_dirt", CrateGameTests::learnDirt),
            Map.entry("removed_crate_rejects_cached_automation_and_emc", CrateGameTests::removedCrateRejectsCachedAutomationAndEmc),
            Map.entry("invalid_saved_crate_cannot_resume_without_a_module", CrateGameTests::invalidSavedCrateCannotResumeWithoutAModule),
            Map.entry("stale_table_output_requires_knowledge_for_both_click_paths", CrateGameTests::staleTableOutputRequiresKnowledgeForBothClickPaths),
            Map.entry("renamed_slabs_keep_native_resale", CrateGameTests::renamedSlabsKeepNativeResale),
            Map.entry("default_device_drops_stack_with_new_devices", EnergyGameTests::defaultDeviceDropsStackWithNewDevices),
            Map.entry("device_drops_retain_only_fluid_and_settings", EnergyGameTests::deviceDropsRetainOnlyFluidAndSettings),
            Map.entry("removed_tank_cannot_supply_a_second_copy", EnergyGameTests::removedTankCannotSupplyASecondCopy),
            Map.entry("tank_rejects_invalid_indices_and_keeps_simulations_pure", EnergyGameTests::tankRejectsInvalidIndicesAndKeepsSimulationsPure),
            Map.entry("owner_and_reach_protect_ghost_target", CrateMenuGameTests::ownerAndReachProtectGhostTarget),
            Map.entry("preview_protocol_keeps_variants_and_ignores_late_replies", CrateMenuGameTests::previewProtocolKeepsVariantsAndIgnoresLateReplies),
            Map.entry("signed_data_slots_reassemble_the_full_balance", CrateMenuGameTests::signedDataSlotsReassembleTheFullBalance),
            Map.entry("every_individual_skill_combination_survives_reload", TechnologyGameTests::everyIndividualSkillCombinationSurvivesReload),
            Map.entry("disabled_processes_are_not_suggested_as_unlocks", TechnologyGameTests::disabledProcessesAreNotSuggestedAsUnlocks),
            Map.entry("disabling_all_book_preserves_only_separately_learned_skills", TechnologyGameTests::disablingAllBookPreservesOnlySeparatelyLearnedSkills),
            Map.entry("marked_output_survives_reload_and_resumes_after_refill", CrateGameTests::markedOutputSurvivesReloadAndResumesAfterRefill),
            Map.entry("technology_only_crate_resale", CrateGameTests::technologyOnlyCrateResale),
            Map.entry("basin_fixed_rates", EnergyGameTests::basinFixedRates),
            Map.entry("full_load_conversion", EnergyGameTests::fullLoadConversion),
            Map.entry("zinc_and_brass_follow_ingot_prices", CrateGameTests::zincAndBrassFollowIngotPrices),
            Map.entry("device_drops", EnergyGameTests::deviceDrops),
            Map.entry("ponder_structures", EnergyGameTests::ponderStructures),
            Map.entry("rotary_devices_only_hide_faces_against_their_back_plate", EnergyGameTests::rotaryDevicesOnlyHideFacesAgainstTheirBackPlate),
            Map.entry("wrench_rotary_devices", EnergyGameTests::wrenchRotaryDevices),
            Map.entry("tank_settlement", EnergyGameTests::tankSettlement),
            Map.entry("flip_live_motor", EnergyGameTests::flipLiveMotor),
            Map.entry("live_motor_and_millstone", EnergyGameTests::liveMotorAndMillstone),
            Map.entry("live_collector", EnergyGameTests::liveCollector),
            Map.entry("star_and_external_power", EnergyGameTests::starAndExternalPower),
            Map.entry("starless_tank", EnergyGameTests::starlessTank),
            Map.entry("motor_speed_controls", EnergyGameTests::motorSpeedControls),
            Map.entry("shared_relay", EnergyGameTests::sharedRelay),
            Map.entry("network_shares_and_overload", EnergyGameTests::networkSharesAndOverload),
            Map.entry("technology_progression", CrateGameTests::technologyProgression),
            Map.entry("assembly_weights_and_books", CrateGameTests::assemblyWeightsAndBooks),
            Map.entry("heated_manufacturing", CrateGameTests::heatedManufacturing),
            Map.entry("transmutation_table_accepts_books", CrateGameTests::transmutationTableAcceptsBooks),
            Map.entry("live_price_refresh", CrateGameTests::livePriceRefresh),
            Map.entry("fluid_and_superheat", CrateGameTests::fluidAndSuperheat),
            Map.entry("drain_keeps_containers", CrateGameTests::drainKeepsContainers),
            Map.entry("expected_assembly_charge", CrateGameTests::expectedAssemblyCharge),
            Map.entry("deployer_tool_wear", CrateGameTests::deployerToolWear),
            Map.entry("cannon_rejects_changed_stock_before_spending_emc", CrateGameTests::cannonRejectsChangedStockBeforeSpendingEmc),
            Map.entry("discounted_exchanges_allow_resale_profit", CrateGameTests::discountedExchangesAllowResaleProfit),
            Map.entry("batch_rounding_only_affects_purchases", CrateGameTests::batchRoundingOnlyAffectsPurchases),
            Map.entry("native_resale_survives_technology_changes", CrateGameTests::nativeResaleSurvivesTechnologyChanges),
            Map.entry("conversion_materials_keep_their_value", CrateGameTests::conversionMaterialsKeepTheirValue),
            Map.entry("automated_sales_use_native_payouts", CrateGameTests::automatedSalesUseNativePayouts),
            Map.entry("heater_permissions_and_boiler", EnergyGameTests::heaterPermissionsAndBoiler),
            Map.entry("heater_basin", EnergyGameTests::heaterBasin),
            Map.entry("heater_press_resumes", EnergyGameTests::heaterPressResumes),
            Map.entry("heater_auto_boiler", EnergyGameTests::heaterAutoBoiler),
            Map.entry("heater_shared_operation", EnergyGameTests::heaterSharedOperation),
            Map.entry("heater_fallback_and_power", EnergyGameTests::heaterFallbackAndPower),
            Map.entry("lava_resale_ignores_bucket_discounts", EnergyGameTests::lavaResaleIgnoresBucketDiscounts),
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
    public static void initializeEmc(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        // Map EMC before any test caches prices. A headless server has no login sync.
        if (Knowledge.value(ItemInfo.fromItem(Items.DIAMOND)) == 0)
            NeoForge.EVENT_BUS.post(new OnDatapackSyncEvent(event.getServer().getPlayerList(), null));
    }

    @SubscribeEvent
    public static void registerFunctions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry ->
                TESTS.forEach((name, function) -> registry.register(id(name), function)));
    }

    @SubscribeEvent
    public static void registerTests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("game_tests"), new TestEnvironmentDefinition.AllOf(List.of()));
        TESTS.keySet().forEach(name -> {
            int timeout = name.equals("pack_controller_line") ? 360 : name.startsWith("cannon_") ? 180 : 100;
            var data = new TestData<>(environment, Level.OVERWORLD, STRUCTURE, timeout, 0, true,
                    Rotation.NONE, false, 1, 1, true, 5);
            var function = ResourceKey.create(Registries.TEST_FUNCTION, id(name));
            event.registerTest(id(name), new FunctionGameTestInstance(function, data));
        });
    }

    private static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(CreateEmc.ID, name);
    }

    public static void invalidAutomationRequestsLeaveStockIntact(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var handler = crate.automation(Direction.DOWN);
        var stone = new ItemStack(Items.STONE, 12);
        setSlot(crate, 0, stone.copy());
        Knowledge.learn(test.getLevel(), f.owner, Set.of(ItemInfo.fromItem(Items.DIAMOND)));
        crate.insertEmc(8192, EmcAction.EXECUTE);
        var rock = ItemResource.of(stone);
        var diamond = ItemResource.of(Items.DIAMOND);
        for (boolean commit : new boolean[]{false, true}) {
            try (var tx = Transaction.openRoot()) {
                for (int count : new int[]{0, -1, Integer.MIN_VALUE}) {
                    test.assertValueEqual(handler.extract(0, rock, count, tx), 0, "Reject non-positive physical extraction");
                    test.assertValueEqual(handler.insert(0, rock, count, tx), 0, "Reject non-positive insertion");
                    test.assertValueEqual(handler.extract(CrateEntity.STORAGE, diamond, count, tx), 0, "Reject non-positive exchange");
                }
                for (int slot : new int[]{-1, handler.size()}) {
                    test.assertFalse(handler.isValid(slot, rock), "Reject invalid slot");
                    test.assertTrue(handler.getResource(slot).isEmpty() && handler.getAmountAsLong(slot) == 0
                            && handler.getCapacityAsLong(slot, rock) == 0, "No virtual output at invalid slots");
                    test.assertTrue(handler.insert(slot, rock, 1, tx) == 0 && handler.extract(slot, diamond, 1, tx) == 0,
                            "Reject stale slot indices without throwing");
                }
                if (commit) tx.commit();
            }
            test.assertTrue(ItemStack.matches(ItemUtil.getStack(handler, 0), stone), "Unchanged stock");
            test.assertValueEqual(crate.getStoredEmc(), 8192L, "No charge for rejected requests");
        }
        test.succeed();
    }

    public static void invalidPlanningAmountsCannotCreateStock(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        var input = crate.snapshot();
        var planner = crate.planner();
        for (long count : new long[]{-1, Long.MIN_VALUE}) {
            test.assertTrue(planner.acquire(input, crate.stockTarget(), count, false) == null, "Reject negative demand");
            test.assertTrue(planner.acquire(input, crate.stockTarget(), count, true) == null, "Reject negative forecast");
        }
        test.assertTrue(planner.acquire(input, crate.stockTarget(), 0, false).stock().isEmpty(), "Zero is a no-op");
        test.assertTrue(input.stock().isEmpty(), "Planning preserves the original snapshot");
        test.succeed();
    }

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

    public static void cannonIgnoresNonPositiveDemands(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        SchematicannonBlockEntity cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        net.minecraft.world.level.block.entity.BarrelBlockEntity barrel = test.getBlockEntity(CRATE.east(2), net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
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

    public static void crateMenuPredictsSpecialSlotsLikeTheServer(GameTestHelper test) {
        var crate = crate(test, Items.DIAMOND).crate;
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var server = new CrateMenu(1, player.getInventory(), crate);
        var client = new CrateMenu(1, player.getInventory());
        for (int slot : new int[]{0, CrateEntity.STAR, CrateEntity.MODULE, CrateEntity.STOCK, CrateEntity.SUPPLY}) {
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

    public static void fullCrateChargesForRemainingSpaceOnly(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var diamond = ItemInfo.fromItem(Items.DIAMOND);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        long unit = crate.prices().exchange(diamond);
        for (int i = 0; i < CrateEntity.STORAGE; i++) setSlot(crate, i, new ItemStack(Items.STONE, 64));
        setSlot(crate, 0, new ItemStack(Items.DIAMOND, 62));
        crate.insertEmc(Long.MAX_VALUE, EmcAction.EXECUTE);
        test.assertValueEqual(crate.insertEmc(1, EmcAction.EXECUTE), 0L, "Full EMC buffer cannot overflow");
        crate.startOrder(0, 64);
        stockTick(crate);
        stockTick(crate);
        test.assertTrue(crate.order().status() == Status.FULL && crate.order().delivered() == 2, "Pause with 62 outstanding");
        test.assertValueEqual(total(crate, Items.DIAMOND), 64L, "Stack remains within its limit");
        test.assertValueEqual(crate.availableEmc(), Long.MAX_VALUE - 2 * unit, "Charge exactly twice");
        var menu = new CrateMenu(1, test.makeMockPlayer(GameType.SURVIVAL).getInventory(), crate);
        menu.broadcastChanges();
        test.assertValueEqual(menu.availableEmc(), crate.availableEmc(), "Expose full 64-bit balance");
        test.succeed();
    }

    public static void ruleSync(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var saved = Prices.client;
        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), level.registryAccess());
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        var paper = new ItemStack(Items.PAPER);
        paper.set(DataComponents.CUSTOM_NAME, Component.literal("Control A"));
        var variant = ItemInfo.fromStack(paper);
        try {
            try (var ignored = new SourceFixture("minecraft:paper,minecraft:oak_planks", "minecraft:paper")) {
                var prices = Prices.get(level, player.getUUID());
                Prices.Sync.CODEC.encode(buf, prices.snapshot());
                Prices.Sync.CODEC.decode(buf).apply(player);
                test.assertTrue(Prices.client.value(plank) == 0 && !Prices.client.craftingBlocked(plank)
                        && Prices.client.exchangeBlocked(variant) && Prices.client.craftingBlocked(variant)
                        && Prices.client.stack(paper) == 0, "Sync both rules including data variants");
            }
            Prices.Sync.CODEC.encode(buf, Prices.get(level, player.getUUID()).snapshot());
            Prices.Sync.CODEC.decode(buf).apply(player);
            test.assertTrue(Prices.client.value(plank) > 0 && !Prices.client.craftingBlocked(variant)
                    && !Prices.client.exchangeBlocked(variant), "Empty lists clear the client restrictions");
        } finally {
            buf.release();
            Prices.client = saved;
        }
        test.succeed();
    }

    public static void restrictedHeat(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_INGOT.get());
        var box = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.MIX);
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, AllItems.ZINC_INGOT.asStack());
        setSlot(box, 1, new ItemStack(Items.COPPER_INGOT));
        box.insertEmc(1000, EmcAction.EXECUTE);
        try (var ignored = new SourceFixture("minecraft:charcoal", "minecraft:charcoal")) {
            var target = ItemInfo.fromStack(box.stockTarget());
            var preview = box.planner().supply(box.snapshot(), target, 2, true);
            test.assertTrue(preview.missing().equals(Map.of(ItemInfo.fromItem(Items.CHARCOAL), 1L))
                    && preview.cost().signum() == 0, "Report one real fuel item, no hidden fee");
            test.assertTrue(box.planner().supply(box.snapshot(), target, 2, false) == null, "Cannot pay for restricted fuel");
            setSlot(box, 2, new ItemStack(Items.CHARCOAL));
            box.startOrder(0, 2);
            stockTick(box);
            test.assertTrue(box.stockCount() == 2 && box.availableEmc() == 1000 && !box.snapshot().balances().isEmpty(),
                    "Spend actual fuel and keep unused heat");
        }
        test.succeed();
    }

    public static void independentSources(GameTestHelper test) {
        var f = crate(test, Items.OAK_PLANKS);
        var box = f.crate;
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        var log = ItemInfo.fromItem(Items.OAK_LOG);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(plank));
        long unit = box.prices().exchange(plank);
        long sale = box.prices().sell(plank.createStack());
        test.assertTrue(unit > 0 && sale > 0, "Priced and learned fixture");
        box.insertEmc(100, EmcAction.EXECUTE);
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, log.createStack());
        try (var ignored = new SourceFixture(" minecraft:oak_planks , minecraft:gunpowder ", "")) {
            var prices = box.prices();
            test.assertTrue(prices.exchange(plank) == 0 && prices.sell(plank.createStack()) == sale,
                    "Preserve resale separately from purchases");
            test.assertTrue(prices.craftable(Set.of(log)).contains(plank), "Still in module catalog");
            test.assertFalse(box.setSupplyTarget(plank.createStack()), "Reject restricted on-demand target");
            try (var tx = Transaction.openRoot()) {
                test.assertValueEqual(box.automation(null).extract(CrateEntity.STORAGE, ItemResource.of(Items.OAK_PLANKS), 1, tx),
                        0, "Existing target must stop supplying");
                tx.commit();
            }
            Knowledge.learn(test.getLevel(), f.owner, Set.of(ItemInfo.fromItem(Items.GUNPOWDER)));
            test.assertFalse(box.exchangeGunpowder(), "Cannon fuel observes exchange rules");
            box.startOrder(0, 1);
            stockTick(box);
            test.assertTrue(box.stockCount() == 4 && total(box, Items.OAK_LOG) == 0 && box.availableEmc() == 100,
                    "Manufacture a whole batch without paying");
        }
        setSlot(box, 0, log.createStack());
        int before = box.stockCount();
        try (var ignored = new SourceFixture("", "minecraft:oak_planks")) {
            var prices = box.prices();
            test.assertTrue(prices.routes(plank).isEmpty() && !prices.craftable(Set.of(log)).contains(plank)
                    && !prices.recipeOutputs().contains(plank) && prices.exchange(plank) == unit, "Only purchase allowed");
            box.startOrder(0, 1);
            stockTick(box);
            test.assertTrue(box.stockCount() == before + 1 && total(box, Items.OAK_LOG) == 1 && box.availableEmc() == 100 - unit,
                    "No crafting even with a log and module");
        }
        test.assertTrue(!box.prices().routes(plank).isEmpty() && box.prices().exchange(plank) == unit, "Restore defaults");
        test.succeed();
    }

    public static void restrictedIntermediate(GameTestHelper test) {
        var f = crate(test, Items.OAK_BUTTON);
        var box = f.crate;
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        var button = ItemInfo.fromItem(Items.OAK_BUTTON);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(plank, button));
        box.insertEmc(1000, EmcAction.EXECUTE);
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, new ItemStack(Items.OAK_LOG));
        var old = box.planner().stock(box.snapshot(), button, 1, false, box::canFit);
        test.assertTrue(old != null, "Unrestricted baseline");
        try (var ignored = new SourceFixture("minecraft:oak_button,minecraft:oak_planks", "minecraft:oak_planks")) {
            test.assertFalse(box.commit(old), "Invalidate pre-reload plan");
            box.startOrder(0, 1);
            stockTick(box);
            test.assertTrue(box.order().status() == Status.PHYSICAL_ONLY && box.stockCount() == 0
                    && total(box, Items.OAK_LOG) == 1 && box.availableEmc() == 1000, "Nested purchase and crafting blocked");
            setSlot(box, 1, plank.createStack());
            stockTick(box);
            test.assertTrue(box.order().status() == Status.DONE && box.stockCount() == 1 && total(box, Items.OAK_PLANKS) == 0
                    && total(box, Items.OAK_LOG) == 1 && box.availableEmc() == 1000, "Real intermediate resumes order");
        }
        test.succeed();
    }

    public static void restrictedShot(GameTestHelper test) {
        var f = crate(test, Items.OAK_BUTTON);
        var box = f.crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var barrel = test.getBlockEntity(CRATE.east(2), net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        barrel.setItem(0, new ItemStack(Items.STONE));
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, new ItemStack(Items.OAK_LOG));
        var plank = ItemInfo.fromItem(Items.OAK_PLANKS);
        var button = ItemInfo.fromItem(Items.OAK_BUTTON);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(plank, button));
        box.insertEmc(1000, EmcAction.EXECUTE);
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME),
                new StackRequirement(button.createStack(), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(box), demands);
        test.assertTrue(shot.permits(demands.getLast()), "Pre-reload shot");
        try (var ignored = new SourceFixture("minecraft:oak_button,minecraft:oak_planks", "minecraft:oak_planks")) {
            test.assertFalse(shot.commit(), "Rollback shot after rules change");
            var estimate = CannonSupply.estimate(cannon, List.of(box), List.of(new CannonSupply.Demand(demands.getLast(), 1)));
            test.assertValueEqual(estimate.missing(), Map.of(plank, 1L), "Show physical dependency");
            var sheet = new EmcChecklist(cannon);
            sheet.require(new ItemRequirement(ItemUseType.CONSUME, List.of(button.createStack())));
            test.assertTrue(sheet.createWrittenClipboard().get(AllDataComponents.CLIPBOARD_CONTENT).pages().stream()
                    .flatMap(List::stream).anyMatch(line -> line.text.getContents() instanceof TranslatableContents tr
                            && tr.getKey().equals("create_emc.planner.physical_only")), "Identify external input");
            test.assertFalse(CannonSupply.planShot(cannon, List.of(box), demands).commit(), "No bypass on retry");
            test.assertTrue(barrel.getItem(0).is(Items.STONE) && box.availableEmc() == 1000, "Refund stock and preserve EMC");
            setSlot(box, 1, plank.createStack());
            test.assertTrue(CannonSupply.planShot(cannon, List.of(box), demands).commit() && barrel.getItem(0).isEmpty()
                    && total(box, Items.OAK_PLANKS) == 0 && total(box, Items.OAK_LOG) == 1 && box.availableEmc() == 1000,
                    "Physical input supplies a legal downstream recipe");
        }
        test.succeed();
    }

    public static void exactShot(GameTestHelper test) {
        var box = crate(test, Items.PAPER).crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var barrel = test.getBlockEntity(CRATE.east(2), net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        var sample = new ItemStack(Items.PAPER);
        sample.set(DataComponents.CUSTOM_NAME, Component.literal("Control A"));
        var other = new ItemStack(Items.PAPER);
        other.set(DataComponents.CUSTOM_NAME, Component.literal("Control B"));
        barrel.setItem(0, other.copy());
        setSlot(box, 0, new ItemStack(Items.PAPER));
        var demand = new StackRequirement(sample, ItemUseType.CONSUME);
        var estimate = CannonSupply.estimate(cannon, List.of(box), List.of(new CannonSupply.Demand(demand, 1)));
        test.assertValueEqual(estimate.missing(), Map.of(ItemInfo.fromStack(sample), 1L), "Keep variant identity");
        test.assertFalse(CannonSupply.planShot(cannon, List.of(box), List.of(demand)).commit(), "Reject both substitutes");
        barrel.setItem(1, sample.copy());
        test.assertTrue(CannonSupply.planShot(cannon, List.of(box), List.of(demand)).commit()
                && ItemStack.matches(other, barrel.getItem(0)) && barrel.getItem(1).isEmpty() && total(box, Items.PAPER) == 1,
                "Only matching external variant consumed");
        test.succeed();
    }

    public static void externalProcess(GameTestHelper test) {
        var box = crate(test, Items.TRIAL_SPAWNER).crate;
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, new ItemStack(Items.BARRIER));
        box.startOrder(0, 3);
        stockTick(box);
        test.assertTrue(box.order().status() == Status.UNSUPPORTED && box.stockCount() == 0
                && total(box, Items.BARRIER) == 1, "A stonecutter display does not authorize manufacturing");
        var sample = new ItemStack(Items.TRIAL_SPAWNER, 3);
        setSlot(box, 1, sample);
        var plan = box.planner().acquire(box.snapshot(), sample, 3, false);
        test.assertTrue(plan != null && plan.cost().signum() == 0 && box.commit(plan) && box.stockCount() == 0,
                "Use actual externally produced stock");
        test.succeed();
    }

    public static void checklistSources(GameTestHelper test) {
        var box = crate(test, Items.DIRT).crate;
        setSlot(box, 0, new ItemStack(Items.STONE, 2));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        var barrel = test.getBlockEntity(CRATE.east(2), net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        barrel.setItem(0, new ItemStack(Items.STONE, 3));
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var stone = ItemInfo.fromItem(Items.STONE);
        var estimate = CannonSupply.estimate(cannon, List.of(box), List.of(new CannonSupply.Demand(
                new StackRequirement(stone.createStack(), ItemUseType.CONSUME), 5)));
        test.assertValueEqual(estimate.physical().external(), Map.of(stone, 3L), "Three from barrel");
        test.assertValueEqual(estimate.physical().stored(), Map.of(stone, 2L), "Two from box");
        var sheet = new EmcChecklist(cannon);
        sheet.require(new ItemRequirement(ItemUseType.CONSUME, List.of(new ItemStack(Items.STONE, 5), new ItemStack(Items.BARRIER))));
        var pages = sheet.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT).pages();
        var clipboard = sheet.createWrittenClipboard().get(AllDataComponents.CLIPBOARD_CONTENT);
        for (var key : List.of("checklist.external", "checklist.crate_stock", "planner.external", "checklist.shots", "checklist.powder")) {
            test.assertTrue(pages.stream().flatMap(page -> page.raw().getSiblings().stream()).anyMatch(line ->
                    line.getContents() instanceof TranslatableContents tr && tr.getKey().equals("create_emc." + key)), "Book " + key);
            test.assertTrue(clipboard.pages().stream().flatMap(List::stream).anyMatch(line ->
                    line.text.getContents() instanceof TranslatableContents tr && tr.getKey().equals("create_emc." + key)), "Clipboard " + key);
        }
        test.assertTrue(barrel.getItem(0).getCount() == 3 && total(box, Items.STONE) == 2 && estimate.emc().signum() == 0,
                "Printing does not extract or reserve stock");
        test.succeed();
    }

    public static void cannonRechecksModuleAndReturnsExternalItems(GameTestHelper test) {
        var f = crate(test, Items.STICK);
        var crate = f.crate;
        var module = CreateEmc.MODULE.get().getDefaultInstance();
        setSlot(crate, CrateEntity.MODULE, module);
        setSlot(crate, 0, new ItemStack(Items.OAK_PLANKS, 2));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(CRATE.east(2), Blocks.BARREL);
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var barrel = test.getBlockEntity(CRATE.east(2), net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        barrel.setItem(0, new ItemStack(Items.STONE, 3));
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE, 2), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.STICK), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(crate), demands);
        test.assertTrue(shot.permits(demands.getLast()), "A module can supply sticks from planks");
        setSlot(crate, CrateEntity.MODULE, ItemStack.EMPTY);
        test.assertFalse(shot.commit(), "Cannot manufacture after the module is removed");
        test.assertValueEqual(barrel.getItem(0).getCount(), 3, "Roll back external extraction");
        test.assertValueEqual(total(crate, Items.OAK_PLANKS), 2L, "Keep physical ingredients");
        test.assertFalse(crate.learning().test(ItemInfo.fromItem(Items.STICK)), "Do not learn from failed shot");
        setSlot(crate, CrateEntity.MODULE, module);
        test.assertTrue(CannonSupply.planShot(cannon, List.of(crate), demands).commit(), "Supply after reinstall");
        test.assertValueEqual(barrel.getItem(0).getCount(), 1, "Consume exactly two stones");
        test.assertValueEqual(total(crate, Items.STICK), 3L, "Retain spare sticks");
        test.succeed();
    }

    public static void allSurvivalItemsHaveWorkingRecipes(GameTestHelper test) {
        var level = test.getLevel();
        var recipes = level.getServer().getRecipeManager();
        int checked = 0;
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals(CreateEmc.ID)) continue;
            var item = BuiltInRegistries.ITEM.getValue(id);
            var holder = recipes.byKey(ResourceKey.create(Registries.RECIPE, id));
            if (item == Tech.ALL.book.get()) {
                test.assertTrue(holder.isEmpty(), "All-technologies book is creative only");
                continue;
            }
            test.assertTrue(holder.isPresent() && holder.get().value() instanceof CraftingRecipe, "Crafting recipe for " + id);
            var recipe = (CraftingRecipe) holder.get().value();
            var input = RecipeTestInputs.grid(recipe, RecipeTestInputs.samples(recipe, level));
            test.assertTrue(recipe.matches(input, level), "Working layout for " + id);
            test.assertTrue(ItemStack.matches(recipe.assemble(input), item.getDefaultInstance()),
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

    public static void crateDropsRetainUnusedFuelEvenWithoutEmc(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_INGOT.get());
        var c = f.crate;
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.MIX);
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(c, 0, AllItems.ZINC_INGOT.asStack());
        setSlot(c, 1, new ItemStack(Items.COPPER_INGOT));
        setSlot(c, 2, new ItemStack(Items.CHARCOAL));
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan) && !c.snapshot().balances().isEmpty(), "Partially used charcoal");
        for (long balance : new long[]{0, 37}) {
            c.insertEmc(balance, EmcAction.EXECUTE);
            var drop = Block.getDrops(c.getBlockState(), level, c.getBlockPos(), c).getFirst();
            var data = drop.get(DataComponents.BLOCK_ENTITY_DATA);
            test.assertTrue(data != null, "Process credits must survive even with an empty EMC buffer");
            var tag = data.copyTagWithoutId();
            test.assertFalse(tag.contains("Items") || tag.contains("Owner"), "No inventory duplication or owner transfer");
            var restored = new CrateEntity(c.getBlockPos(), c.getBlockState());
            restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
            test.assertValueEqual(restored.getStoredEmc(), balance, "Restore exact EMC");
            test.assertValueEqual(restored.snapshot().balances(), c.snapshot().balances(), "Restore the exact fuel fraction");
        }
        test.succeed();
    }

    public static void foreignRecipesDoNotDiscountCrops(GameTestHelper test) {
        var level = test.getLevel();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "CropTest"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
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

    public static void learnDirt(GameTestHelper test) {
        for (boolean shift : new boolean[]{false, true}) {
            var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                    new com.mojang.authlib.GameProfile(UUID.randomUUID(), "DirtTest"));
            var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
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

    public static void removedCrateRejectsCachedAutomationAndEmc(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var crate = f.crate;
        var handler = crate.automation(Direction.NORTH);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(ItemInfo.fromItem(Items.DIAMOND)));
        crate.insertEmc(8192, EmcAction.EXECUTE);
        test.assertTrue(ItemUtil.getStack(handler, CrateEntity.STORAGE).is(Items.DIAMOND), "Output before removal");
        test.setBlock(CRATE, Blocks.AIR);
        try (var tx = Transaction.openRoot()) {
            test.assertTrue(handler.extract(CrateEntity.STORAGE, ItemResource.of(Items.DIAMOND), 1, tx) == 0
                    && handler.insert(0, ItemResource.of(Items.STONE), 1, tx) == 0, "Old capability cannot transfer items");
            tx.commit();
        }
        test.assertValueEqual(crate.insertEmc(20, EmcAction.SIMULATE), 0L, "Do not advertise removed receiver");
        test.assertValueEqual(crate.insertEmc(20, EmcAction.EXECUTE), 0L, "Never transfer into removed crate");
        test.succeed();
    }

    public static void invalidSavedCrateCannotResumeWithoutAModule(GameTestHelper test) {
        var crate = crate(test, Items.STICK).crate;
        var registry = test.getLevel().registryAccess();
        var saved = crate.saveWithoutMetadata(registry);
        saved.putBoolean("Running", true);
        saved.putLong("Buffer", Long.MIN_VALUE);
        crate.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
        test.assertFalse(crate.running(), "Stale running flag without module");
        test.assertValueEqual(crate.availableEmc(), 0L, "Negative saved buffer");
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        test.assertFalse(crate.running(), "Installing the module cannot silently start a job");
        crate.startOrder(0, 1);
        crate.setStockTarget(ItemStack.EMPTY);
        test.assertFalse(crate.running(), "Clearing the target stops a job");
        test.succeed();
    }

    public static void staleTableOutputRequiresKnowledgeForBothClickPaths(GameTestHelper test) {
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "StaleOutput"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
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

    public static void renamedSlabsKeepNativeResale(GameTestHelper test) {
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "NamedSlab"));
        TechnologyData.get(test.getLevel()).unlock(player.getUUID(), Tech.ALL);
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var slab = new ItemStack(Items.BLACKSTONE_SLAB, 4);
        slab.set(DataComponents.CUSTOM_NAME, Component.literal("Keep me"));
        long unit = IEMCProxy.INSTANCE.getSellValue(slab);
        test.assertTrue(unit > 0 && Prices.of(player).sell(slab) == unit, "Keep Equivox value on renamed slabs");
        test.assertTrue(table.getSlot(9).mayPlace(slab), "Sub-unit purchase price cannot block resale");
        table.getSlot(27).set(slab.copy());
        table.quickMoveStack(player, 27);
        test.assertFalse(table.getSlot(27).hasItem(), "Shift-click sells all slabs");
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), 4L * unit, "Native slab payout");
        test.succeed();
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
        test.assertTrue(ItemStack.matches(crate.stockTarget(), target) && ItemStack.matches(crate.supplyTarget(), target) && crate.running(), "Legacy target and running state");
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
        test.assertTrue(crate.hasModule() && ItemStack.matches(crate.stockTarget(), target), "Current slots survive a save and reload");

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
        for (var tech : Tech.values()) {
            if (tech == Tech.ALL) continue;
            test.assertTrue(recipes.byKey(ResourceKey.create(Registries.RECIPE, tech.book.getId())).isPresent(),
                    "Missing book recipe for " + tech);
        }
        for (var device : List.of(CreateEmc.TANK, CreateEmc.MOTOR, CreateEmc.COLLECTOR, CreateEmc.HEATER))
            test.assertTrue(recipes.byKey(ResourceKey.create(Registries.RECIPE, device.getId())).isPresent(),
                    "Missing device recipe for " + device.getId());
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
        test.assertValueEqual(tab.getDisplayItems().size(), 20, "Complete creative inventory");
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals(CreateEmc.ID)) continue;
            var stack = BuiltInRegistries.ITEM.getValue(id).getDefaultInstance();
            test.assertTrue(tab.contains(stack), "Missing from the EMC tab " + id);
            test.assertFalse(redstone.contains(stack), "Unexpected redstone tab entry " + id);
        }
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

    public static void cannonResumesAfterIngredientRefill(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var c = f.crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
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
            setSlot(c, 0, new ItemStack(Items.OAK_LOG));
        });
        test.succeedWhen(() -> {
            test.assertBlockPresent(Blocks.CRAFTING_TABLE, destination);
            test.assertTrue(c.snapshot().stock().isEmpty() && c.stockTarget().is(Items.DIAMOND), "One log, no change to standalone target");
            test.assertTrue(c.learning().test(ItemInfo.fromItem(Items.OAK_PLANKS))
                    && c.learning().test(ItemInfo.fromItem(Items.CRAFTING_TABLE)), "Learn the committed chain");
        });
    }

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

    public static void cannonRejectsReplacedExternalSource(GameTestHelper test) {
        var c = crate(test, Items.STICK).crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(c, 0, new ItemStack(Items.OAK_PLANKS, 2));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var pos = CRATE.east(2);
        test.setBlock(pos, Blocks.BARREL);
        var barrel = test.getBlockEntity(pos, net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        barrel.setItem(0, new ItemStack(Items.STONE));
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.STICK), ItemUseType.CONSUME));
        var stale = CannonSupply.planShot(cannon, List.of(c), demands);
        test.setBlock(pos, Blocks.AIR);
        test.setBlock(pos, Blocks.BARREL);
        var replacement = test.getBlockEntity(pos, net.minecraft.world.level.block.entity.BarrelBlockEntity.class);
        replacement.setItem(0, new ItemStack(Items.STONE));
        test.assertFalse(stale.commit(), "A replacement with identical contents needs a fresh plan");
        test.assertTrue(total(c, Items.OAK_PLANKS) == 2 && replacement.getItem(0).getCount() == 1, "No partial extraction");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(c), demands).commit()
                && replacement.getItem(0).isEmpty() && total(c, Items.STICK) == 3, "Retry against the new source");
        test.succeed();
    }

    public static void cannonKeepsOneManufacturingSupplier(GameTestHelper test) {
        var c = crate(test, Items.CHAIN_COMMAND_BLOCK).crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        test.setBlock(CRATE.east(2), CreateEmc.CRATE.get());
        var other = test.getBlockEntity(CRATE.east(2), CrateEntity.class);
        var crates = List.of(c, other);
        for (var crate : crates) setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(c, 0, new ItemStack(Items.REDSTONE));
        setSlot(other, 0, new ItemStack(Items.GOLD_INGOT));
        var a = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var b = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        test.assertFalse(CannonSupply.planShot(cannon, crates, List.of(a, b)).commit(), "Cannot pool manufacturing suppliers");
        test.assertTrue(total(c, Items.REDSTONE) == 1 && total(other, Items.GOLD_INGOT) == 1, "Neither crate paid");
        setSlot(c, 1, new ItemStack(Items.GOLD_INGOT));
        var estimate = CannonSupply.estimate(cannon, crates, List.of(new CannonSupply.Demand(a, 1), new CannonSupply.Demand(b, 1)));
        test.assertTrue(estimate.missing().isEmpty() && !c.commit(estimate.plan()), "Forecast cannot authorize a payment");
        test.assertTrue(CannonSupply.planShot(cannon, crates, List.of(a, b)).commit(), "Refill and replan");
        test.assertTrue(c.snapshot().stock().isEmpty() && total(other, Items.GOLD_INGOT) == 1, "Only the complete supplier pays");
        test.succeed();
    }

    public static void cannonCombinesToolUses(GameTestHelper test) {
        var f = crate(test, Items.SHEARS);
        var c = f.crate;
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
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

    public static void cannonBacktracksAcrossTargets(GameTestHelper test) {
        var c = crate(test, Items.CHAIN_COMMAND_BLOCK).crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var flexible = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var fixed = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        for (var order : List.of(List.of(flexible, fixed), List.of(fixed, flexible))) {
            setSlot(c, 0, new ItemStack(Items.GOLD_INGOT));
            test.assertFalse(CannonSupply.planShot(cannon, List.of(c), order).commit(), "No double allocation");
            test.assertValueEqual(total(c, Items.GOLD_INGOT), 1L, "Failed shot leaves the gold");
            setSlot(c, 1, new ItemStack(Items.REDSTONE));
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

    public static void cheapestCompleteShot(GameTestHelper test) {
        var f = crate(test, Items.CHAIN_COMMAND_BLOCK);
        var c = f.crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        var redstone = ItemInfo.fromItem(Items.REDSTONE);
        var gold = ItemInfo.fromItem(Items.GOLD_INGOT);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(redstone, gold));
        long high = c.prices().exchange(gold), low = c.prices().exchange(redstone);
        test.assertTrue(high > low && low > 0, "Different prices");
        c.insertEmc(high, EmcAction.EXECUTE);
        setSlot(c, 0, new ItemStack(Items.GOLD_INGOT));
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var a = new StackRequirement(new ItemStack(Items.COMMAND_BLOCK_MINECART), ItemUseType.CONSUME);
        var b = new StackRequirement(new ItemStack(Items.CHAIN_COMMAND_BLOCK), ItemUseType.CONSUME);
        var preview = CannonSupply.estimate(cannon, List.of(c), List.of(new CannonSupply.Demand(a, 1), new CannonSupply.Demand(b, 1)));
        test.assertValueEqual(preview.plan().bought(), Map.of(redstone, 1L), "Buy redstone even though gold is initially free");
        test.assertValueEqual(preview.emc(), BigInteger.valueOf(low), "Compare complete costs");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(c), List.of(a, b)).commit(), "Single settlement");
        test.assertValueEqual(c.getStoredEmc(), high - low, "Forecast matches bill");
        test.succeed();
    }

    public static void unevenPlankStocksFillLargeGrids(GameTestHelper test) {
        var c = crate(test, Items.CRAFTING_TABLE).crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        for (int i = 0; i < 16; i++) setSlot(c, i, new ItemStack(i < 8 ? Items.OAK_PLANKS : Items.BIRCH_PLANKS, i == 15 ? 63 : 64));
        setSlot(c, 16, new ItemStack(Items.OAK_PLANKS));
        var target = ItemInfo.fromItem(Items.CRAFTING_TABLE);
        var plan = c.planner().supply(c.snapshot(), target, 256, false);
        test.assertTrue(plan != null && plan.stock().isEmpty() && plan.cost().signum() == 0, "513 oak plus 511 birch");
        test.assertValueEqual(plan.made(), Map.of(target, 256L), "No conversion or surplus");
        test.assertValueEqual(plan.materials(), c.snapshot().stock(), "Actual grid input counts");
        test.succeed();
    }

    public static void overlappingTagsAndLargeBatches(GameTestHelper test) {
        var c = crate(test, Items.LIGHT).crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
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

    public static void cyclesAndLimitsAreNotLeaves(GameTestHelper test) {
        var c = crate(test, Items.STRUCTURE_BLOCK).crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(c, 0, c.stockTarget().copy());
        var p = c.planner();
        var target = ItemInfo.fromItem(Items.STRUCTURE_BLOCK);
        var stock = c.snapshot();
        test.assertTrue(p.acquire(stock, c.stockTarget(), 1, false).stock().isEmpty(), "An existing unit can be delivered");
        test.assertTrue(p.supply(stock, target, 1, false) == null && p.craftOnce(stock, c.stockTarget()) == null,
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
        setSlot(c, 1, new ItemStack(Items.SPAWNER));
        var retry = p.craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(retry != null && c.commit(retry) && total(c, Items.STRUCTURE_BLOCK) == 2, "A new input breaks the loop");
        test.succeed();
    }

    public static void crateTriesAnotherRecipeWhenFull(GameTestHelper test) {
        var f = crate(test, Items.COMMAND_BLOCK);
        var c = f.crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        for (int i = 2; i < CrateEntity.STORAGE; i++) setSlot(c, i, new ItemStack(Items.BEDROCK, 64));
        setSlot(c, 0, new ItemStack(Items.HONEY_BOTTLE, 2));
        setSlot(c, 1, new ItemStack(Items.DEBUG_STICK));
        var preview = c.planner().craftOnce(c.snapshot(), c.stockTarget(), true, c::canFit);
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget(), false, c::canFit);
        test.assertTrue(plan != null && preview.stock().equals(plan.stock()) && !plan.stock().containsKey(ItemInfo.fromItem(Items.GLASS_BOTTLE)),
                "Choose a recipe whose returns fit");
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.PRESS);
        test.assertFalse(c.commit(plan), "Reject a plan after the personal recipe index changes");
        test.assertTrue(c.commit(c.planner().craftOnce(c.snapshot(), c.stockTarget(), false, c::canFit)), "Replan on current permissions");
        test.assertTrue(total(c, Items.HONEY_BOTTLE) == 2 && total(c, Items.COMMAND_BLOCK) == 1, "Only use the second recipe");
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

    // A structure captured from 1.1.8 before changing the save format. Rows are
    // empty / menu only / lid only, then different / equal / stopped targets.
    public static void crateUpgrade118(GameTestHelper test) {
        var registry = test.getLevel().registryAccess();
        // Place during the assertion tick. A running order can otherwise execute
        // during GameTest setup when the old owner's knowledge is already loaded.
        var level = test.getLevel();
        var origin = test.absolutePos(CRATE);
        var sample = level.getServer().getStructureTemplateManager().get(id("crate_118")).orElseThrow();
        test.assertTrue(sample.placeInWorld(level, origin, origin,
                new StructurePlaceSettings(), net.minecraft.util.RandomSource.create(42L), 2),
                "Load 1.1.8 crate sample");
        var owner = UUID.fromString("e273b1c2-e3d4-42e5-8d4c-ab7ba3279b30");
        for (int i = 0; i < 6; i++) {
            var box = test.getBlockEntity(CRATE.offset(i % 3, 0, i / 3), CrateEntity.class);
            var output = i == 0 ? Items.AIR : i == 1 || i == 4 ? Items.STONE : Items.DIAMOND;
            var order = i == 0 || i == 2 ? Items.AIR : Items.STONE;
            var saved = box.saveWithoutMetadata(registry);
            // 1.1.9 had the two samples and Running, but no order configuration.
            if (i == 3) {
                var previous = saved.copy();
                for (String key : List.of("StockMode", "StockSource", "StockPause", "StockMinimum", "StockGoal",
                        "StockDelivered", "StockFilling", "StockModule")) previous.remove(key);
                box.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, previous));
                test.assertValueEqual(box.saveWithoutMetadata(registry), saved, "1.1.9 and 1.1.8 migrate to the same continuous order");
            }
            for (int pass = 0; pass < 2; pass++) {
                box.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, saved));
                var next = box.saveWithoutMetadata(registry);
                test.assertValueEqual(next, saved, "Idempotent migration " + i);
                test.assertValueEqual(next.read("Owner", net.minecraft.core.UUIDUtil.CODEC).orElseThrow(), owner, "Original owner");
                test.assertTrue(box.supplyTarget().getItem() == output && box.stockTarget().getItem() == order, "Targets " + i);
                test.assertTrue(box.running() == (i == 3 || i == 4) && box.hasModule() == (i >= 3), "Continuous order " + i);
                test.assertValueEqual(box.getStoredEmc(), i == 0 ? 0L : 20000L, "No migration charge");
                if (i >= 3) {
                    test.assertTrue(ItemStack.matches(ItemUtil.getStack(box.slots(), 53), new ItemStack(Items.IRON_INGOT, 17)),
                            "Keep last slot");
                    test.assertValueEqual(box.availableEmc(), 20900L, "Keep charged star");
                    test.assertValueEqual(box.snapshot().balances().get(ItemInfo.fromItem(Items.COAL)),
                            new com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction(3, 7), "Keep credits");
                }
                saved = next;
            }
            if (i == 5) test.assertValueEqual(box.automation(Direction.SOUTH).size(), 54, "Cannon sees physical stock only");
            if (i == 3) {
                Knowledge.learn(test.getLevel(), owner, Set.of(ItemInfo.fromItem(Items.DIAMOND), ItemInfo.fromItem(Items.STONE)));
                test.assertTrue(box.automation(null).getResource(54).is(Items.DIAMOND), "Original external output");
                box.setSupplyTarget(ItemStack.EMPTY);
                box.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, box.saveWithoutMetadata(registry)));
                test.assertTrue(box.running() && box.stockTarget().is(Items.STONE) && box.automation(null).getResource(54).isEmpty(),
                        "Clearing supply cannot revive an old target or stop the order");
            }
        }
        var cleared = test.getBlockEntity(CRATE.offset(0, 0, 1), CrateEntity.class);
        var same = test.getBlockEntity(CRATE.offset(1, 0, 1), CrateEntity.class);
        var stopped = test.getBlockEntity(CRATE.offset(2, 0, 1), CrateEntity.class);
        test.runAfterDelay(20, () -> {
            long cost = same.prices().exchange(ItemInfo.fromItem(Items.STONE));
            for (var box : List.of(cleared, same)) {
                test.assertValueEqual(total(box, Items.STONE), 2L, "One batch per ten ticks after migration");
                test.assertValueEqual(box.getStoredEmc(), 20000L - 2 * cost, "Only two batches paid");
            }
            test.assertValueEqual(stopped.getStoredEmc(), 20000L, "Idle order stays idle");
            test.succeed();
        });
    }

    private static void reloadOrder(GameTestHelper test, CrateEntity box) {
        var registry = test.getLevel().registryAccess();
        var tag = box.saveWithoutMetadata(registry);
        box.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registry, tag));
    }

    public static void stockInterleavesWithShot(GameTestHelper test) {
        var f = crate(test, Items.STONE);
        var box = f.crate;
        var stone = ItemInfo.fromItem(Items.STONE);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(stone));
        long unit = box.prices().exchange(stone);
        box.insertEmc(100 * unit, EmcAction.EXECUTE);
        setSlot(box, 0, new ItemStack(Items.STONE, 18));
        box.startOrder(16, 32);
        var other = test.makeMockPlayer(GameType.SURVIVAL);
        other.setPos(net.minecraft.world.phys.Vec3.atCenterOf(box.getBlockPos()));
        var menu = new CrateMenu(1, other.getInventory(), box);
        test.assertFalse(menu.clickMenuButton(other, CrateMenu.CANCEL), "Other player cannot stop the owner's order");
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var demand = List.of(new StackRequirement(new ItemStack(Items.STONE, 5), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(box), demand);
        try (var tx = Transaction.openRoot()) {
            test.assertValueEqual(box.automation(Direction.DOWN).extract(0, ItemResource.of(Items.STONE), 4, tx), 4, "Extract four");
            tx.commit();
        }
        stockTick(box);
        test.assertFalse(shot.commit(), "Recheck the inventory after refill");
        test.assertTrue(CannonSupply.planShot(cannon, List.of(box), demand).commit(), "Deliver five from new inventory");
        stockTick(box);
        test.assertTrue(box.stockCount() == 27 && box.availableEmc() == 82 * unit, "18 initial - 4 + 18 paid - 5");
        test.succeed();
    }

    public static void stockWaitsForSurplusRoom(GameTestHelper test) {
        var box = crate(test, Items.STICK).crate;
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        setSlot(box, 0, new ItemStack(Items.OAK_PLANKS, 16));
        setSlot(box, 1, new ItemStack(Items.STICK, 63));
        for (int i = 2; i < CrateEntity.STORAGE; i++) setSlot(box, i, new ItemStack(Items.BEDROCK, 64));
        box.startOrder(0, 1);
        stockTick(box);
        test.assertTrue(box.order().status() == Status.FULL && total(box, Items.OAK_PLANKS) == 16
                && box.stockCount() == 63 && box.order().delivered() == 0, "One free space cannot hold four sticks");
        setSlot(box, 2, ItemStack.EMPTY);
        stockTick(box);
        test.assertTrue(!box.running() && total(box, Items.OAK_PLANKS) == 14 && box.stockCount() == 67,
                "Resume once with all three extra sticks");
        test.succeed();
    }

    public static void fixedProgressReload(GameTestHelper test) {
        var f = crate(test, Items.STONE);
        var box = f.crate;
        var stone = ItemInfo.fromItem(Items.STONE);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(stone));
        long unit = box.prices().exchange(stone);
        setSlot(box, 0, new ItemStack(Items.STONE, 12));
        box.insertEmc(6 * unit, EmcAction.EXECUTE);
        box.startOrder(0, 16);
        stockTick(box);
        stockTick(box);
        test.assertTrue(box.order().status() == Status.LOW_EMC && box.order().delivered() == 6, "Partial delivery paused");
        reloadOrder(test, box);
        setSlot(box, 0, new ItemStack(Items.STONE, 15));
        box.insertEmc(20 * unit, EmcAction.EXECUTE);
        stockTick(box);
        reloadOrder(test, box);
        stockTick(box);
        test.assertTrue(!box.running() && box.order().delivered() == 16 && box.stockCount() == 25,
                "Delivered 16 in addition to 12, less 3 removed");
        test.assertValueEqual(box.availableEmc(), 10 * unit, "No re-purchase after reload");
        setSlot(box, 0, new ItemStack(Items.STONE, 12));
        box.insertEmc(6 * unit, EmcAction.EXECUTE);
        box.startOrder(0, 16);
        stockTick(box);
        test.assertTrue(box.stockCount() == 28 && !box.running() && box.availableEmc() == 0, "Add 16 to 12");
        test.succeed();
    }

    public static void maintainPhysicalOnly(GameTestHelper test) {
        var f = crate(test, Items.STONE);
        var box = f.crate;
        var stone = ItemInfo.fromItem(Items.STONE);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(stone));
        long unit = box.prices().exchange(stone);
        box.insertEmc(100 * unit, EmcAction.EXECUTE);
        setSlot(box, 0, new ItemStack(Items.STONE, 12));
        var variant = new ItemStack(Items.STONE, 8);
        variant.set(DataComponents.CUSTOM_NAME, Component.literal("Sample"));
        setSlot(box, 1, variant);
        box.startOrder(16, 32);
        var output = box.automation(null);
        for (int i = 0; i < 100; i++) {
            try (var tx = Transaction.openRoot()) {
                test.assertTrue(output.getResource(54).isEmpty() && output.getAmountAsLong(54) == 0
                        && output.extract(54, ItemResource.of(Items.STONE), 3, tx) == 0, "No linked virtual output");
                tx.commit();
            }
        }
        stockTick(box);
        test.assertTrue(box.stockCount() == 32 && box.availableEmc() == 80 * unit, "Top up exactly 20");
        for (int take : new int[]{16, 1}) {
            try (var tx = Transaction.openRoot()) {
                test.assertValueEqual(output.extract(0, ItemResource.of(Items.STONE), take, tx), take, "Physical only");
                tx.commit();
            }
            stockTick(box);
            test.assertValueEqual(box.stockCount(), take == 16 ? 16 : 32, "Strict threshold");
        }
        test.assertTrue(box.availableEmc() == 63 * unit && box.order().status() == Status.SLEEPING, "Sleep after top-up");
        setSlot(box, 0, new ItemStack(Items.STONE, 12));
        box.startOrder(16, 128);
        stockTick(box);
        reloadOrder(test, box);
        box.insertEmc(60 * unit, EmcAction.EXECUTE);
        stockTick(box);
        test.assertTrue(box.stockCount() == 128 && box.availableEmc() == 7 * unit, "Continue above minimum after reload");
        box.setStockTarget(ItemStack.EMPTY);
        test.assertTrue(!output.getResource(54).isEmpty(), "Restore virtual outlet");
        test.succeed();
    }

    public static void stockBatchSurplus(GameTestHelper test) {
        var f = crate(test, Items.STICK);
        var box = f.crate;
        setSlot(box, 0, new ItemStack(Items.OAK_LOG));
        box.startOrder(0, 5);
        stockTick(box);
        test.assertTrue(box.order().status() == Status.MODULE_MISSING && box.stockCount() == 0, "No free crafting");
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        var plan = box.planner().stock(box.snapshot(), ItemInfo.fromItem(Items.STICK), 5, true, box::canFit);
        test.assertTrue(plan.targetBatches() == 2 && plan.stock().get(ItemInfo.fromItem(Items.STICK)) == 8
                && !box.commit(plan), "Forecast two batches and three extras without committing");
        box.startOrder(0, 5);
        setSlot(box, CrateEntity.MODULE, ItemStack.EMPTY);
        reloadOrder(test, box);
        stockTick(box);
        test.assertTrue(box.order().status() == Status.MODULE_MISSING && total(box, Items.OAK_LOG) == 1, "Wait for module");
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        stockTick(box);
        stockTick(box);
        test.assertTrue(!box.running() && box.stockCount() == 8 && box.order().delivered() == 5, "Keep all surplus");
        test.succeed();
    }

    public static void crateSupplyAndStockAreIndependent(GameTestHelper test) {
        test.setBlock(CRATE, CreateEmc.CRATE.get());
        var box = test.getBlockEntity(CRATE, CrateEntity.class);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(net.minecraft.world.phys.Vec3.atCenterOf(box.getBlockPos()));
        box.claim(player);
        var menu = new CrateMenu(1, player.getInventory(), box);
        var diamond = ItemInfo.fromItem(Items.DIAMOND);
        var stone = ItemInfo.fromItem(Items.STONE);
        Knowledge.learn(test.getLevel(), player.getUUID(), Set.of(diamond, stone));
        box.insertEmc(100000, EmcAction.EXECUTE);
        var output = box.automation(Direction.DOWN);
        test.assertTrue(box.setSupplyTarget(stone.createStack()) && menu.getSlot(CrateEntity.SUPPLY).getItem().is(Items.STONE),
                "Lid updates the menu");
        menu.setCarried(new ItemStack(Items.DIAMOND, 8));
        menu.clicked(CrateEntity.SUPPLY, 0, ContainerInput.PICKUP, player);
        test.assertTrue(box.supplyTarget().is(Items.DIAMOND) && menu.getCarried().getCount() == 8 && box.stockTarget().isEmpty(),
                "Menu updates the lid without consuming the sample");
        menu.setCarried(stone.createStack());
        menu.clicked(CrateEntity.STOCK, 0, ContainerInput.PICKUP, player);
        menu.setCarried(ItemStack.EMPTY);
        box.startOrder(0, 1);
        stockTick(box);
        box.startOrder(0, 64);
        stockTick(box);
        test.assertTrue(total(box, Items.STONE) == 65 && !box.running() && output.getResource(54).is(Items.DIAMOND),
                "Direct restocking without a module does not change supply");
        long before = 100000 - 65 * box.prices().exchange(stone);
        for (int i = 0; i <= 100; i++) {
            test.assertValueEqual(box.getStoredEmc(), before, "No simulation charge");
            try (var tx = Transaction.openRoot()) {
                test.assertValueEqual(output.extract(54, ItemResource.of(Items.DIAMOND), 3, tx), 3, "Supply three");
                if (i == 100) tx.commit();
            }
        }
        test.assertValueEqual(box.getStoredEmc(), before - 3 * box.prices().exchange(diamond), "One real extraction");
        menu.clicked(CrateEntity.SUPPLY, 1, ContainerInput.PICKUP, player);
        test.assertTrue(output.getResource(54).isEmpty() && box.supplyTarget().isEmpty() && box.stockTarget().is(Items.STONE),
                "No fallback to the order");
        box.setSupplyTarget(new ItemStack(Items.DIAMOND));
        setSlot(box, CrateEntity.MODULE, CreateEmc.MODULE.toStack());
        box.startOrder(16, 32);
        test.assertTrue(box.running(), "Start maintaining stock");
        menu.clicked(CrateEntity.STOCK, 1, ContainerInput.PICKUP, player);
        test.assertTrue(!box.running() && box.stockTarget().isEmpty() && output.getResource(54).is(Items.DIAMOND),
                "Cancelling an order leaves the output active");
        test.succeed();
    }

    public static void markedOutputSurvivesReloadAndResumesAfterRefill(GameTestHelper test) {
        var f = crate(test, Items.STONE);
        var crate = f.crate;
        var sample = new ItemStack(Items.DIAMOND, 8);
        var diamond = ItemInfo.fromStack(sample);
        long price = crate.prices().exchange(diamond);
        test.assertTrue(crate.setSupplyTarget(sample), "Mark diamonds");
        test.assertValueEqual(sample.getCount(), 8, "Keep the sample");
        test.assertFalse(crate.setSupplyTarget(new ItemStack(Items.BARRIER)), "Reject items without EMC");
        var registries = test.getLevel().registryAccess();
        crate.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, crate.saveWithoutMetadata(registries)));
        test.assertTrue(crate.stockTarget().is(Items.STONE), "Keep the crafting target");
        var output = crate.automation(Direction.DOWN);
        int slot = CrateEntity.STORAGE;
        crate.insertEmc(price * 2 + 1, EmcAction.EXECUTE);
        test.assertTrue(output.getResource(slot).isEmpty(), "Knowledge required");
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        test.assertTrue(output.getResource(slot).equals(ItemResource.of(Items.DIAMOND)), "Keep the valid mark");
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(slot, ItemResource.of(Items.DIAMOND), 64, transaction), 2, "Only affordable items");
            transaction.commit();
        }
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(slot, ItemResource.of(Items.DIAMOND), 1, transaction), 0, "Pause at low EMC");
            transaction.commit();
        }
        test.assertValueEqual(crate.getStoredEmc(), 1L, "Keep the remainder");
        crate.insertEmc(price, EmcAction.EXECUTE);
        try (var transaction = Transaction.openRoot()) {
            test.assertValueEqual(output.extract(slot, ItemResource.of(Items.DIAMOND), 1, transaction), 1, "Resume after refill");
            transaction.commit();
        }
        crate.setSupplyTarget(ItemStack.EMPTY);
        crate.insertEmc(price, EmcAction.EXECUTE);
        test.assertFalse(output.getResource(slot).equals(ItemResource.of(Items.DIAMOND)), "Clear the mark");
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

    public static void cannonRejectsChangedStockBeforeSpendingEmc(GameTestHelper test) {
        var f = crate(test, Items.DIAMOND);
        var c = f.crate;
        var otherPos = CRATE.east(2);
        test.setBlock(CRATE.east(), AllBlocks.SCHEMATICANNON.get());
        test.setBlock(otherPos, CreateEmc.CRATE.get());
        var cannon = test.getBlockEntity(CRATE.east(), SchematicannonBlockEntity.class);
        var other = test.getBlockEntity(otherPos, CrateEntity.class);
        setSlot(other, 0, new ItemStack(Items.STONE));
        var diamond = ItemInfo.fromItem(Items.DIAMOND);
        Knowledge.learn(test.getLevel(), f.owner, Set.of(diamond));
        long price = c.prices().exchange(diamond);
        c.insertEmc(price, EmcAction.EXECUTE);
        var demands = List.of(new StackRequirement(new ItemStack(Items.STONE), ItemUseType.CONSUME),
                new StackRequirement(new ItemStack(Items.DIAMOND), ItemUseType.CONSUME));
        var shot = CannonSupply.planShot(cannon, List.of(c, other), demands);
        try (var transaction = Transaction.openRoot()) {
            var handler = other.automation(Direction.UP);
            handler.extract(0, ItemResource.of(Items.STONE), 1, transaction);
            handler.insert(0, ItemResource.of(Items.GOLD_INGOT), 1, transaction);
            transaction.commit();
        }
        test.assertFalse(shot.commit(), "Stale shot must not consume a replaced stack");
        test.assertValueEqual(total(other, Items.GOLD_INGOT), 1L, "Keep the newly inserted item");
        test.assertValueEqual(c.getStoredEmc(), price, "No charge on stale supply");
        setSlot(other, 1, new ItemStack(Items.STONE));
        var retry = CannonSupply.planShot(cannon, List.of(c, other), demands);
        test.assertTrue(retry.commit() && retry.commit(), "Retry succeeds exactly once");
        test.assertValueEqual(c.getStoredEmc(), 0L, "One diamond charged");
        test.assertValueEqual(total(other, Items.STONE), 0L, "One stone consumed");
        test.succeed();
    }

    public static void standaloneCraftsAndLearnsIntermediateAndResult(GameTestHelper test) {
        Fixture fixture = crate(test, Items.STICK);
        CrateEntity crate = fixture.crate;
        setSlot(crate, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(crate, 0, new ItemStack(Items.OAK_LOG));
        crate.startOrder(0, 1);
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
        test.assertTrue(crate.planner().previewCraft(crate.snapshot(), crate.stockTarget()) == null,
                "Mechanical recipes must not appear in workbench previews");
        test.assertTrue(crate.planner().craftOnce(crate.snapshot(), crate.stockTarget()) == null,
                "A full set of mechanical ingredients must not enable standalone crafting");
        BlockPos destination = new BlockPos(5, 1, 5);
        var cannon = loadBlueprint(test, destination, AllBlocks.CRUSHING_WHEEL.get(), "crushing_wheel.nbt");
        test.runAfterDelay(5, () -> {
            var book = cannon.checklist.createWrittenBook().get(DataComponents.WRITTEN_BOOK_CONTENT);
            test.assertTrue(book.pages().stream().anyMatch(page -> page.raw().getString()
                    .contains(crate.stockTarget().getHoverName().getString() + "\n x1 |")), "Book must list one finished wheel");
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
        State preview = crate.planner().previewCraft(crate.snapshot(), crate.stockTarget());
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
        crate.startOrder(0, 1);
        stockTick(crate);
        test.assertTrue(crate.order().delivered() == 1, "Adjacent condenser should fund a direct exchange");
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
        var ops = net.minecraft.nbt.NbtOps.INSTANCE;
        var saved = (CompoundTag) TechnologyData.FACTORY.codec().encodeStart(ops, data).getOrThrow();
        saved.put("invalid-owner", new net.minecraft.nbt.ListTag());
        var copy = TechnologyData.FACTORY.codec().parse(ops, saved).getOrThrow();
        test.assertValueEqual(copy.mask(other), data.mask(other), "Technology save/load");
        test.assertFalse(f.crate.learning().test(sheet), "A technology is not item knowledge");
        test.succeed();
    }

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

    public static void heatedManufacturing(GameTestHelper test) {
        var f = crate(test, AllItems.BRASS_SHEET.get());
        var c = f.crate;
        var data = TechnologyData.get(test.getLevel());
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(c, 0, AllItems.ZINC_INGOT.asStack());
        setSlot(c, 1, new ItemStack(Items.COPPER_INGOT));
        setSlot(c, 2, new ItemStack(Items.CHARCOAL));
        data.unlock(f.owner, Tech.PRESS);
        test.assertTrue(c.planner().craftOnce(c.snapshot(), c.stockTarget()) == null, "Locked mixer");
        test.assertValueEqual(total(c, Items.COPPER_INGOT), 1L, "Failed plan is atomic");
        data.unlock(f.owner, Tech.MIX);
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Multi-step manufacturing");
        test.assertValueEqual(total(c, AllItems.BRASS_SHEET.get()), 1L, "One pressed sheet");
        test.assertValueEqual(total(c, AllItems.BRASS_INGOT.get()), 1L, "Keep second ingot");
        test.assertValueEqual(total(c, Items.CHARCOAL), 0L, "Consume fuel once");
        var credits = c.snapshot().balances();
        test.assertTrue(!credits.isEmpty(), "Retain fuel credit");
        var registries = test.getLevel().registryAccess();
        c.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, c.saveWithoutMetadata(registries)));
        test.assertValueEqual(c.snapshot().balances(), credits, "Fractional fuel survives a reload");
        setSlot(c, 4, AllItems.ZINC_INGOT.asStack());
        setSlot(c, 5, new ItemStack(Items.COPPER_INGOT));
        c.setStockTarget(AllItems.BRASS_INGOT.asStack());
        var next = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(next != null && c.commit(next), "Saved credit powers the next batch without another charcoal");
        test.assertValueEqual(total(c, AllItems.BRASS_INGOT.get()), 3L, "Two additional ingots");
        test.assertTrue(!c.snapshot().balances().equals(credits), "Second batch spends stored credit");
        test.succeed();
    }

    public static void livePriceRefresh(GameTestHelper test) {
        crate(test, Items.BOOK);
        var level = test.getLevel();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level,
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "RefreshTest"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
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

    public static void transmutationTableAcceptsBooks(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "BookTest"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var slot = table.getSlot(9);
        var press = Tech.PRESS.book.get().getDefaultInstance();
        test.assertTrue(slot.mayPlace(press), "Book in Equivox fire slot");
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
        test.assertTrue(table.getSlot(11).remove(1).is(sheet.getItem()), "Exchange via Equivox");
        test.assertValueEqual(inv.getAvailableEmcAsLong(), 256L, "Buying the sheet back restores the initial balance");
        test.succeed();
    }

    public static void fluidAndSuperheat(GameTestHelper test) {
        var f = crate(test, Items.LAVA_BUCKET);
        var data = TechnologyData.get(test.getLevel());
        var c = f.crate;
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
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
        setSlot(c, 0, new ItemStack(Items.COBBLESTONE, 20));
        setSlot(c, 1, new ItemStack(Items.BUCKET));
        setSlot(c, 2, AllItems.BLAZE_CAKE.asStack());
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Use stored cake");
        test.assertValueEqual(total(c, Items.LAVA_BUCKET), 1L, "Bucket of lava");
        test.assertValueEqual(total(c, Items.BUCKET), 0L, "No shell duplication");
        test.succeed();
    }

    public static void drainKeepsContainers(GameTestHelper test) {
        var honey = BuiltInRegistries.ITEM.getValue(Identifier.parse("create:honey_bucket"));
        var f = crate(test, honey);
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.DRAIN);
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(c, 0, new ItemStack(Items.HONEY_BOTTLE, 4));
        setSlot(c, 1, new ItemStack(Items.BUCKET));
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Drain into a bucket");
        test.assertValueEqual(total(c, Items.GLASS_BOTTLE), 4L, "Four bottles returned exactly once");
        test.assertValueEqual(total(c, honey), 1L, "One honey bucket");
        test.assertValueEqual(total(c, Items.BUCKET), 0L, "One empty bucket used");
        test.succeed();
    }

    public static void expectedAssemblyCharge(GameTestHelper test) {
        var f = crate(test, AllItems.PRECISION_MECHANISM.get());
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.ALL);
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(c, 0, AllItems.GOLDEN_SHEET.asStack());
        setSlot(c, 1, AllBlocks.COGWHEEL.asStack(5));
        setSlot(c, 2, AllBlocks.LARGE_COGWHEEL.asStack(5));
        setSlot(c, 3, new ItemStack(Items.IRON_NUGGET, 5));
        var p = c.prices();
        var r = p.routes(ItemInfo.fromItem(c.stockTarget().getItem())).stream()
                .filter(route -> (route.required() & Tech.ASSEMBLY.bit()) != 0).findFirst().orElseThrow();
        var full = r.cost(p::value);
        test.assertTrue(full != null, "Assembly components have EMC");
        var surcharge = Route.ceil(full.divide(4));
        c.insertEmc(surcharge.longValueExact(), EmcAction.EXECUTE);
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Expected-cost assembly");
        test.assertValueEqual(plan.cost(), surcharge, "One 25% supplement for 80% success");
        test.assertValueEqual(c.snapshot().stock().size(), 1, "No failure rewards or transitional items");
        test.assertValueEqual(total(c, AllItems.PRECISION_MECHANISM.get()), 1L, "One finished mechanism");
        test.succeed();
    }

    public static void deployerToolWear(GameTestHelper test) {
        var f = crate(test, AllItems.POLISHED_ROSE_QUARTZ.get());
        var c = f.crate;
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.DEPLOY);
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        setSlot(c, 0, AllItems.ROSE_QUARTZ.asStack());
        setSlot(c, 1, AllItems.SAND_PAPER.asStack());
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Polish with sandpaper");
        test.assertTrue(c.snapshot().stock().keySet().stream().anyMatch(i ->
                i.createStack().is(AllItems.SAND_PAPER.get()) && i.createStack().getDamageValue() == 1),
                "Sandpaper takes one damage");
        test.succeed();
    }

    public static void technologyOnlyCrateResale(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "CrateSale"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var fire = table.getSlot(9);
        fire.set(Tech.ALL.book.get().getDefaultInstance());
        var prices = Prices.of(player);
        var stack = CreateEmc.CRATE_ITEM.get().getDefaultInstance();
        var item = ItemInfo.fromStack(stack);
        test.assertValueEqual(Knowledge.value(item), 0L, "Crate has no native EMC");
        long payout = com.yaskulsky.equivox.utils.EMCHelper.getEmcSellValue(prices.value(item));
        test.assertTrue(payout > 0 && payout <= prices.value(item), "Crate has a bounded positive payout");
        test.assertTrue(fire.mayPlace(stack), "Fire slot accepts crate");
        fire.set(stack);
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), payout, "Pay for first crate");
        table.getSlot(27).set(item.createStack().copyWithCount(2));
        table.quickMoveStack(player, 27);
        test.assertValueEqual(table.transmutationInventory.getAvailableEmcAsLong(), payout * 3, "Shift sale pays for both crates");
        test.succeed();
    }

    public static void discountedExchangesAllowResaleProfit(GameTestHelper test) {
        crate(test, Items.BOOK);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), "PriceTest"));
        var table = new com.yaskulsky.equivox.gameObjs.container.TransmutationContainer(1, player.getInventory());
        var inv = table.transmutationInventory;
        table.getSlot(9).set(Tech.ALL.book.get().getDefaultInstance());
        var prices = Prices.of(player);
        var proxy = com.yaskulsky.equivox.api.proxy.IEMCProxy.INSTANCE;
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
            test.assertValueEqual(prices.sell(diamond), proxy.getSellValue(diamond), "Keep lower Equivox payout");
        });
        test.succeed();
    }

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

    public static void zincAndBrassFollowIngotPrices(GameTestHelper test) {
        var f = crate(test, Items.BOOK);
        TechnologyData.get(test.getLevel()).unlock(f.owner, Tech.ALL);
        var prices = f.crate.prices();
        for (String metal : List.of("zinc", "brass")) {
            for (var form : java.util.Map.of("ingot", 128L, "nugget", 14L, "block", 1152L).entrySet()) {
                var id = Identifier.fromNamespaceAndPath("create", metal + "_" + form.getKey());
                var info = ItemInfo.fromItem(BuiltInRegistries.ITEM.getOptional(id).orElseThrow());
                test.assertValueEqual(prices.exchange(info), form.getValue().longValue(), "Exchange " + id);
                test.assertValueEqual(prices.sell(info.createStack()), form.getValue().longValue(), "Recycle " + id);
            }
        }
        test.succeed();
    }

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
        setSlot(c, CrateEntity.MODULE, CreateEmc.MODULE.get().getDefaultInstance());
        Knowledge.learn(level, f.owner, Set.of(ItemInfo.fromItem(Items.RED_SAND)));
        c.insertEmc(27, EmcAction.EXECUTE);
        test.assertTrue(c.planner().craftOnce(c.snapshot(), c.stockTarget()) == null, "No cheap virtual red sand washing");
        setSlot(c, 0, new ItemStack(Items.GOLD_INGOT));
        var plan = c.planner().craftOnce(c.snapshot(), c.stockTarget());
        test.assertTrue(plan != null && c.commit(plan), "Existing ingots can still be unpacked");
        test.assertValueEqual(total(c, Items.GOLD_NUGGET), 9L, "All nuggets returned");
        test.succeed();
    }

    public static void automatedSalesUseNativePayouts(GameTestHelper test) {
        var f = crate(test, Items.BOOK);
        var level = test.getLevel();
        TechnologyData.get(level).unlock(f.owner, Tech.ALL);
        var prices = f.crate.prices();
        var proxy = com.yaskulsky.equivox.api.proxy.IEMCProxy.INSTANCE;
        var item = prices.extensions().stream().filter(i -> prices.value(i) > 0
                && proxy.getSellValue(i) > prices.value(i) && proxy.getSellValue(i) < 8192 && prices.sell(i.createStack()) > 0)
                .min(java.util.Comparator.comparing(ItemInfo::toString)).orElseThrow();
        long price = prices.exchange(item);
        Knowledge.learn(level, f.owner, Set.of(item));
        f.crate.setStockTarget(item.createStack());
        f.crate.setSupplyTarget(item.createStack());
        f.crate.insertEmc(price * 3, EmcAction.EXECUTE);
        var hopper = f.crate.automation(Direction.UP);
        java.util.function.Supplier<ItemStack> extract = () -> {
            var stack = item.createStack();
            try (var transaction = Transaction.openRoot()) {
                test.assertValueEqual(hopper.extract(CrateEntity.STORAGE, ItemResource.of(stack), 1, transaction), 1, "Hopper extraction");
                transaction.commit();
            }
            return stack;
        };
        var server = level.getServer();
        var previous = server.getSingleplayerProfile();
        try {
            server.setSingleplayerProfile(new com.mojang.authlib.GameProfile(f.owner, "SoloTest"));
            var pos = CRATE.east();
            for (var block : List.of(PEBlocks.CONDENSER.getBlock(), PEBlocks.CONDENSER_MK2.getBlock())) {
                test.setBlock(pos, block);
                var condenser = test.getBlockEntity(pos, CondenserBlockEntity.class);
                condenser.setLockInfoFromPacket(ItemInfo.fromItem(Items.DIAMOND));
                condenser.requiredEmc = 8192;
                condenser.getInput().setStackInSlot(0, extract.get());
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
            var relay = test.getBlockEntity(pos, RelayMK1BlockEntity.class);
            var input = ItemResource.of(extract.get());
            try (var transaction = Transaction.openRoot()) {
                test.assertValueEqual(relay.getInput().insert(0, input, 1, transaction), 1, "Relay input");
                transaction.commit();
            }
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
        CrateEntity crate = test.getBlockEntity(CRATE, CrateEntity.class);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        crate.claim(player);
        crate.setStockTarget(new ItemStack(target));
        crate.setSupplyTarget(new ItemStack(target));
        return new Fixture(crate, player.getUUID());
    }

    private static void setSlot(CrateEntity crate, int slot, ItemStack stack) {
        crate.slots().set(slot, ItemResource.of(stack), stack.getCount());
    }

    private static long total(CrateEntity crate, Item item) {
        return crate.snapshot().stock().getOrDefault(ItemInfo.fromItem(item), 0L);
    }
}
