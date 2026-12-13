package dev.createemc.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel;
import dev.createemc.energy.HeaterEntity;
import net.minecraft.world.item.crafting.Recipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = BasinRecipe.class, remap = false)
abstract class BasinHeatMixin {
    @ModifyExpressionValue(method = "apply(Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;Lnet/minecraft/world/item/crafting/Recipe;Z)Z",
            at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/processing/basin/BasinBlockEntity;getHeatLevel()Lcom/simibubi/create/content/processing/burner/BlazeBurnerBlock$HeatLevel;"))
    private static HeatLevel createEmc$heat(HeatLevel original, BasinBlockEntity basin, Recipe<?> recipe, boolean simulate) {
        var level = basin.getLevel();
        if (recipe instanceof BasinRecipe processing && level != null && !level.isClientSide()
                && level.getBlockEntity(basin.getBlockPos().below()) instanceof HeaterEntity heater)
            return heater.basinHeat(processing.getRequiredHeat(), simulate);
        return original;
    }
}
