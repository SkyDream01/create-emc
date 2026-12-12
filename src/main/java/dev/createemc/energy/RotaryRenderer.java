package dev.createemc.energy;

import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

final class RotaryRenderer extends KineticBlockEntityRenderer<RotaryEntity> {
    RotaryRenderer(BlockEntityRendererProvider.Context context) { super(context); }

    @Override protected BlockState getRenderedBlockState(RotaryEntity entity) {
        return shaft(getRotationAxisOf(entity));
    }

    @Override protected void transformRotatingModel(RotaryEntity entity, com.mojang.blaze3d.vertex.PoseStack pose, float tick) {
        super.transformRotatingModel(entity, pose, tick);
        var face = entity.getBlockState().getValue(DeviceBlock.FACING);
        pose.translate(Math.max(0, face.getStepX()) * .5, Math.max(0, face.getStepY()) * .5, Math.max(0, face.getStepZ()) * .5);
        pose.scale(1 - Math.abs(face.getStepX()) * .5f, 1 - Math.abs(face.getStepY()) * .5f, 1 - Math.abs(face.getStepZ()) * .5f);
    }
}
