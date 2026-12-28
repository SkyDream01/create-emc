package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.TransmutationContainer;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = TransmutationContainer.class, remap = false)
public abstract class TableMixin {
    @Shadow @Final public TransmutationInventory transmutationInventory;

    @Inject(method = "quickMoveStack", at = @At("HEAD"), cancellable = true)
    private void shiftLearn(Player player, int slot, CallbackInfoReturnable<ItemStack> cir) {
        TransmutationContainer menu = (TransmutationContainer)(Object)this;
        if (slot <= 26 || slot >= menu.slots.size()) return;
        var source = menu.getSlot(slot);
        ItemStack stack = source.getItem();
        if (stack.isEmpty() || !source.mayPickup(player)) return;
        if (stack.getItem() instanceof TechBook book) {
            if (player instanceof ServerPlayer sp && TechnologyData.learn(sp, book.tech)) source.remove(1);
            cir.setReturnValue(ItemStack.EMPTY);
        } else if (Prices.of(player).changed(ItemInfo.fromStack(stack))) {
            // ProjectE multiplies the capped unit payout by the actual stack size.
            if (Prices.of(player).sell(stack) > 0) return;
            if (player instanceof ServerPlayer && Prices.of(player).stack(stack) > 0
                    && !transmutationInventory.provider.hasKnowledge(stack)) {
                transmutationInventory.handleKnowledge(stack);
                if (transmutationInventory.provider.hasKnowledge(stack)) source.remove(1);
            }
            cir.setReturnValue(ItemStack.EMPTY);
        }
    }

    @Redirect(method = "quickMoveStack", at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getSellValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long sale(IEMCProxy proxy, ItemStack stack) {
        return Prices.of(transmutationInventory.player).sell(stack);
    }

    @Redirect(method = "quickMoveStack", at = @At(value = "INVOKE", target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long quote(IEMCProxy proxy, ItemStack stack) {
        // Shift-buy bypasses SlotOutput.remove and can see a stale displayed stack.
        if (!transmutationInventory.provider.hasKnowledge(stack)) return 0;
        return Prices.of(transmutationInventory.player).stack(stack);
    }
}
