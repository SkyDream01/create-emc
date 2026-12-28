package dev.createemc.energy;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

public interface Device extends MenuProvider {
    EnergyStore store();
    boolean exports();
    void saveDevice(CompoundTag tag, HolderLookup.Provider registries);

    // Only non-default settings and stored fluid belong on the item. Slots drop separately.
    default void saveDrop(CompoundTag tag, HolderLookup.Provider registries) {}

    @Override default Component getDisplayName() {
        return ((BlockEntity) this).getBlockState().getBlock().getName();
    }

    @Override default DeviceMenu createMenu(int id, Inventory inventory, Player player) {
        return new DeviceMenu(id, inventory, this);
    }
}
