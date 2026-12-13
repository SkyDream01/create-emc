package dev.createemc.energy;

import com.simibubi.create.AllItems;
import com.simibubi.create.api.boiler.BoilerHeater;
import com.simibubi.create.api.registry.CreateDataMaps;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HeatLevel;
import com.simibubi.create.content.processing.recipe.HeatCondition;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.CreateEmc;
import dev.createemc.emc.Knowledge;
import dev.createemc.tech.*;
import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

import static com.simibubi.create.content.processing.burner.BlazeBurnerBlock.HEAT_LEVEL;
import static dev.createemc.energy.EnergyStore.Status.*;
import static dev.createemc.energy.EnergyStore.UNIT;

public final class HeaterEntity extends BlockEntity implements Device {
    enum Mode { OFF, AUTO, NORMAL, SUPER }
    private final EnergyStore energy = new EnergyStore(this, 1);
    private UUID operator;
    Mode mode = Mode.OFF;
    long rate;
    private long lastBasinTick = Long.MIN_VALUE;
    private long lastBoilerTick = Long.MIN_VALUE;
    private int boilerOutput;
    private int lastAvailability = -1;
    private int lastSkills = -1;

    public HeaterEntity(BlockPos pos, BlockState state) {
        super(CreateEmc.HEATER_ENTITY.get(), pos, state);
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof net.minecraft.server.level.ServerLevel server)
            net.minecraft.world.Containers.dropContents(server, pos, energy.slots);
    }

    @Override public EnergyStore store() { return energy; }
    @Override public boolean exports() { return false; }

    boolean unlocked(UUID player) {
        return player != null && level instanceof ServerLevel server
                && (TechnologyData.get(server).mask(player) & Tech.SUPERHEAT.bit()) != 0;
    }

    boolean select(UUID player, int button) {
        if (button < 0 || button >= Mode.values().length) return false;
        Mode next = Mode.values()[button];
        if (next == Mode.SUPER && !unlocked(player)) return false;
        operator = player;
        mode = next;
        lastAvailability = -1;
        stop(next == Mode.OFF ? STOPPED : IDLE);
        setChanged();
        return true;
    }

    @Override public void saveDevice(ValueOutput tag) {
        energy.save(tag);
        tag.putInt("Mode", mode.ordinal());
        tag.storeNullable("Operator", UUIDUtil.CODEC, operator);
    }

    @Override protected void saveAdditional(ValueOutput tag) {
        super.saveAdditional(tag);
        saveDevice(tag);
    }

    @Override protected void loadAdditional(ValueInput tag) {
        super.loadAdditional(tag);
        energy.load(tag);
        operator = tag.read("Operator", UUIDUtil.CODEC).orElse(null);
        int id = tag.getIntOr("Mode", 0);
        mode = operator != null && id >= 0 && id < Mode.values().length ? Mode.values()[id] : Mode.OFF;
    }

    private void output(HeatLevel heat, long cost, EnergyStore.Status status, int boiler) {
        energy.status = status;
        rate = cost;
        boolean changed = boilerOutput != boiler;
        boilerOutput = boiler;
        if (getBlockState().getValue(HEAT_LEVEL) != heat) {
            level.setBlock(worldPosition, getBlockState().setValue(HEAT_LEVEL, heat), 3);
            changed = true;
        }
        if (changed && level.getBlockEntity(worldPosition.above()) instanceof FluidTankBlockEntity tank) {
            var controller = tank.getControllerBE();
            if (controller != null) controller.boiler.needsHeatLevelUpdate = true;
        }
    }

    private void stop(EnergyStore.Status status) { output(HeatLevel.NONE, 0, status, 0); }

    private boolean pay(int heat, long cost, boolean boiler) {
        if (heat == 2 && !unlocked(operator)) { stop(LOCKED); return false; }
        if (cost <= 0) { stop(NO_FUEL_PRICE); return false; }
        if (energy.available(false) < cost) { stop(energy.blocked(false)); return false; }
        energy.change(-cost);
        output(heat == 2 ? HeatLevel.SEETHING : HeatLevel.KINDLED, cost,
                heat == 2 ? SUPERHEATING : HEATING, boiler ? heat : 0);
        return true;
    }

    long fuelRate(int heat) {
        var fuel = heat == 2 ? AllItems.BLAZE_CAKE.get() : Items.COAL;
        var item = ItemInfo.fromItem(fuel);
        long price = Knowledge.value(item);
        if (price <= 0) price = Prices.get((ServerLevel) level, operator).value(item);
        var holder = fuel.builtInRegistryHolder();
        var special = holder.getData(CreateDataMaps.SUPERHEATED_BLAZE_BURNER_FUELS);
        var regular = holder.getData(CreateDataMaps.REGULAR_BLAZE_BURNER_FUELS);
        int ticks = heat == 2 ? special == null ? 3200 : special.burnTime()
                : regular == null ? com.simibubi.create.foundation.item.CookingFuelHelper.burnDuration(level, worldPosition, fuel.getDefaultInstance()) : regular.burnTime();
        if (ticks <= 0 || price <= 0 || price > Long.MAX_VALUE / UNIT) return 0;
        return Math.max(1, Math.ceilDiv(price * UNIT, ticks));
    }

    private int basinDemand(HeatCondition condition) {
        if (mode == Mode.OFF || condition == HeatCondition.NONE) return 0;
        if (condition == HeatCondition.SUPERHEATED && mode == Mode.NORMAL) return 0;
        return mode == Mode.SUPER || condition == HeatCondition.SUPERHEATED ? 2 : 1;
    }

    // A recipe probe never changes the world or consumes energy. Commit requires
    // the operator to have paid for this very tick, including the last fraction.
    public HeatLevel basinHeat(HeatCondition condition, boolean simulate) {
        int heat = basinDemand(condition);
        if (heat == 0 || heat == 2 && !unlocked(operator)) return HeatLevel.NONE;
        if (!simulate) return lastBasinTick == level.getGameTime() ? getBlockState().getValue(HEAT_LEVEL) : HeatLevel.NONE;
        long cost = fuelRate(heat);
        if (cost <= 0 || energy.available(false) < cost) return HeatLevel.NONE;
        return heat == 2 ? HeatLevel.SEETHING : HeatLevel.KINDLED;
    }

    public boolean process(HeatCondition condition) {
        int heat = basinDemand(condition);
        if (heat == 0) return false;
        if (lastBasinTick == level.getGameTime()) return condition.testBlazeBurner(getBlockState().getValue(HEAT_LEVEL));
        if (!pay(heat, fuelRate(heat), false)) return false;
        lastBasinTick = level.getGameTime();
        return true;
    }

    private void checkBasin(BasinBlockEntity basin) {
        long now = level.getGameTime();
        if (lastBasinTick >= now - 1) return;
        if (rate != 0) stop(IDLE);
        int skills = TechnologyData.get((ServerLevel) level).mask(operator);
        if (lastAvailability != -1 && skills == lastSkills && now % 10 != 0) return;
        lastSkills = skills;
        int available = 0;
        if (basinHeat(HeatCondition.HEATED, true) != HeatLevel.NONE) available |= 1;
        if (basinHeat(HeatCondition.SUPERHEATED, true) != HeatLevel.NONE) available |= 2;
        if (available != lastAvailability) {
            lastAvailability = available;
            basin.notifyChangeOfContents();
        }
        if (available == 0) stop(mode == Mode.SUPER && !unlocked(operator) ? LOCKED
                : fuelRate(mode == Mode.SUPER ? 2 : 1) == 0 ? NO_FUEL_PRICE : energy.blocked(false));
        else if (mode == Mode.AUTO && (available & 2) == 0 && unlocked(operator) && fuelRate(2) == 0)
            stop(NO_FUEL_PRICE);
        else stop(IDLE);
    }

    void tick() {
        if (mode == Mode.OFF) { stop(STOPPED); return; }
        var above = worldPosition.above();
        var target = level.getBlockEntity(above);
        if (target instanceof BasinBlockEntity basin) {
            checkBasin(basin);
        } else if (target instanceof FluidTankBlockEntity tank) {
            var controller = tank.getControllerBE();
            if (controller == null || controller.getBlockPos().getY() != above.getY()) stop(IDLE);
            else if (lastBoilerTick != level.getGameTime()) settleBoiler(controller);
        } else if (level.isEmptyBlock(above) || net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(level.getBlockState(above).getBlock()).getNamespace().equals("minecraft")) stop(IDLE);
        else {
            int heat = mode == Mode.SUPER ? 2 : 1;
            pay(heat, fuelRate(heat), false);
        }
    }

    int boilerHeat() { return boilerOutput == 0 ? -1 : boilerOutput; }

    // Settle once per controller in stable footprint order. Manual heaters take
    // precedence. Later heaters see the remaining balance of any shared relay.
    private void settleBoiler(FluidTankBlockEntity tank) {
        var boiler = tank.boiler;
        int width = tank.getWidth();
        int limit = Math.min(boiler.attachedEngines, Math.min(boiler.getMaxHeatLevelForWaterSupply(),
                boiler.getMaxHeatLevelForBoilerSize(width * width * tank.getHeight())));
        int supplied = 0;
        var automatic = new ArrayList<HeaterEntity>();
        for (int x = 0; x < width; x++) for (int z = 0; z < width; z++) {
            var pos = tank.getBlockPos().offset(x, -1, z);
            if (!level.hasChunkAt(pos)) continue;
            if (level.getBlockEntity(pos) instanceof HeaterEntity heater) {
                if (heater.lastBoilerTick == level.getGameTime()) {
                    supplied += heater.boilerOutput;
                    continue;
                }
                heater.lastBoilerTick = level.getGameTime();
                if (heater.mode == Mode.AUTO) automatic.add(heater);
                else {
                    if (heater.mode == Mode.OFF) heater.stop(STOPPED);
                    else heater.runBoiler(heater.mode == Mode.SUPER ? 2 : 1);
                    supplied += heater.boilerOutput;
                }
            } else {
                // Match BoilerData's integer conversion for each individual source.
                supplied += Math.max(0, (int) BoilerHeater.findHeat(level, pos, level.getBlockState(pos)));
            }
        }
        int needed = Math.max(0, limit - supplied);
        for (var heater : automatic) {
            if (needed == 0) { heater.stop(IDLE); continue; }
            int heat = needed >= 2 && heater.unlocked(heater.operator)
                    && heater.energy.available(false) >= 32 * UNIT ? 2 : 1;
            heater.runBoiler(heat);
            needed -= heater.boilerOutput;
        }
    }

    private void runBoiler(int heat) { pay(heat, heat * 16 * UNIT, true); }
}
