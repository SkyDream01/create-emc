package dev.createemc.energy;

import java.util.ArrayList;
import java.util.List;
import moze_intel.projecte.api.block_entity.BaseEmcBlockEntity;
import moze_intel.projecte.gameObjs.block_entities.CollectorMK1BlockEntity;
import moze_intel.projecte.gameObjs.block_entities.RelayMK1BlockEntity;
import moze_intel.projecte.gameObjs.items.KleinStar;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;

import static moze_intel.projecte.api.capabilities.block_entity.IEmcStorage.EmcAction.*;

/** The inventory and its live connections. Devices never own an EMC balance. */
public final class EnergyStore {
    static final long UNIT = 1_024_000L;
    private static final String FRACTION = "create_emc:remainder";
    enum Status {
        IDLE, EMPTY, FULL, OVERLOAD, STOPPED, RUNNING, NO_SAMPLE, UNPRICED, BUFFER_FULL,
        GENERATING, RECEIVING, NO_SPACE, UNKNOWN_RESIDUE, WAITING, NO_SOURCE, NO_TARGET, LOCKED, HEATING, SUPERHEATING
    }

    private final Device device;
    final SimpleContainer slots;
    Status status = Status.IDLE;

    EnergyStore(Device device, int size) {
        this.device = device;
        slots = new SimpleContainer(size);
        slots.addListener(container -> entity().setChanged());
    }

    BlockEntity entity() { return (BlockEntity) device; }
    boolean hasStar() { return slots.getItem(0).getItem() instanceof KleinStar; }
    long starBalance() { return hasStar() ? new Port(entity()).limit(false) : 0; }

    private static int starFraction(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        return Math.clamp(data.copyTag().getInt(FRACTION), 0, (int) UNIT - 1);
    }

    public static boolean invalidStarCharge(ItemStack stack) {
        if (!(stack.getItem() instanceof KleinStar star)) return false;
        long stored = star.getStoredEmc(stack);
        return stored < 0 || stored > star.getMaximumEmc(stack);
    }

    // A device may already have put a fraction of an EMC into the last unit of capacity.
    public static long wholeChargeRoom(ItemStack stack) {
        if (!(stack.getItem() instanceof KleinStar star) || invalidStarCharge(stack)) return 0;
        return Math.max(0, star.getNeededEmc(stack) - (starFraction(stack) == 0 ? 0 : 1));
    }

    // The sub-EMC part follows the actual holder, even when the star is removed.
    // For external ProjectE blocks the rounding remainder belongs to that block.
    record Port(BlockEntity owner) {
        private ItemStack star() { return ((Device) owner).store().slots.getItem(0); }

        private long fraction() {
            if (owner instanceof Device) return starFraction(star());
            return Math.clamp(owner.getPersistentData().getInt(FRACTION), 0, (int) UNIT - 1);
        }

        long limit(boolean deposit) {
            long whole;
            if (owner instanceof BaseEmcBlockEntity block) {
                whole = deposit ? block.insertEmc(Long.MAX_VALUE, SIMULATE) : block.extractEmc(Long.MAX_VALUE, SIMULATE);
            } else {
                var stack = star();
                if (invalidStarCharge(stack)) return 0;
                var holder = (KleinStar) stack.getItem();
                whole = deposit ? holder.getNeededEmc(stack) : holder.getStoredEmc(stack);
            }
            return Math.max(0, whole * UNIT + (deposit ? -fraction() : fraction()));
        }

        void apply(long delta) {
            if (delta == 0) return;
            long total = fraction() + delta;
            long whole = Math.floorDiv(total, UNIT);
            int rest = (int) Math.floorMod(total, UNIT);
            if (owner instanceof BaseEmcBlockEntity block) {
                if (whole > 0) block.insertEmc(whole, EXECUTE);
                if (whole < 0) block.extractEmc(-whole, EXECUTE);
                writeFraction(owner.getPersistentData(), rest);
            } else {
                var stack = star();
                var holder = (KleinStar) stack.getItem();
                if (whole > 0) holder.insertEmc(stack, whole, EXECUTE);
                if (whole < 0) holder.extractEmc(stack, -whole, EXECUTE);
                CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> writeFraction(tag, rest));
            }
            owner.setChanged();
        }

        private static void writeFraction(CompoundTag tag, int rest) {
            if (rest == 0) tag.remove(FRACTION);
            else tag.putInt(FRACTION, rest);
        }
    }

    List<Port> ports(boolean deposit) {
        if (hasStar()) return List.of(new Port(entity()));
        var result = new ArrayList<Port>();
        var level = entity().getLevel();
        for (Direction side : Direction.values()) {
            var pos = entity().getBlockPos().relative(side);
            if (!level.hasChunkAt(pos)) continue;
            var neighbor = level.getBlockEntity(pos);
            if (neighbor instanceof RelayMK1BlockEntity
                    || !deposit && neighbor instanceof CollectorMK1BlockEntity
                    || deposit && neighbor instanceof Device other && !other.exports() && other.store().hasStar())
                result.add(new Port(neighbor));
        }
        return result;
    }

    long available(boolean deposit) {
        long total = 0;
        for (var port : ports(deposit)) total += port.limit(deposit);
        return total;
    }

    Status blocked(boolean deposit) {
        if (ports(deposit).isEmpty()) return deposit ? Status.NO_TARGET : Status.NO_SOURCE;
        return deposit ? Status.FULL : Status.EMPTY;
    }

    // Called synchronously after the tank has checked the entire transaction.
    void change(long delta) {
        if (delta == 0) return;
        for (var port : ports(delta > 0)) {
            long amount = Math.min(Math.abs(delta), port.limit(delta > 0)) * Long.signum(delta);
            port.apply(amount);
            delta -= amount;
            if (delta == 0) return;
        }
    }

    void save(CompoundTag tag, HolderLookup.Provider registries) {
        ContainerHelper.saveAllItems(tag, slots.getItems(), registries);
    }

    void load(CompoundTag tag, HolderLookup.Provider registries) {
        slots.clearContent();
        ContainerHelper.loadAllItems(tag, slots.getItems(), registries);
    }
}
