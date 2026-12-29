package dev.createemc.mixin;

import dev.createemc.energy.EnergyStore;
import dev.createemc.tech.Prices;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.block_entity.IEmcStorage.EmcAction;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import moze_intel.projecte.gameObjs.items.KleinStar;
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
        if (EnergyStore.invalidStarCharge(stack)) cir.setReturnValue(false);
        else if (prices.changed(ItemInfo.fromStack(stack)) || stack.getItem() instanceof dev.createemc.backpack.EnergyBackpack)
            cir.setReturnValue(prices.stack(stack) > 0 && (!((Object)this instanceof SlotUnlearn)
                    || !((SlotUnlearn)(Object)this).hasItem()));
    }

    @Redirect(method = "set", require = 0, at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;hasValue(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean learnItem(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).stack(stack) > 0; }

    // Only SlotInput charges holders. Preserve the fraction already stored by a device.
    @ModifyArg(method = "set", index = 1, require = 0, at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/capabilities/item/IItemEmcHolder;insertEmc(Lnet/minecraft/world/item/ItemStack;JLmoze_intel/projecte/api/capabilities/block_entity/IEmcStorage$EmcAction;)J"))
    private long limitCharge(ItemStack stack, long amount, EmcAction action) {
        return stack.getItem() instanceof KleinStar ? Math.min(amount, EnergyStore.wholeChargeRoom(stack)) : amount;
    }
}
