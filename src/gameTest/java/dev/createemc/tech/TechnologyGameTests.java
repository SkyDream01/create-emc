package dev.createemc.tech;

import static dev.createemc.RecipeTestInputs.grid;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import dev.createemc.CreateEmc;
import dev.createemc.crafting.CraftingPlanner;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import moze_intel.projecte.gameObjs.items.KleinStar;
import moze_intel.projecte.gameObjs.registries.PEDataComponentTypes;
import moze_intel.projecte.gameObjs.registries.PEItems;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CreateEmc.ID)
@PrefixGameTestTemplate(false)
public final class TechnologyGameTests {
    @GameTest(template = "crate_test")
    public static void bookLayoutsAndStations(GameTestHelper test) {
        var level = test.getLevel();
        for (Tech tech : Tech.values()) {
            if (tech == Tech.ALL) continue;
            var recipe = (ShapedRecipe) level.getRecipeManager().byKey(tech.book.getId()).orElseThrow().value();
            int side = tech.tier == 2 ? 5 : 3;
            test.assertTrue(recipe.getWidth() == side && recipe.getHeight() == side, tech + " grid dimensions");
            test.assertTrue(tech.tier == 0 ? recipe.getType() == RecipeType.CRAFTING
                    : recipe instanceof MechanicalCraftingRecipe mechanical && !mechanical.acceptsMirrored(),
                    tech + " crafting station");
            var cells = samples(recipe);
            test.assertTrue(cells.get(cells.size() / 2).is(Items.BOOK), tech + " book at center");
            if (tech.tier == 0) continue;
            test.assertFalse(recipe.matches(CraftingInput.of(side, side, cells), level), tech + " rejects vanilla inputs");
            for (int i = 0; i < cells.size(); i++) {
                boolean corner = side == 5 && (i == 0 || i == 4 || i == 20 || i == 24);
                var original = cells.get(i);
                test.assertValueEqual(original.isEmpty(), corner, tech + " occupancy at " + i);
                cells.set(i, corner ? new ItemStack(Items.PAPER) : ItemStack.EMPTY);
                test.assertFalse(recipe.matches(grid(recipe, cells), level), tech + " wrong occupancy at " + i);
                cells.set(i, original);
            }
        }
        test.succeed();
    }

    private static List<ItemStack> samples(ShapedRecipe recipe) {
        var cells = new ArrayList<ItemStack>();
        for (var ingredient : recipe.getIngredients())
            cells.add(ingredient.isEmpty() ? ItemStack.EMPTY : ingredient.getItems()[0].copy());
        return cells;
    }

    @GameTest(template = "crate_test")
    public static void booksConsumeTwoFullStarsOfTheirTier(GameTestHelper test) {
        var level = test.getLevel();
        var stars = List.of(PEItems.KLEIN_STAR_EIN, PEItems.KLEIN_STAR_DREI, PEItems.KLEIN_STAR_SPHERE);
        var owner = UUID.randomUUID();
        TechnologyData.get(level).unlock(owner, Tech.MECHANICAL);
        var planner = new CraftingPlanner(level, Prices.get(level, owner), item -> true, true,
                BigInteger.valueOf(Long.MAX_VALUE));
        for (Tech tech : Tech.values()) {
            if (tech == Tech.ALL) continue;
            var recipe = (ShapedRecipe) level.getRecipeManager().byKey(tech.book.getId()).orElseThrow().value();
            var cells = samples(recipe);
            var star = stars.get(tech.tier).get();
            int center = cells.size() / 2;
            test.assertValueEqual(cells.stream().filter(s -> s.getItem() instanceof KleinStar).count(), 2L, tech + " star count");
            for (int slot : List.of(center - 1, center + 1)) {
                cells.set(slot, ItemStack.EMPTY);
                test.assertFalse(recipe.matches(grid(recipe, cells), level), tech + " needs both stars");
                cells.set(slot, fullStar(PEItems.KLEIN_STAR_OMEGA.get()));
                test.assertFalse(recipe.matches(grid(recipe, cells), level), tech + " rejects a different tier");
                cells.set(slot, star.getDefaultInstance());
                test.assertFalse(recipe.matches(grid(recipe, cells), level), tech + " rejects an empty star");
                cells.get(slot).set(PEDataComponentTypes.STORED_EMC.get(), star.getMaximumEmc(cells.get(slot)) - 1);
                test.assertFalse(recipe.matches(grid(recipe, cells), level), tech + " rejects even one missing EMC");
                cells.set(slot, fullStar(star));
            }
            var input = grid(recipe, cells);
            test.assertTrue(recipe.matches(input, level), tech + " accepts two full stars");
            test.assertTrue(recipe.getRemainingItems(input).stream().allMatch(ItemStack::isEmpty), tech + " consumes all materials");
            test.assertTrue(planner.craftOnce(new CraftingPlanner.State(cells), tech.book.toStack()) != null,
                    tech + " can be automated with both stars after unlocking mechanical crafting");
            cells.set(center + 1, star.getDefaultInstance());
            test.assertTrue(planner.craftOnce(new CraftingPlanner.State(cells), tech.book.toStack()) == null,
                    tech + " cannot substitute EMC for a full star");
        }
        test.succeed();
    }

