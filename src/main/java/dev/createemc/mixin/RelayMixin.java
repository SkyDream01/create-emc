package dev.createemc.mixin;

import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.block_entities.RelayMK1BlockEntity;
import dev.createemc.tech.Prices;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = RelayMK1BlockEntity.class, remap = false)
public abstract class RelayMixin {
    @Redirect(method = "tickServer", at = @At(value = "INVOKE",
            target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;getSellValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private static long sale(IEMCProxy proxy, ItemStack stack, Level level, BlockPos pos,
                             BlockState state, RelayMK1BlockEntity relay) {
        return Prices.machineSale(level, stack);
    }
}
