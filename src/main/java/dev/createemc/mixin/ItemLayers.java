package dev.createemc.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface ItemLayers {
    @Accessor("activeLayerCount") int createEmc$count();
    @Accessor("layers") ItemStackRenderState.LayerRenderState[] createEmc$layers();
}
