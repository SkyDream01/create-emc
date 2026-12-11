package dev.createemc.crate;

import dev.createemc.CreateEmc;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

public record CraftingPreviewPayload(int containerId, int selection, Component summary, List<Material> materials)
        implements CustomPacketPayload {
    public static final Type<CraftingPreviewPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(CreateEmc.ID, "crafting_preview"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CraftingPreviewPayload> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, CraftingPreviewPayload::containerId,
            ByteBufCodecs.VAR_INT, CraftingPreviewPayload::selection,
            ComponentSerialization.STREAM_CODEC, CraftingPreviewPayload::summary,
            Material.CODEC.apply(ByteBufCodecs.list(4096)), CraftingPreviewPayload::materials,
            CraftingPreviewPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public record Material(ItemStack item, long count, Component status) {
        private static final StreamCodec<RegistryFriendlyByteBuf, Material> CODEC = StreamCodec.composite(
                ItemStack.STREAM_CODEC, Material::item,
                ByteBufCodecs.VAR_LONG, Material::count,
                ComponentSerialization.STREAM_CODEC, Material::status,
                Material::new);
    }
}
