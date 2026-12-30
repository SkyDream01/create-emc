package dev.createemc.energy;

import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.motor.KineticScrollValueBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import dev.createemc.CreateEmc;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.Tags;

import static dev.createemc.energy.EnergyStore.*;

public final class RotaryEntity extends GeneratingKineticBlockEntity implements Device {
    private static final int DEFAULT_RPM = 64;
    // Keep balances in EnergyStore units. 2,048 SU for one tick converts to 3 EMC.
    static final long UNITS_PER_SU = 3 * UNIT / 2048;

    private static final int MAX_RPM = 256;
    static final int TICKS_PER_SECOND = 20;
    // One fully supplied steam engine at normal heat with Create's default settings.
    private static final int STEAM_ENGINE_SU = 16_384;

    static double capacitySu(boolean motor, double rpm) {
        int engines = motor ? 24 : 36;
        return engines * STEAM_ENGINE_SU * Math.min(Math.abs(rpm), MAX_RPM) / MAX_RPM;
    }

    final boolean motor;
    private final EnergyStore energy = new EnergyStore(this, 1);
    KineticScrollValueBehaviour speedSetting;
    private int generated;
    long work;

    public RotaryEntity(BlockPos pos, BlockState state) {
        super(CreateEmc.ROTARY_ENTITY.get(), pos, state);
        motor = state.is(CreateEmc.MOTOR.get());
    }

    @Override public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        super.addBehaviours(behaviours);
        // SmartBlockEntity calls this before our constructor initializes motor.
        if (!getBlockState().is(CreateEmc.MOTOR.get())) return;
        speedSetting = new KineticScrollValueBehaviour(
                Component.translatable("create.kinetics.creative_motor.rotation_speed"), this,
                new ValueBoxTransform.Sided() {
                    @Override protected Vec3 getSouthLocation() { return new Vec3(.5, .5, 1); }
                    @Override protected boolean isSideActive(BlockState state, Direction side) {
                        return side.getAxis() != state.getValue(DeviceBlock.FACING).getAxis();
                    }
                }) {
            @Override public boolean bypassesInput(ItemStack held) {
                return held.is(Tags.Items.TOOLS_WRENCH) || super.bypassesInput(held);
            }
        };
        speedSetting.between(-MAX_RPM, MAX_RPM);
        speedSetting.value = DEFAULT_RPM;
        behaviours.add(speedSetting);
    }

    int rpm() { return speedSetting.getValue(); }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof net.minecraft.server.level.ServerLevel server)
            net.minecraft.world.Containers.dropContents(server, pos, energy.slots);
    }

    @Override public EnergyStore store() { return energy; }
    @Override public boolean exports() { return !motor; }
    @Override public float getGeneratedSpeed() { return generated; }

    long rating() {
        return Math.round(capacitySu(motor, motor ? generated : getTheoreticalSpeed()) * UNITS_PER_SU);
    }

    float capacityFor(long available) {
        return lastCapacityProvided = generated == 0 ? 0 : (float) Math.min(available, rating()) / (UNITS_PER_SU * Math.abs(generated));
    }

    @Override public float calculateAddedStressCapacity() {
        return generated == 0 ? 0 : capacityFor(energy.available(false));
    }

    @Override public float calculateStressApplied() {
        float speed = Math.abs(getTheoreticalSpeed());
        return lastStressApplied = motor || speed == 0 ? 0 : work / (UNITS_PER_SU * speed);
    }

    @Override public void tick() {
        super.tick();
        if (level.isClientSide() || isRemoved()) return;
        int next = motor && energy.available(false) > 0 ? (int) convertToDirection(
                rpm(), getBlockState().getValue(DeviceBlock.FACING)) : 0;
        if (generated != next || (next != 0 && !hasNetwork())) {
            generated = next;
            updateGeneratedRotation();
        }
        if (hasNetwork()) NetworkSettlement.schedule(this);
        else {
            work = 0;
            energy.status = motor && next == 0 ? energy.blocked(false) : Status.STOPPED;
        }
    }

    @Override public void saveDrop(net.minecraft.world.level.storage.ValueOutput tag) {
        if (motor && rpm() != DEFAULT_RPM) tag.putInt("ScrollValue", rpm());
    }

    @Override public void saveDevice(net.minecraft.world.level.storage.ValueOutput tag) {
        energy.save(tag);
        if (motor) tag.putInt("ScrollValue", rpm());
    }

    @Override protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, registries);
        saveDevice(output);
        tag.merge(output.buildResult());
        tag.putInt("Generated", generated);
    }

    @Override protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        energy.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, registries, tag));
        if (motor) {
            // Legacy RPM was world-axis speed. Create expresses speed relative to the shaft face.
            int setting = speedSetting.value;
            if (!tag.contains("ScrollValue") && tag.contains("RPM"))
                setting = (int) convertToDirection(tag.getIntOr("RPM", DEFAULT_RPM), getBlockState().getValue(DeviceBlock.FACING));
            speedSetting.value = setting == 0 ? DEFAULT_RPM : Math.clamp(setting, -MAX_RPM, MAX_RPM);
            generated = Math.clamp(tag.getIntOr("Generated", 0), -MAX_RPM, MAX_RPM);
        }
    }
}
