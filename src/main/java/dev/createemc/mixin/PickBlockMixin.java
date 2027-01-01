package dev.createemc.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.createemc.backpack.Building;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class PickBlockMixin {
    @Shadow public ServerPlayer player;

    // The server has checked reach and resolved the block. Vanilla still selects and syncs the slot.
    @WrapOperation(method = "handlePickItemFromBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;tryPickItem(Lnet/minecraft/world/item/ItemStack;)V"))
    private void createEmc$pick(ServerGamePacketListenerImpl listener, ItemStack sample, Operation<Void> original,
                                ServerboundPickItemFromBlockPacket packet) {
        if (!player.level().getBlockState(packet.pos()).hasBlockEntity()) Building.pick(player, sample);
        original.call(listener, sample);
    }
}
