package dev.createemc.energy;

import com.simibubi.create.content.processing.basin.*;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import dev.createemc.mixin.BasinOperatorAccess;

public final class BasinHeating {
    private BasinHeating() {}

    public static boolean pause(BasinOperatingBlockEntity machine) {
        var level = machine.getLevel();
        if (level == null || level.isClientSide()
                || !(((BasinOperatorAccess) machine).createEmc$currentRecipe() instanceof BasinRecipe recipe)
                || recipe.getRequiredHeat() == HeatCondition.NONE) return false;
        var pos = machine.getBlockPos().below(2);
        if (!(level.getBlockEntity(pos) instanceof BasinBlockEntity basin)
                || !(level.getBlockEntity(pos.below()) instanceof HeaterEntity heater)) return false;
        if (machine.getSpeed() == 0 || !machine.isSpeedRequirementFulfilled()) return true;
        // Recheck inputs before charging. If the recipe disappeared, let Create
        // finish its motion without heat and reject the now invalid commit.
        if (heater.basinHeat(recipe.getRequiredHeat(), true)
                == com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel.NONE) return true;
        return BasinRecipe.match(basin, recipe) && !heater.process(recipe.getRequiredHeat());
    }
}
