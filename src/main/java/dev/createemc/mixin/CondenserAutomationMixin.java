package dev.createemc.mixin;

import com.yaskulsky.equivox.api.inventory.PEItemStacksHandler;
import com.yaskulsky.equivox.gameObjs.block_entities.CondenserMK2BlockEntity;
import com.yaskulsky.equivox.utils.PECombinedItemStacks;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CondenserMK2BlockEntity.class, remap = false)
abstract class CondenserAutomationMixin {
    @Shadow private ResourceHandler<ItemResource> automationInput;
    @Shadow private ResourceHandler<ItemResource> automationOutput;
    @Shadow private ResourceHandler<ItemResource> automationJoined;

    // Equivox 1.4.0 casts its sided wrappers to PEItemStacksHandler before combining
    // them. Keep the wrappers and their insertion/extraction restrictions intact.
    @Inject(method = "createAutomationInventory", at = @At(value = "NEW",
            target = "com/yaskulsky/equivox/utils/PECombinedItemStacks"), cancellable = true, require = 0)
    private void createEmc$combineHandlers(CallbackInfoReturnable<ResourceHandler<ItemResource>> cir) {
        if (automationInput instanceof PEItemStacksHandler && automationOutput instanceof PEItemStacksHandler) return;
        automationJoined = new PECombinedItemStacks(automationInput, automationOutput);
        cir.setReturnValue(automationJoined);
    }
}
