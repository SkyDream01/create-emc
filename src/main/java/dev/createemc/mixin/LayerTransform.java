package dev.createemc.mixin;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.LayerRenderState.class)
public interface LayerTransform {
    @Accessor("quads") ItemQuads createEmc$quads();
    @Accessor("itemTransform") net.minecraft.client.resources.model.cuboid.ItemTransform createEmc$transform();
    @Accessor("localTransform") org.joml.Matrix4f createEmc$local();
}
