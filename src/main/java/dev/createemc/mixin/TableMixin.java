package dev.createemc.mixin;

import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.TransmutationContainer;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import com.yaskulsky.equivox.gameObjs.container.slots.transmutation.*;
import dev.createemc.tech.*;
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
        } else if (Prices.of(player).handlesSale(stack)) {
            // Equivox multiplies the capped unit payout by the actual stack size.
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
            target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;getSellValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long sale(IEMCProxy proxy, ItemStack stack) {
        return Prices.of(transmutationInventory.player).sell(stack);
    }

    @Redirect(method = "quickMoveStack", at = @At(value = "INVOKE", target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;getValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long quote(IEMCProxy proxy, ItemStack stack) {
        // Shift-buy bypasses SlotOutput.remove and can see a stale displayed stack.
        if (!transmutationInventory.provider.hasKnowledge(stack)) return 0;
        return Prices.of(transmutationInventory.player).stack(stack);
    }
}
