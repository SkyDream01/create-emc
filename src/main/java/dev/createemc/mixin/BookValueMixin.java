package dev.createemc.mixin;

import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.tech.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = com.yaskulsky.equivox.impl.EMCProxyImpl.class, remap = false)
public abstract class BookValueMixin {
    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void noCopy(ItemInfo item, CallbackInfoReturnable<Long> cir) {
        // The backpack has a personal price only. Equivox's global mapper cannot see technology or contents.
        if (item.getItem().value() instanceof TechBook
                || item.getItem().value() instanceof dev.createemc.backpack.EnergyBackpack) cir.setReturnValue(0L);
    }
}
