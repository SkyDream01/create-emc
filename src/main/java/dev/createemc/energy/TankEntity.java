package dev.createemc.energy;

import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.fluid.IFluidHandler;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.utils.EMCHelper;
import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Rules;
import java.util.List;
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
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidUtil;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

import static dev.createemc.energy.EnergyStore.*;

public final class TankEntity extends BlockEntity implements Device, ResourceHandler<FluidResource>, IFluidHandler, IHaveGoggleInformation {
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

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof net.minecraft.server.level.ServerLevel server)
            net.minecraft.world.Containers.dropContents(server, pos, energy.slots);
    }

    @Override public EnergyStore store() { return energy; }
    @Override public boolean exports() { return recycling; }
    FluidStack displayFluid() { return recycling ? lastInput : buffer; }

    @Override public boolean addToGoggleTooltip(List<Component> tooltip, boolean sneaking) {
        return containedFluidTooltip(tooltip, sneaking, this);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        if (!buffer.isEmpty()) tag.store("Fluid", FluidStack.CODEC, buffer);
        tag.putBoolean("Recycle", recycling);
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    static FluidStack sample(ItemStack item) {
        return item.isEmpty() ? FluidStack.EMPTY :
                FluidUtil.getFirstStackContained(item.copyWithCount(1));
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

    // Pipe simulations and nested transfers must restore both the fluid and each affected EMC holder.
    private record Credit(Port port, long before) {}
    private record Snapshot(FluidStack fluid, FluidStack input, int ticks, Status status, Status failure,
                            List<Credit> credits) {}
    private final SnapshotJournal<Snapshot> journal = new SnapshotJournal<>() {
        @Override protected Snapshot createSnapshot() {
            var credits = recycling ? energy.ports(true).stream().map(p -> new Credit(p, p.limit(false))).toList()
                    : List.<Credit>of();
            return new Snapshot(buffer.copy(), lastInput, inputTicks, energy.status, failure, credits);
        }

        @Override protected void revertToSnapshot(Snapshot saved) {
            buffer = saved.fluid();
            lastInput = saved.input();
            inputTicks = saved.ticks();
            energy.status = saved.status();
            failure = saved.failure();
            for (var credit : saved.credits()) credit.port().apply(credit.before() - credit.port().limit(false));
        }
    };

    private boolean active(int slot) { return slot == 0 && !isRemoved(); }

    @Override public int size() { return 1; }
    @Override public FluidResource getResource(int slot) { return active(slot) ? FluidResource.of(buffer) : FluidResource.EMPTY; }
    @Override public long getAmountAsLong(int slot) { return active(slot) ? buffer.getAmount() : 0; }
    @Override public long getCapacityAsLong(int slot, FluidResource resource) { return getTankCapacity(slot); }
    @Override public boolean isValid(int slot, FluidResource resource) { return isFluidValid(slot, resource.toStack(1)); }

    @Override public int insert(int slot, FluidResource resource, int amount, TransactionContext tx) {
        if (!active(slot) || !recycling || amount <= 0 || resource.isEmpty()) return 0;
        journal.updateSnapshots(tx);
        return fill(resource.toStack(amount), FluidAction.EXECUTE);
    }

    @Override public int extract(int slot, FluidResource resource, int amount, TransactionContext tx) {
        if (!active(slot) || recycling || amount <= 0 || !resource.matches(buffer)) return 0;
        journal.updateSnapshots(tx);
        return drain(amount, FluidAction.EXECUTE).getAmount();
    }

    @Override public int getTanks() { return 1; }
    @Override public FluidStack getFluidInTank(int tank) { return active(tank) ? buffer.copy() : FluidStack.EMPTY; }
    @Override public int getTankCapacity(int tank) { return active(tank) ? CAPACITY : 0; }
    @Override public boolean isFluidValid(int tank, FluidStack stack) {
        return active(tank) && recycling && perMb(stack, true) > 0;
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

    @Override public void saveDevice(ValueOutput tag) {
        energy.save(tag);
        saveDrop(tag);
    }

    @Override public void saveDrop(ValueOutput tag) {
        if (recycling) tag.putBoolean("Recycle", true);
        if (!buffer.isEmpty()) tag.store("Fluid", FluidStack.CODEC, buffer);
    }

    @Override protected void saveAdditional(ValueOutput tag) {
        super.saveAdditional(tag);
        saveDevice(tag);
    }

    @Override protected void loadAdditional(ValueInput tag) {
        super.loadAdditional(tag);
        energy.load(tag);
        recycling = tag.getBooleanOr("Recycle", false);
        buffer = tag.read("Fluid", FluidStack.CODEC).orElse(FluidStack.EMPTY);
        lastSent = buffer.copy();
        failure = null;
    }
}
