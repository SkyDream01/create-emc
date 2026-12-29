package dev.createemc.energy;

import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;

public interface Device extends MenuProvider {
    EnergyStore store();
    boolean exports();
    void saveDevice(net.minecraft.world.level.storage.ValueOutput tag);

    // Only non-default settings and stored fluid belong on the item. Slots drop separately.
    default void saveDrop(net.minecraft.world.level.storage.ValueOutput tag) {}

    @Override default Component getDisplayName() {
        return ((BlockEntity) this).getBlockState().getBlock().getName();
    }

    @Override default DeviceMenu createMenu(int id, Inventory inventory, Player player) {
        return new DeviceMenu(id, inventory, this);
    }
}
