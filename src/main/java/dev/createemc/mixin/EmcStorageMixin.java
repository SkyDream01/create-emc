package dev.createemc.mixin;

import com.yaskulsky.equivox.api.block_entity.BaseEmcBlockEntity;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import dev.createemc.emc.EmcStorageAccess;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = BaseEmcBlockEntity.class, remap = false)
public abstract class EmcStorageMixin implements EmcStorageAccess {
    @Shadow private long currentEMC;
    @Shadow protected abstract long forceExtractEmc(long amount, EmcAction action);

    @Unique private SnapshotJournal<Long> createEmc$journal;

    @Override
    public long createEmc$takeFromBuffer(long amount, TransactionContext transaction) {
        if (transaction == null) return forceExtractEmc(amount, EmcAction.SIMULATE);
        if (createEmc$journal == null) {
            createEmc$journal = new SnapshotJournal<>() {
                @Override protected Long createSnapshot() { return currentEMC; }
                @Override protected void revertToSnapshot(Long snapshot) { currentEMC = snapshot; }
            };
        }
        createEmc$journal.updateSnapshots(transaction);
        return forceExtractEmc(amount, EmcAction.EXECUTE);
    }
}
