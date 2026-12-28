package dev.createemc.energy;

import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Rules;
import java.util.List;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.utils.EMCHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

import static dev.createemc.energy.EnergyStore.*;

public final class TankEntity extends BlockEntity implements Device, IFluidHandler, IHaveGoggleInformation {
    static final int CAPACITY = 8000;
    private final EnergyStore energy = new EnergyStore(this, 2);
    private boolean recycling;
    private FluidStack buffer = FluidStack.EMPTY;
    private FluidStack lastSent = FluidStack.EMPTY;
    private FluidStack lastInput = FluidStack.EMPTY;
    private int inputTicks;
    private Status failure;

    public TankEntity(BlockPos pos, BlockState state) {
        super(CreateEmc.TANK_ENTITY.get(), pos, state);
    }

    @Override public EnergyStore store() { return energy; }
    @Override public boolean exports() { return recycling; }
    FluidStack displayFluid() { return recycling ? lastInput : buffer; }

    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        return containedFluidTooltip(tooltip, sneaking, this);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        if (!buffer.isEmpty()) tag.put("Fluid", buffer.save(registries));
        tag.putBoolean("Recycle", recycling);
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    static FluidStack sample(ItemStack item) {
        return item.isEmpty() ? FluidStack.EMPTY :
                FluidUtil.getFluidContained(item.copyWithCount(1)).orElse(FluidStack.EMPTY);
    }

    // Clamp before multiplying. A single mB above storage capacity cannot be traded.
    private long perMb(FluidStack fluid, boolean sell) {
        if (fluid.isEmpty()) return -1;
        long price = Rules.fluidPrice(fluid.getFluid());
        if (price < 0) return -1;
        if (sell && price > 0) {
            price = Math.min(price, EMCHelper.getEmcSellValue(price));
            // Draining a discounted bucket leaves its empty shell with the player.
            var bucket = fluid.getFluid().getBucket();
            var prices = Prices.singleplayer(level);
            if (prices != null && bucket != null && bucket != Items.AIR) {
                var full = ItemInfo.fromItem(bucket);
                long empty = prices.value(ItemInfo.fromItem(Items.BUCKET));
                if (empty > 0 && prices.value(full) > 0)
                    price = Math.min(price, Math.max(0, prices.value(full) - empty));
            }
        }
        return Math.min(Long.MAX_VALUE / (UNIT / 1000), price) * (UNIT / 1000);
    }

    private long refund() {
        if (buffer.isEmpty()) return 0;
        long price = perMb(buffer, true);
        if (price < 0) failure = Status.UNKNOWN_RESIDUE;
        else if (price > energy.available(true) / buffer.getAmount())
            failure = energy.ports(true).isEmpty() ? Status.NO_TARGET : Status.NO_SPACE;
        else return price * buffer.getAmount();
        energy.status = failure;
        return -1;
    }

    boolean mayChangeSample() { return recycling || refund() >= 0; }

    boolean settleBuffer() {
        long amount = refund();
        if (amount < 0) return false;
        energy.change(amount);
        buffer = FluidStack.EMPTY;
        failure = null;
        setChanged();
        return true;
    }

    boolean toggle() {
        if (!settleBuffer()) return false;
        recycling = !recycling;
        inputTicks = 0;
        lastInput = FluidStack.EMPTY;
        energy.status = Status.IDLE;
        return true;
    }

    void tick() {
        processFluid();
        // Coalesce pipe operations and automatic refills into one visible level per tick.
        if (lastSent.getAmount() != buffer.getAmount() || !FluidStack.isSameFluidSameComponents(lastSent, buffer)) {
            lastSent = buffer.copy();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private void processFluid() {
        if (recycling) {
            if (inputTicks > 0 && --inputTicks == 0) lastInput = FluidStack.EMPTY;
            energy.status = energy.available(true) == 0 ? energy.blocked(true) : inputTicks > 0 ? Status.RECEIVING : Status.WAITING;
        } else if (failure != null) {
            energy.status = failure;
        } else if (buffer.getAmount() == CAPACITY) {
            energy.status = Status.BUFFER_FULL;
        } else {
            FluidStack target = sample(energy.slots.getItem(1));
            if (target.isEmpty()) {
                energy.status = Status.NO_SAMPLE;
                return;
            }
            if (!buffer.isEmpty() && !FluidStack.isSameFluidSameComponents(buffer, target) && !settleBuffer()) return;
            long cost = perMb(target, false);
            if (cost < 0) {
                energy.status = Status.UNPRICED;
                return;
            }
            int space = CAPACITY - buffer.getAmount();
            int amount = cost == 0 ? space : (int) Math.min(space, energy.available(false) / cost);
            energy.status = amount == 0 ? energy.blocked(false) : Status.GENERATING;
            if (amount > 0) {
                buffer = target.copyWithAmount(buffer.getAmount() + amount);
                energy.change(-cost * amount);
                setChanged();
            }
        }
    }

    @Override public int getTanks() { return 1; }
    @Override public FluidStack getFluidInTank(int tank) {
        return tank == 0 && !isRemoved() ? buffer.copy() : FluidStack.EMPTY;
    }
    @Override public int getTankCapacity(int tank) { return tank == 0 && !isRemoved() ? CAPACITY : 0; }
    @Override public boolean isFluidValid(int tank, FluidStack stack) {
        return tank == 0 && !isRemoved() && recycling && perMb(stack, true) > 0;
    }

    @Override public int fill(FluidStack resource, FluidAction action) {
        if (isRemoved() || !recycling || resource.isEmpty()) return 0;
        long price = perMb(resource, true);
        if (price <= 0) return 0;
        int amount = (int) Math.min(resource.getAmount(), energy.available(true) / price);
        if (amount > 0 && action.execute()) {
            energy.change(price * amount);
            lastInput = resource.copyWithAmount(amount);
            inputTicks = 20;
            energy.status = Status.RECEIVING;
        }
        return amount;
    }

    @Override public FluidStack drain(FluidStack resource, FluidAction action) {
        return FluidStack.isSameFluidSameComponents(resource, buffer)
                ? drain(resource.getAmount(), action) : FluidStack.EMPTY;
    }

    @Override public FluidStack drain(int limit, FluidAction action) {
        if (isRemoved() || recycling || limit <= 0 || buffer.isEmpty()) return FluidStack.EMPTY;
        var result = buffer.copyWithAmount(Math.min(limit, buffer.getAmount()));
        if (action.execute()) {
            buffer.shrink(result.getAmount());
            if (buffer.isEmpty()) failure = null;
            setChanged();
        }
        return result;
    }

    @Override public void saveDrop(CompoundTag tag, HolderLookup.Provider registries) {
        if (recycling) tag.putBoolean("Recycle", true);
        if (!buffer.isEmpty()) tag.put("Fluid", buffer.save(registries));
    }

    @Override public void saveDevice(CompoundTag tag, HolderLookup.Provider registries) {
        energy.save(tag, registries);
        saveDrop(tag, registries);
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        saveDevice(tag, registries);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        energy.load(tag, registries);
        recycling = tag.getBoolean("Recycle");
        buffer = FluidStack.parseOptional(registries, tag.getCompound("Fluid"));
        lastSent = buffer.copy();
        failure = null;
    }
}
