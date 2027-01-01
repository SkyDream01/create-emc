package dev.createemc.crate;

import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.CreateEmc;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class CrateBlock extends BaseEntityBlock {
    // Match the model so recessed panels do not hide the exposed faces of adjacent blocks.
    private static final VoxelShape OCCLUSION_SHAPE = Shapes.or(
            box(0, 0, 0, 16, 3, 16),
            box(1, 3, 1, 15, 13, 15),
            box(0, 3, 0, 2, 13, 2),
            box(14, 3, 0, 16, 13, 2),
            box(0, 3, 14, 2, 13, 16),
            box(14, 3, 14, 16, 13, 16),
            box(0, 13, 0, 16, 15, 16),
            box(0, 15, 0, 16, 16, 4),
            box(0, 15, 12, 16, 16, 16),
            box(0, 15, 4, 4, 16, 12),
            box(12, 15, 4, 16, 16, 12));

    public CrateBlock(Properties properties) { super(properties); }

    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override protected VoxelShape getOcclusionShape(BlockState state) {
        return OCCLUSION_SHAPE;
    }

    @Override protected int getLightDampening(BlockState state) { return 15; }

    @Override public BlockEntity newBlockEntity(BlockPos position, BlockState state) {
        return new CrateEntity(position, state);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, CreateEmc.CRATE_ENTITY.get(), CrateEntity::tick);
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        if (!level.isClientSide() && placer instanceof Player player && level.getBlockEntity(pos) instanceof CrateEntity crate) {
            crate.claim(player);
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof CrateEntity crate && player instanceof ServerPlayer serverPlayer) {
            if (crate.canUse(player)) {
                crate.claim(player);
                ItemStack sample = player.getMainHandItem();
                if (hitsMark(pos, hit) && (!sample.isEmpty() || !crate.supplyTarget().isEmpty())) {
                    player.sendOverlayMessage(setSupply(crate, sample));
                } else {
                    serverPlayer.openMenu(crate);
                }
            } else {
                player.sendOverlayMessage(Component.translatable("create_emc.crate.owner_only"));
            }
        }
        return InteractionResult.SUCCESS;
    }

    private static boolean hitsMark(BlockPos pos, BlockHitResult hit) {
        var point = hit.getLocation();
        return hit.getDirection() == Direction.UP
                && Math.abs(point.x - pos.getX() - .5) <= .25
                && Math.abs(point.z - pos.getZ() - .5) <= .25;
    }

    static Component setSupply(CrateEntity crate, ItemStack sample) {
        if (!crate.setSupplyTarget(sample)) return Component.translatable(
                crate.prices().exchangeBlocked(ItemInfo.fromStack(sample))
                        ? "create_emc.planner.exchange_blocked" : "create_emc.crate.mark_invalid");
        if (sample.isEmpty()) return Component.translatable("create_emc.crate.mark_clear");
        if (crate.linked()) return Component.translatable("create_emc.crate.linked_help");
        boolean learned = crate.learning().test(ItemInfo.fromStack(sample));
        return Component.translatable(learned ? "create_emc.crate.mark_set" : "create_emc.crate.mark_unlearned",
                sample.getHoverName());
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder loot) {
        List<ItemStack> drops = super.getDrops(state, loot);
        if (loot.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof CrateEntity crate) {
            var data = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, loot.getLevel().registryAccess());
            crate.saveBalances(data);
            if (data.isEmpty()) return drops;
            for (ItemStack stack : drops) {
                if (!stack.is(CreateEmc.CRATE_ITEM.get())) continue;
                BlockItem.setBlockEntityData(stack, CreateEmc.CRATE_ENTITY.get(), data);
            }
        }
        return drops;
    }
}