    private static ItemStack fullStar(KleinStar star) {
        var stack = star.getDefaultInstance();
        stack.set(PEDataComponentTypes.STORED_EMC.get(), star.getMaximumEmc(stack));
        return stack;
    }

    @GameTest(template = "crate_test")
    public static void everyIndividualSkillCombinationSurvivesReload(GameTestHelper test) {
        var registry = test.getLevel().registryAccess();
        var data = TechnologyData.load(new CompoundTag(), registry);
        var skills = java.util.Arrays.stream(Tech.values()).filter(skill -> skill != Tech.ALL).toList();
        int combinations = 1 << skills.size();
        for (int mask = 0; mask < combinations; mask++) {
            var owner = new UUID(0, mask);
            for (var skill : skills) if ((mask & skill.bit()) != 0) data.unlock(owner, skill);
        }
        var copy = TechnologyData.load(data.save(new CompoundTag(), registry), registry);
        for (int mask = 0; mask < combinations; mask++) {
            test.assertValueEqual(copy.mask(new UUID(0, mask)), mask, "Restored technology mask " + mask);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void disabledProcessesAreNotSuggestedAsUnlocks(GameTestHelper test) {
        var level = test.getLevel();
        var owner = UUID.randomUUID();
        var sheet = moze_intel.projecte.api.ItemInfo.fromItem(com.simibubi.create.AllItems.IRON_SHEET.get());
        test.assertTrue(Prices.get(level, owner).missing(sheet) == Tech.PRESS, "Press unlocks a sheet");
        var enabled = Rules.enabled.get(Tech.PRESS);
        boolean previous = enabled.get();
        try {
            enabled.set(false);
            var data = TechnologyData.get(level);
            test.assertFalse(data.unlock(owner, Tech.PRESS), "Cannot learn a disabled skill");
            data.unlock(owner, Tech.ALL);
            var prices = Prices.get(level, owner);
            test.assertTrue((prices.mask & Tech.PRESS.bit()) == 0, "All book respects disabled processes");
            test.assertTrue(prices.missing(sheet) == null, "Do not suggest a disabled book in previews");
        } finally {
            enabled.set(previous);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void disablingAllBookPreservesOnlySeparatelyLearnedSkills(GameTestHelper test) {
        var registries = test.getLevel().registryAccess();
        var data = TechnologyData.load(new CompoundTag(), registries);
        var owner = UUID.randomUUID();
        test.assertTrue(data.unlock(owner, Tech.CUT) && data.unlock(owner, Tech.ALL), "Learn cutting, then all");
        var enabled = Rules.enabled.get(Tech.ALL);
        boolean previous = enabled.get();
        try {
            enabled.set(false);
            test.assertValueEqual(data.mask(owner), Tech.CUT.bit(), "A disabled book must stop granting skills");
            test.assertTrue(data.unlock(owner, Tech.PRESS), "Learn a separate skill while all is disabled");
            var copy = TechnologyData.load(data.save(new CompoundTag(), registries), registries);
            test.assertValueEqual(copy.mask(owner), Tech.CUT.bit() | Tech.PRESS.bit(), "Persist independent progress");
            enabled.set(true);
            test.assertValueEqual(copy.mask(owner), Tech.enabled() | Tech.ALL.bit(), "Restore saved all-book progress");
        } finally {
            enabled.set(previous);
        }
        test.succeed();
    }
}
