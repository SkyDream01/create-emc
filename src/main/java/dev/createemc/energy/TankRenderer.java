package dev.createemc.energy;

import com.mojang.blaze3d.vertex.PoseStack;
import net.createmod.catnip.platform.NeoForgeCatnipServices;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;

final class TankRenderer implements BlockEntityRenderer<TankEntity> {
    @Override public void render(TankEntity tank, float partialTick, PoseStack pose, MultiBufferSource buffers,
                                 int light, int overlay) {
        var fluid = tank.getFluidInTank(0);
        if (fluid.isEmpty()) return;
        float bottom = 2 / 16f, top = 14 / 16f;
        float height = (top - bottom) * Math.min(1f, (float) fluid.getAmount() / TankEntity.CAPACITY);
        if (fluid.getFluid().getFluidType().isLighterThanAir()) bottom = top - height;
        else top = bottom + height;
        NeoForgeCatnipServices.FLUID_RENDERER.renderFluidBox(fluid,
                1.25f / 16, bottom, 1.25f / 16, 14.75f / 16, top, 14.75f / 16,
                buffers, pose, light, false, true);
    }
}
