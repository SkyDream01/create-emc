package dev.createemc.mixin;

import dev.createemc.tech.Prices;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.block_entities.CondenserBlockEntity;
import moze_intel.projecte.gameObjs.block_entities.CondenserMK2BlockEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = {CondenserBlockEntity.class, CondenserMK2BlockEntity.class}, remap = false)
public abstract class CondenserMixin {
    // Both tiers remove their input unconditionally, even if the payout rounds to zero.
    @Redirect(method = "condense", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;isEmpty()Z"))
    private boolean skipUnsellable(ItemStack stack) {
        return stack.isEmpty() || Prices.machineSale(((CondenserBlockEntity)(Object)this).getLevel(), stack) == 0;
    }

    @Redirect(method = "condense", at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getSellValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long sale(IEMCProxy proxy, ItemStack stack) {
        return Prices.machineSale(((CondenserBlockEntity)(Object)this).getLevel(), stack);
    }
}
