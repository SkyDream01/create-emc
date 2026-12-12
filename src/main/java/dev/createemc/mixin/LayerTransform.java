package dev.createemc.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface LayerTransform {
    @Accessor("itemTransform") net.minecraft.client.resources.model.cuboid.ItemTransform createEmc$transform();
    @Accessor("localTransform") org.joml.Matrix4f createEmc$local();
}
