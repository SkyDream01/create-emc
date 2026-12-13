package dev.createemc.energy;

import com.simibubi.create.api.boiler.BoilerHeater;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel;
import dev.createemc.CreateEmc;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

import static com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HEAT_LEVEL;

public final class HeaterBlock extends Block implements EntityBlock {
    public HeaterBlock() {
        super(Properties.ofFullCopy(Blocks.IRON_BLOCK).noOcclusion().lightLevel(state -> switch (state.getValue(HEAT_LEVEL)) {
            case KINDLED -> 12;
            case SEETHING -> 15;
            default -> 0;
        }));
        registerDefaultState(defaultBlockState().setValue(HEAT_LEVEL, HeatLevel.NONE));
    }

    public static void registerHeat() {
        BoilerHeater.REGISTRY.register(CreateEmc.HEATER.get(), (world, pos, state) ->
                world.getBlockEntity(pos) instanceof HeaterEntity heater ? heater.boilerHeat() : -1);
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HEAT_LEVEL);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new HeaterEntity(pos, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level world, BlockState state, BlockEntityType<T> type) {
        return world.isClientSide ? null : (level, pos, current, entity) -> ((HeaterEntity) entity).tick();
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level world, BlockPos pos, Player player, BlockHitResult hit) {
        if (!world.isClientSide && world.getBlockEntity(pos) instanceof HeaterEntity heater)
            player.openMenu(heater, buffer -> buffer.writeEnum(DeviceMenu.Kind.HEATER));
        return InteractionResult.sidedSuccess(world.isClientSide);
    }

    @Override protected void onRemove(BlockState state, Level world, BlockPos pos, BlockState next, boolean moving) {
        if (!world.isClientSide && !next.is(this) && world.getBlockEntity(pos) instanceof HeaterEntity heater)
            Containers.dropContents(world, pos, heater.store().slots);
        super.onRemove(state, world, pos, next, moving);
    }
}
