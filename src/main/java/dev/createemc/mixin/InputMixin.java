package dev.createemc.mixin;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import com.yaskulsky.equivox.gameObjs.container.slots.transmutation.*;
import dev.createemc.tech.*;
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
            target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;hasValue(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean learnItem(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).stack(stack) > 0; }
}
