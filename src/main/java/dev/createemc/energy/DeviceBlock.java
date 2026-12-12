package dev.createemc.energy;

import com.simibubi.create.content.kinetics.base.DirectionalKineticBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionResult;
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

public final class DeviceBlock extends DirectionalKineticBlock implements EntityBlock {
    private final boolean tank;

    public DeviceBlock(Properties properties, boolean tank) {
        super(properties);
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
            device.saveDevice(data, entity.getLevel().registryAccess());
            data.remove("Items");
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
