package dev.createemc.crate;

import dev.createemc.CreateEmc;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record SetTargetPayload(int containerId, int selection, ResourceLocation itemId) implements CustomPacketPayload {
    public static final Type<SetTargetPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CreateEmc.ID, "set_target"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetTargetPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SetTargetPayload::containerId,
            ByteBufCodecs.VAR_INT, SetTargetPayload::selection,
            ResourceLocation.STREAM_CODEC, SetTargetPayload::itemId, SetTargetPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
