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
        if (item.getItem().value() instanceof TechBook) cir.setReturnValue(0L);
    }
}
