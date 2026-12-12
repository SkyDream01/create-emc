package dev.createemc.energy;

import com.mojang.blaze3d.vertex.PoseStack;
import net.createmod.catnip.api.client.render.FluidRenderHelper;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;

final class TankRenderer implements BlockEntityRenderer<TankEntity, TankRenderer.State> {
    static final class State extends BlockEntityRenderState {
        FluidStack fluid = FluidStack.EMPTY;
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(TankEntity tank, State state, float tick, Vec3 camera,
                                             ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(tank, state, tick, camera, overlay);
        state.fluid = tank.getFluidInTank(0);
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        var fluid = state.fluid;
        if (fluid.isEmpty()) return;
        float bottom = 2 / 16f, top = 14 / 16f;
        float height = (top - bottom) * Math.min(1f, (float) fluid.getAmount() / TankEntity.CAPACITY);
        if (fluid.getFluid().getFluidType().isLighterThanAir()) bottom = top - height;
        else top = bottom + height;
        FluidRenderHelper.submitFluidBox(fluid.getFluid().defaultFluidState(),
                1.25f / 16, bottom, 1.25f / 16, 14.75f / 16, top, 14.75f / 16,
                collector.order(0), pose, state.lightCoords, false, true);
    }
}
