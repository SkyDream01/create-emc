package dev.createemc.mixin;

import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import com.simibubi.create.content.kinetics.press.PressingBehaviour;
import dev.createemc.energy.BasinHeating;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PressingBehaviour.class, remap = false)
abstract class PressHeatMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void createEmc$press(CallbackInfo ci) {
        var press = (PressingBehaviour) (Object) this;
        if (press.running && press.mode == PressingBehaviour.Mode.BASIN
                && press.runningTicks <= PressingBehaviour.CYCLE / 2
                && press.specifics instanceof MechanicalPressBlockEntity machine && BasinHeating.pause(machine)) ci.cancel();
    }
}
