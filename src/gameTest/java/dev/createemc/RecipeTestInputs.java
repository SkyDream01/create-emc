package dev.createemc;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingInput;
import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler.GroupedItems;
import java.util.List;
import net.createmod.catnip.math.Pointing;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;

public final class RecipeTestInputs {
    private RecipeTestInputs() {}

    public static CraftingInput grid(CraftingRecipe recipe, List<ItemStack> items) {
        if (!(recipe instanceof MechanicalCraftingRecipe mechanical)) return CraftingInput.of(3, 3, items);
        // Merge rows just as Create does so the matcher sees an actual mechanical input.
        var grid = new GroupedItems();
        for (int y = 0; y < mechanical.getHeight(); y++) {
            var row = new GroupedItems();
            for (int x = 0; x < mechanical.getWidth(); x++) {
                var cell = new GroupedItems(items.get(y * mechanical.getWidth() + x));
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
