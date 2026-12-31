package dev.createemc.energy;

import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.neoforged.neoforge.common.Tags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import java.util.List;
import net.createmod.catnip.math.VoxelShaper;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class DeviceBlock extends DirectionalKineticBlock implements EntityBlock {
    // VoxelShaper pitches before yawing. Start shaft-up so vertical facings keep the back plate opposite the shaft.
    private static final VoxelShaper ROTARY = VoxelShaper.forDirectional(Shapes.or(
            box(0, 0, 0, 16, 12, 16), box(2, 12, 2, 14, 13, 14),
            box(4, 13, 4, 12, 14, 12), box(6, 14, 6, 10, 16, 10)), Direction.UP);
    // Only the two end plates span the casing. Keep neighbouring faces visible behind
    // the inset gauges, cooling fins and rotating half shaft.
    private static final VoxelShaper ROTARY_OCCLUSION = VoxelShaper.forDirectional(Shapes.or(
            box(0, 0, 0, 16, 2, 16), box(1, 2, 1, 15, 10, 15), box(0, 10, 0, 16, 12, 16)), Direction.UP);
    private final boolean tank;

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return tank ? Shapes.block() : ROTARY.get(state.getValue(FACING));
    }

    @Override protected VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return tank ? Shapes.block() : ROTARY_OCCLUSION.get(state.getValue(FACING));
    }

    public DeviceBlock(Properties properties, boolean tank) {
        super(tank ? properties.noOcclusion() : properties);
        this.tank = tank;
    }

    @Override public Direction.Axis getRotationAxis(BlockState state) { return state.getValue(FACING).getAxis(); }

    @Override public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction side) {
        return !tank && state.getValue(FACING) == side;
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return tank ? new TankEntity(pos, state) : new RotaryEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return (world, pos, current, entity) -> {
            if (entity instanceof RotaryEntity rotary) rotary.tick();
            else if (!world.isClientSide && entity instanceof TankEntity fluid) fluid.tick();
        };
    }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                         Player player, InteractionHand hand, BlockHitResult hit) {
        // Let the wrench run Create's normal rotation and kinetic network update.
        if (!tank && stack.is(Tags.Items.TOOLS_WRENCH)) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override protected boolean areStatesKineticallyEquivalent(BlockState before, BlockState after) {
        // A half shaft also changes neighbours when flipped along the same axis.
        return super.areStatesKineticallyEquivalent(before, after)
                && (tank || before.getValue(FACING) == after.getValue(FACING));
    }

    @Override public BlockState getRotatedBlockState(BlockState state, Direction face) {
        Direction shaft = state.getValue(FACING);
        if (!tank && shaft.getAxis() == face.getAxis()) return state.setValue(FACING, shaft.getOpposite());
        return super.getRotatedBlockState(state, face);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof Device device)
            player.openMenu(device, buffer -> buffer.writeEnum(DeviceMenu.kind(device)));
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder loot) {
        var drops = super.getDrops(state, loot);
        var entity = loot.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        if (entity instanceof Device device) {
            CompoundTag data = new CompoundTag();
            device.saveDrop(data, loot.getLevel().registryAccess());
            if (data.isEmpty()) return drops;
            for (var drop : drops)
                if (drop.is(asItem())) BlockItem.setBlockEntityData(drop, entity.getType(), data);
        }
        return drops;
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !next.is(this) && level.getBlockEntity(pos) instanceof Device device)
            net.minecraft.world.Containers.dropContents(level, pos, device.store().slots);
        super.onRemove(state, level, pos, next, moving);
    }
}
