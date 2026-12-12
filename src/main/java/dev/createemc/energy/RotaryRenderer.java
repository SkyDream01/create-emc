package dev.createemc.energy;

import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.createmod.catnip.render.SuperByteBuffer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.level.block.state.BlockState;

final class RotaryRenderer extends KineticBlockEntityRenderer<RotaryEntity> {
    RotaryRenderer(BlockEntityRendererProvider.Context context) { super(context); }

    @Override protected SuperByteBuffer getRotatedModel(RotaryEntity entity, BlockState state) {
        return CachedBuffers.partialFacing(AllPartialModels.SHAFT_HALF, state);
    }
}
