package dev.createemc.mixin;

import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import dev.createemc.energy.BasinHeating;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MechanicalMixerBlockEntity.class, remap = false)
abstract class MixerHeatMixin {
    @Inject(method = "tick", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/processing/basin/BasinOperatingBlockEntity;tick()V",
            shift = At.Shift.AFTER), cancellable = true)
    private void createEmc$mix(CallbackInfo ci) {
        var mixer = (MechanicalMixerBlockEntity) (Object) this;
        if (mixer.running && mixer.runningTicks == 20 && BasinHeating.pause(mixer)) ci.cancel();
    }
}
