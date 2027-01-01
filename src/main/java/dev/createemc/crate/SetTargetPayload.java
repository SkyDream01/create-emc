package dev.createemc.crate;

import dev.createemc.CreateEmc;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SetTargetPayload(int containerId, int selection, boolean supply, Identifier itemId) implements CustomPacketPayload {
    public static final Type<SetTargetPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "set_target"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetTargetPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, SetTargetPayload::containerId,
            ByteBufCodecs.VAR_INT, SetTargetPayload::selection,
            ByteBufCodecs.BOOL, SetTargetPayload::supply,
            Identifier.STREAM_CODEC, SetTargetPayload::itemId, SetTargetPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
