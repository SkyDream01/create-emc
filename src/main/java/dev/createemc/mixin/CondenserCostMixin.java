package dev.createemc.mixin;

import com.yaskulsky.equivox.gameObjs.block_entities.CondenserBlockEntity;
import dev.createemc.tech.Prices;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CondenserBlockEntity.class, remap = false)
public abstract class CondenserCostMixin {
    // The lock can be restored before the block has a level. Enforce the floor on use.
    @Inject(method = "tickServer", at = @At(value = "INVOKE",
            target = "Lcom/yaskulsky/equivox/gameObjs/block_entities/CondenserBlockEntity;condense()V"))
    private static void guardPacking(Level level, BlockPos pos, BlockState state, CondenserBlockEntity condenser,
                                     CallbackInfo ci) {
        var prices = Prices.singleplayer(level);
        if (prices != null) condenser.requiredEmc = prices.condenserCost(condenser.getLockInfo(), condenser.requiredEmc);
    }
}
