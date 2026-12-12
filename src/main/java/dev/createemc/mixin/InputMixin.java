package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = {SlotInput.class, SlotLock.class, SlotUnlearn.class}, remap = false)
public abstract class InputMixin {
    @Shadow(remap = false) @Final private TransmutationInventory inv;

    @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true)
    private void accept(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (stack.isEmpty()) return;
        var prices = Prices.of(inv.player);
        if (prices.changed(ItemInfo.fromStack(stack)))
            cir.setReturnValue(prices.stack(stack) > 0 && (!((Object)this instanceof SlotUnlearn)
                    || !((SlotUnlearn)(Object)this).hasItem()));
    }

    @Redirect(method = "set", require = 0, at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;hasValue(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean learnItem(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).stack(stack) > 0; }
}
