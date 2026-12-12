package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = SlotOutput.class, remap = false)
public abstract class OutputMixin {
    @Shadow @Final private TransmutationInventory inv;

    @Redirect(method = {"remove", "mayPickup"}, at = @At(value = "INVOKE", target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long quote(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).stack(stack); }

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void validate(int amount, CallbackInfoReturnable<ItemStack> cir) {
        ItemStack stack = ((SlotOutput)(Object)this).getItem();
        if (amount <= 0 || Prices.of(inv.player).stack(stack) <= 0 || !inv.provider.hasKnowledge(stack))
            cir.setReturnValue(ItemStack.EMPTY);
    }
}
