package dev.createemc.crate;

import dev.createemc.CreateEmc;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

// A zero minimum requests a fixed addition. The sample always comes from the server's ghost slot.
public record StockPayload(int containerId, int selection, int minimum, int goal, boolean submit) implements CustomPacketPayload {
    public static final Type<StockPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "stock"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StockPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, StockPayload::containerId,
            ByteBufCodecs.VAR_INT, StockPayload::selection,
            ByteBufCodecs.VAR_INT, StockPayload::minimum,
            ByteBufCodecs.VAR_INT, StockPayload::goal,
            ByteBufCodecs.BOOL, StockPayload::submit, StockPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
