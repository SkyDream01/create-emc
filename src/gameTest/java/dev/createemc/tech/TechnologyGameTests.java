package dev.createemc.tech;

import static dev.createemc.RecipeTestInputs.grid;
import static dev.createemc.RecipeTestInputs.samples;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import com.yaskulsky.equivox.gameObjs.registries.PEDataComponentTypes;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.crafting.CraftingPlanner;
import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;

public final class TechnologyGameTests {
    private static TechnologyData roundTrip(TechnologyData data) {
        var codec = TechnologyData.FACTORY.codec();
        return codec.parse(NbtOps.INSTANCE, codec.encodeStart(NbtOps.INSTANCE, data).getOrThrow()).getOrThrow();
    }

    public static void bookLayoutsAndStations(GameTestHelper test) {
        var level = test.getLevel();
        for (Tech tech : Tech.values()) {
            if (tech == Tech.ALL) continue;
            var recipe = (CraftingRecipe) level.getServer().getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, tech.book.getId())).orElseThrow().value();
            int side = tech.tier == 2 ? 5 : 3;
            test.assertTrue(recipe instanceof ShapedRecipe shaped ? shaped.getWidth() == side && shaped.getHeight() == side
                    : recipe instanceof MechanicalCraftingRecipe m && m.getPattern().width() == side && m.getPattern().height() == side, tech + " grid dimensions");
            test.assertTrue(tech.tier == 0 ? recipe instanceof ShapedRecipe && recipe.getType() == RecipeType.CRAFTING
                    : recipe instanceof MechanicalCraftingRecipe mechanical && !mechanical.acceptsMirrored(),
                    tech + " crafting station");
            var cells = samples(recipe, level);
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

    public static void booksConsumeTwoFullStarsOfTheirTier(GameTestHelper test) {
        var level = test.getLevel();
        var stars = List.of(PEItems.KLEIN_STAR_EIN, PEItems.KLEIN_STAR_DREI, PEItems.KLEIN_STAR_SPHERE);
        var owner = UUID.randomUUID();
        TechnologyData.get(level).unlock(owner, Tech.MECHANICAL);
        var planner = new CraftingPlanner(level, Prices.get(level, owner), item -> true, true,
                BigInteger.valueOf(Long.MAX_VALUE));
        for (Tech tech : Tech.values()) {
            if (tech == Tech.ALL) continue;
            var recipe = (CraftingRecipe) level.getServer().getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, tech.book.getId())).orElseThrow().value();
            var cells = samples(recipe, level);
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

    public static void everyIndividualSkillCombinationSurvivesReload(GameTestHelper test) {
        var data = new TechnologyData();
        var skills = java.util.Arrays.stream(Tech.values()).filter(skill -> skill != Tech.ALL).toList();
        int combinations = 1 << skills.size();
        for (int mask = 0; mask < combinations; mask++) {
            var owner = new UUID(0, mask);
            for (var skill : skills) if ((mask & skill.bit()) != 0) data.unlock(owner, skill);
        }
        var copy = roundTrip(data);
        for (int mask = 0; mask < combinations; mask++) {
            test.assertValueEqual(copy.mask(new UUID(0, mask)), mask, "Restored technology mask " + mask);
        }
        test.succeed();
    }

    public static void disabledProcessesAreNotSuggestedAsUnlocks(GameTestHelper test) {
        var level = test.getLevel();
        var owner = UUID.randomUUID();
        var sheet = com.yaskulsky.equivox.api.ItemInfo.fromItem(com.simibubi.create.AllItems.IRON_SHEET.get());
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

    public static void disablingAllBookPreservesOnlySeparatelyLearnedSkills(GameTestHelper test) {
        var data = new TechnologyData();
        var owner = UUID.randomUUID();
        test.assertTrue(data.unlock(owner, Tech.CUT) && data.unlock(owner, Tech.ALL), "Learn cutting, then all");
        var enabled = Rules.enabled.get(Tech.ALL);
        boolean previous = enabled.get();
        try {
            enabled.set(false);
            test.assertValueEqual(data.mask(owner), Tech.CUT.bit(), "A disabled book must stop granting skills");
            test.assertTrue(data.unlock(owner, Tech.PRESS), "Learn a separate skill while all is disabled");
            var copy = roundTrip(data);
            test.assertValueEqual(copy.mask(owner), Tech.CUT.bit() | Tech.PRESS.bit(), "Persist independent progress");
            enabled.set(true);
            test.assertValueEqual(copy.mask(owner), Tech.enabled() | Tech.ALL.bit(), "Restore saved all-book progress");
        } finally {
            enabled.set(previous);
        }
        test.succeed();
    }
}
