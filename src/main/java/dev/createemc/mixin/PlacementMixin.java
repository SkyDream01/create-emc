package dev.createemc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createemc.backpack.Building;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerPlayerGameMode.class)
abstract class PlacementMixin {
    // Only the finite-material branch. useOn returns after NeoForge has accepted or rolled back placement.
    @WrapOperation(method = "useItemOn", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult createEmc$place(ItemStack held, UseOnContext context, Operation<InteractionResult> original) {
        if (context.getHand() != InteractionHand.MAIN_HAND || held.getCount() != 1
                || !(context.getPlayer() instanceof ServerPlayer player) || player.getMainHandItem() != held
                || context.getLevel() != player.level() || !Building.canRefill(player, held))
            return original.call(held, context);

        int slot = player.getInventory().getSelectedSlot();
        var sample = held.copy();
        var pos = new BlockPlaceContext(context).getClickedPos();
        var before = context.getLevel().getBlockState(pos);
        var result = original.call(held, context);
        if (result instanceof InteractionResult.Success success && success.heldItemTransformedTo() == null
                && held.isEmpty() && player.getInventory().getSelectedSlot() == slot) {
            var after = context.getLevel().getBlockState(pos);
            if (after != before && after.is(((BlockItem)sample.getItem()).getBlock())) {
                Building.refill(player, sample, slot);
                // A one-for-one refill looks unchanged to menu diffing, but the client predicted an empty hand.
                if (player.getInventory().getItem(slot).getCount() == 1)
                    player.connection.send(player.getInventory().createInventoryUpdatePacket(slot));
            }
        }
        return result;
    }
}
