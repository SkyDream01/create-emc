package dev.createemc.mixin;

import moze_intel.projecte.api.block_entity.BaseEmcBlockEntity;
import moze_intel.projecte.api.capabilities.block_entity.IEmcStorage.EmcAction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = BaseEmcBlockEntity.class, remap = false)
public interface EmcStorageAccess {
    @Invoker("forceExtractEmc")
    long createEmc$takeFromBuffer(long amount, EmcAction action);
}
