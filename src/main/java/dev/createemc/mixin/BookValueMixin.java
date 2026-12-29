package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = moze_intel.projecte.impl.EMCProxyImpl.class, remap = false)
public abstract class BookValueMixin {
    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void noCopy(ItemInfo item, CallbackInfoReturnable<Long> cir) {
        // The backpack has a personal price only. ProjectE's global mapper cannot see technology or contents.
        if (item.getItem().value() instanceof TechBook
                || item.getItem().value() instanceof dev.createemc.backpack.EnergyBackpack) cir.setReturnValue(0L);
    }
}
