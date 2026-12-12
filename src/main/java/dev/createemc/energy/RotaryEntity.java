package dev.createemc.energy;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import dev.createemc.CreateEmc;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.state.BlockState;

import static dev.createemc.energy.EnergyStore.*;

public final class RotaryEntity extends GeneratingKineticBlockEntity implements Device {
    final boolean motor;
    private final EnergyStore energy = new EnergyStore(this, 1);
    int rpm = 64;
    private int generated;
    long work;

    public RotaryEntity(BlockPos pos, BlockState state) {
        super(CreateEmc.ROTARY_ENTITY.get(), pos, state);
        motor = state.is(CreateEmc.MOTOR.get());
    }

    @Override public EnergyStore store() { return energy; }
    @Override public boolean exports() { return !motor; }
    @Override public float getGeneratedSpeed() { return generated; }

    long rating() {
        return motor ? generated * 256_000L : Math.round(Math.abs(getTheoreticalSpeed()) * 64_000d);
    }

    float capacityFor(long available) {
        return lastCapacityProvided = generated == 0 ? 0 : (float) Math.min(available, rating()) / (1000 * generated);
    }

    @Override public float calculateAddedStressCapacity() {
        return generated == 0 ? 0 : capacityFor(energy.available(false));
    }

    @Override public float calculateStressApplied() {
        float speed = Math.abs(getTheoreticalSpeed());
        return lastStressApplied = motor || speed == 0 ? 0 : work / (1000f * speed);
    }

    @Override public void tick() {
        super.tick();
        if (level.isClientSide || isRemoved()) return;
        int next = motor && energy.available(false) > 0 ? rpm : 0;
        if (generated != next || (next > 0 && !hasNetwork())) {
            generated = next;
            updateGeneratedRotation();
        }
        if (hasNetwork()) NetworkSettlement.schedule(this);
        else {
            work = 0;
            energy.status = motor && next == 0 ? energy.blocked(false) : Status.STOPPED;
        }
    }

    @Override public void saveDevice(CompoundTag tag, HolderLookup.Provider registries) {
        energy.save(tag, registries);
        tag.putInt("RPM", rpm);
    }

    @Override protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        saveDevice(tag, registries);
        tag.putInt("Generated", generated);
    }

    @Override protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        energy.load(tag, registries);
        rpm = tag.contains("RPM") ? Math.clamp(tag.getInt("RPM"), 1, 256) : 64;
        generated = motor ? Math.clamp(tag.getInt("Generated"), 0, 256) : 0;
    }
}
