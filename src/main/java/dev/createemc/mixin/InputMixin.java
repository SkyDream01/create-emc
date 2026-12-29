package dev.createemc.mixin;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.api.capabilities.item.IItemEmcHolder;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import com.yaskulsky.equivox.gameObjs.container.slots.transmutation.*;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import dev.createemc.energy.EnergyStore;
import dev.createemc.tech.Prices;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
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

    @Redirect(method = "setStackCopy", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;hasValue(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean learnItem(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).stack(stack) > 0; }

    // Only SlotInput charges holders. Preserve the fraction already stored by a device.
    @Redirect(method = "setStackCopy", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/yaskulsky/equivox/api/capabilities/item/IItemEmcHolder;insertEmc(Lnet/minecraft/world/item/ItemStack;JLcom/yaskulsky/equivox/api/capabilities/block_entity/IEmcStorage$EmcAction;)J"))
    private long charge(IItemEmcHolder holder, ItemStack stack, long amount, EmcAction action) {
        if (stack.getItem() instanceof KleinStar) amount = Math.min(amount, EnergyStore.wholeChargeRoom(stack));
        long inserted = holder.insertEmc(stack, amount, action);
        // Equivox copied the original stack into its resource handler before charging.
        // Write back the charged components before it syncs the slot and debits the wallet.
        if (inserted > 0 && action == EmcAction.EXECUTE)
            inv.set(((SlotInput)(Object)this).getSlotIndex(), ItemResource.of(stack), stack.getCount());
        return inserted;
    }
}
