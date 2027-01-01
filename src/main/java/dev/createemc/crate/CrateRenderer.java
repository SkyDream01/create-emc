package dev.createemc.crate;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;

final class CrateRenderer implements BlockEntityRenderer<CrateEntity, CrateRenderer.State> {
    private final ItemModelResolver items;

    CrateRenderer(BlockEntityRendererProvider.Context context) { items = context.itemModelResolver(); }

    static final class State extends BlockEntityRenderState {
        final ItemStackRenderState mark = new ItemStackRenderState();
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(CrateEntity crate, State state, float tick, Vec3 camera,
                                              ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(crate, state, tick, camera, overlay);
        items.updateForTopItem(state.mark, crate.supplyTarget(), ItemDisplayContext.GUI, crate.getLevel(), null, 0);
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.mark.isEmpty()) return;
        pose.pushPose();
        pose.translate(.5, 1.01, .5);
        pose.rotateDegrees(Axis.XP, -90);
        pose.scale(.44f, .44f, .04f);
        state.mark.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
        pose.popPose();
    }
}
