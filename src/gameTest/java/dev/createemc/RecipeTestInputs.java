package dev.createemc;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingInput;
import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler.GroupedItems;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.Level;
import net.createmod.catnip.api.math.Pointing;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;

public final class RecipeTestInputs {
    private RecipeTestInputs() {}

    public static List<ItemStack> samples(CraftingRecipe recipe, Level level) {
        var ingredients = recipe instanceof MechanicalCraftingRecipe mechanical ? mechanical.getPattern().ingredients()
                : recipe instanceof ShapedRecipe shaped ? shaped.getIngredients()
                : recipe.placementInfo().ingredients().stream().map(Optional::of).toList();
        var context = SlotDisplayContext.fromLevel(level);
        var cells = new ArrayList<ItemStack>();
        for (var ingredient : ingredients) {
            if (ingredient.isEmpty()) cells.add(ItemStack.EMPTY);
            else {
                var choice = ingredient.get();
                cells.add(choice.display().resolveForStacks(context).stream().filter(choice::test)
                        .findFirst().orElseThrow(() -> new AssertionError("Missing ingredient " + choice)).copy());
            }
        }
        while (cells.size() < 9) cells.add(ItemStack.EMPTY);
        return cells;
    }

    public static CraftingInput grid(CraftingRecipe recipe, List<ItemStack> items) {
        if (!(recipe instanceof MechanicalCraftingRecipe mechanical)) return CraftingInput.of(3, 3, items);
        // Merge rows just as Create does so the matcher sees an actual mechanical input.
        var grid = new GroupedItems();
        for (int y = 0; y < mechanical.getPattern().height(); y++) {
            var row = new GroupedItems();
            for (int x = 0; x < mechanical.getPattern().width(); x++) {
                var cell = new GroupedItems(items.get(y * mechanical.getPattern().width() + x));
                row.mergeOnto(cell, Pointing.RIGHT);
                row = cell;
            }
            grid.mergeOnto(row, Pointing.DOWN);
            grid = row;
        }
        grid.calcStats();
        return MechanicalCraftingInput.of(grid);
    }
}
