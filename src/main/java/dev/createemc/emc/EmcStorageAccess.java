package dev.createemc.emc;

import net.neoforged.neoforge.transfer.transaction.TransactionContext;

public interface EmcStorageAccess {
    long createEmc$takeFromBuffer(long amount, TransactionContext transaction);
}
