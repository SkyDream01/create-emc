package dev.createemc.crate;

import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import moze_intel.projecte.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.emc.Knowledge;
import dev.createemc.energy.EnergyStore;
import dev.createemc.mixin.EmcStorageAccess;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.api.capabilities.block_entity.IEmcStorage;
import moze_intel.projecte.gameObjs.block_entities.CondenserBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

public final class CrateEntity extends BlockEntity implements MenuProvider, IEmcStorage {
    public static final int STORAGE = 54;
    public static final int STAR = STORAGE;
    public static final int MODULE = STAR + 1;
    public static final int TARGET = MODULE + 1;
    public static final int SLOTS = TARGET + 1;
    private static final int LEGACY_STORAGE = 27;

    private UUID owner;
    private ItemStack outputMark = ItemStack.EMPTY;
    private final Map<ItemInfo, BigFraction> balances = new HashMap<>();
    private long buffer;
    private boolean running;
    private int status;

    // Client-side menu prediction and the server must agree on shift-click destinations.
    static class CrateSlots extends ItemStackHandler {
        CrateSlots() { super(SLOTS); }

        @Override public int getSlotLimit(int slot) { return slot >= STORAGE ? 1 : 64; }

        @Override public boolean isItemValid(int slot, ItemStack stack) {
            return switch (slot) {
                case STAR -> stack.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY) != null;
                case MODULE -> stack.is(CreateEmc.MODULE.get());
                case TARGET -> false;
                default -> true;
            };
        }
    }

    private final ItemStackHandler slots = new CrateSlots() {
        @Override protected void onContentsChanged(int slot) {
            if (slot == TARGET || (slot == MODULE && !hasModule())) running = false;
            status = 0;
            setChanged();
        }
    };
    private final AutomationInventory automation = new AutomationInventory(true);
    private final AutomationInventory physical = new AutomationInventory(false);

    public CrateEntity(BlockPos position, BlockState state) {
        super(CreateEmc.CRATE_ENTITY.get(), position, state);
    }

    public ItemStackHandler slots() { return slots; }
    public ItemStack target() { return slots.getStackInSlot(TARGET); }
    ItemStack outputMark() { return outputMark; }

    public boolean setOutputMark(ItemStack sample) {
        if (!(level instanceof ServerLevel server) || isRemoved()) return false;
        if (!sample.isEmpty() && prices().exchange(ItemInfo.fromStack(sample)) <= 0) return false;
        outputMark = sample.copyWithCount(1);
        setChanged();
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
        return true;
    }

    private ItemStack automationTarget() { return outputMark.isEmpty() ? target() : outputMark; }
    public boolean hasModule() { return slots.getStackInSlot(MODULE).is(CreateEmc.MODULE.get()); }
    public boolean running() { return running; }
    public int status() { return status; }
    public IItemHandler automation(Direction direction) {
        if (direction != null && level != null && level.isLoaded(worldPosition.relative(direction))
                && level.getBlockEntity(worldPosition.relative(direction)) instanceof SchematicannonBlockEntity) return physical;
        return automation;
    }

    public boolean canUse(Player player) {
        return !isRemoved() && player.level() == level && player.canInteractWithBlock(worldPosition, 4)
                && (owner == null || owner.equals(player.getUUID()));
    }

    public void claim(Player player) {
        if (owner == null) {
            owner = player.getUUID();
            setChanged();
        }
    }

    public void setTarget(ItemStack item) {
        if (!ItemStack.isSameItemSameComponents(target(), item)) slots.setStackInSlot(TARGET, item.copyWithCount(1));
    }

    public void toggleRunning() {
        if (hasModule() && !target().isEmpty()) {
            running = !running;
            status = 0;
            setChanged();
        }
    }

    public boolean exchangeToStorage(boolean stack) {
        ItemStack target = target();
        Exchange exchange = exchange(target, stack ? target.getMaxStackSize() : 1);
        if (exchange == null) return false;
        List<ItemStack> inventory = storage();
        int room = 0;
        for (ItemStack existing : inventory) {
            if (existing.isEmpty()) room += target.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(existing, target)) room += target.getMaxStackSize() - existing.getCount();
        }
        int amount = Math.min(room, exchange.count());
        ItemStack created = target.copyWithCount(amount);
        if (created.isEmpty() || !insert(inventory, created, amount) || !pay(exchange.unitCost() * amount)) return false;
        writeStorage(inventory);
        return true;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, CrateEntity crate) {
        if (!crate.running || level.getGameTime() % 10 != 0 || crate.target().isEmpty() || !crate.hasModule()) return;
        var planner = crate.planner();
        State plan = planner.craftOnce(crate.snapshot(), crate.target(), false, crate::canFit);
        if (plan == null) crate.status = planner.noSpace() ? 2 : 1;
        else if (crate.commit(plan)) crate.status = 0;
    }

    public State snapshot() { return new State(storage(), balances); }

    public Prices prices() { return Prices.get((ServerLevel)level, owner); }

    public CraftingPlanner planner() {
        return new CraftingPlanner((ServerLevel) level, prices(), learning(), hasModule(), BigInteger.valueOf(availableEmc()));
    }

    State previewCraft(ItemStack item) {
        return new CraftingPlanner((ServerLevel) level, prices(), learning(), true, BigInteger.ZERO)
                .craftOnce(snapshot(), item, true, plan -> !hasModule() || canFit(plan));
    }

    public Predicate<ItemInfo> learning() { return Knowledge.learned((ServerLevel) level, owner); }

    public boolean canFit(State plan) { return pack(plan) != null; }

    public boolean commit(State plan) {
        List<ItemStack> inventory = pack(plan);
        if (inventory == null || !plan.missing().isEmpty() || !plan.blocked().isEmpty()
                || !plan.authorized(prices(), learning()) || plan.cost().bitLength() > 63
                || !pay(plan.cost().longValueExact())) return false;
        writeStorage(inventory);
        balances.clear();
        balances.putAll(plan.balances());
        setChanged();
        Knowledge.learn((ServerLevel) level, owner, plan.crafted());
        return true;
    }

    private List<ItemStack> storage() {
        List<ItemStack> inventory = new ArrayList<>(STORAGE);
        for (int slot = 0; slot < STORAGE; slot++) inventory.add(slots.getStackInSlot(slot).copy());
        return inventory;
    }

    private List<ItemStack> pack(State plan) {
        if (isRemoved() || (!plan.made().isEmpty() && !hasModule())) return null;
        var inventory = storage();
        if (!plan.matchesInputs(inventory, balances)) return null;
        Map<ItemInfo, Long> left = new HashMap<>(plan.stock());
        for (int slot = 0; slot < inventory.size(); slot++) {
            ItemStack stack = inventory.get(slot);
            if (stack.isEmpty()) continue;
            ItemInfo item = ItemInfo.fromStack(stack);
            long remaining = left.getOrDefault(item, 0L);
            int keep = (int) Math.min(remaining, stack.getCount());
            left.put(item, remaining - keep);
            inventory.set(slot, stack.copyWithCount(keep));
        }
        for (var entry : plan.stock().entrySet()) {
            long count = left.getOrDefault(entry.getKey(), 0L);
            if (count > 0 && !insert(inventory, entry.getKey().createStack(), count)) return null;
        }
        return inventory;
    }

    private static boolean insert(List<ItemStack> inventory, ItemStack stack, long count) {
        int limit = Math.min(64, stack.getMaxStackSize());
        for (int pass = 0; pass < 2 && count > 0; pass++) {
            for (int slot = 0; slot < inventory.size() && count > 0; slot++) {
                ItemStack existing = inventory.get(slot);
                boolean eligible = pass == 0 ? ItemStack.isSameItemSameComponents(existing, stack) : existing.isEmpty();
                if (!eligible) continue;
                int added = (int) Math.min(count, Math.max(0, limit - existing.getCount()));
                if (added > 0) inventory.set(slot, stack.copyWithCount(existing.getCount() + added));
                count -= added;
            }
        }
        return count == 0;
    }

    private void writeStorage(List<ItemStack> inventory) {
        for (int slot = 0; slot < STORAGE; slot++) {
            if (!ItemStack.matches(slots.getStackInSlot(slot), inventory.get(slot))) slots.setStackInSlot(slot, inventory.get(slot));
        }
    }

    private record Exchange(long unitCost, int count) {}

    public boolean exchangeGunpowder() {
        Exchange fuel = exchange(new ItemStack(Items.GUNPOWDER), 1);
        return fuel != null && pay(fuel.unitCost());
    }

    private Exchange exchange(ItemStack target, int requested) {
        if (target.isEmpty() || requested <= 0 || isRemoved() || !(level instanceof ServerLevel)) return null;
        ItemInfo item = ItemInfo.fromStack(target);
        long value = prices().exchange(item);
        if (value == 0 || !learning().test(item)) return null;
        int count = (int) Math.min(Math.min(requested, target.getMaxStackSize()), availableEmc() / value);
        return count > 0 ? new Exchange(value, count) : null;
    }

    public long availableEmc() { return useSources(Long.MAX_VALUE, EmcAction.SIMULATE); }

    private boolean pay(long amount) {
        if (amount == 0) return true;
        if (useSources(amount, EmcAction.SIMULATE) != amount) return false;
        long charged = useSources(amount, EmcAction.EXECUTE);
        if (charged == amount) return true;
        insertEmc(charged, EmcAction.EXECUTE);
        return false;
    }

    private long useSources(long amount, EmcAction action) {
        long fromBuffer = Math.min(buffer, amount);
        long remaining = amount - fromBuffer;
        ItemStack star = slots.getStackInSlot(STAR);
        if (remaining > 0 && !star.isEmpty() && !EnergyStore.invalidStarCharge(star)) {
            var holder = star.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY);
            if (holder != null) remaining -= holder.extractEmc(star, remaining, action);
        }
        if (remaining > 0 && level instanceof ServerLevel server) {
            for (Direction direction : Direction.values()) {
                BlockPos neighbor = worldPosition.relative(direction);
                if (!server.isLoaded(neighbor) || !(server.getBlockEntity(neighbor) instanceof CondenserBlockEntity condenser)) continue;
                remaining -= ((EmcStorageAccess) condenser).createEmc$takeFromBuffer(remaining, action);
                if (remaining == 0) break;
            }
        }
        if (action.execute() && amount > remaining) {
            buffer -= fromBuffer;
            setChanged();
        }
        return amount - remaining;
    }

    @Override public long getStoredEmc() { return buffer; }
    @Override public long getMaximumEmc() { return Long.MAX_VALUE; }
    @Override public long extractEmc(long amount, EmcAction action) {
        return amount < 0 ? insertEmc(amount == Long.MIN_VALUE ? Long.MAX_VALUE : -amount, action) : 0;
    }
    @Override public long insertEmc(long amount, EmcAction action) {
        if (isRemoved()) return 0;
        long accepted = Math.min(Math.max(0, amount), getNeededEmc());
        if (action.execute() && accepted > 0) {
            buffer += accepted;
            setChanged();
        }
        return accepted;
    }

    @Override public Component getDisplayName() { return Component.translatable("block.create_emc.energy_crate"); }

    @Override public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new CrateMenu(id, inventory, this);
    }

    public void dropContents(Level level) {
        for (int slot = 0; slot < TARGET; slot++) {
            ItemStack stack = slots.getStackInSlot(slot);
            if (!stack.isEmpty()) Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), stack);
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.put("OutputMark", outputMark.saveOptional(registries));
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("OutputMark", outputMark.saveOptional(registries));
        tag.put("Items", slots.serializeNBT(registries));
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putBoolean("Running", running);
        saveBalances(tag, registries);
    }

    // The inventory drops separately. Paid but unused process inputs travel with the crate.
    void saveBalances(CompoundTag tag, HolderLookup.Provider registries) {
        if (buffer > 0) tag.putLong("Buffer", buffer);
        if (balances.isEmpty()) return;
        ListTag credits = new ListTag();
        balances.forEach((item, fraction) -> {
            CompoundTag balance = new CompoundTag();
            balance.put("Item", item.createStack().save(registries));
            balance.putByteArray("N", fraction.getNumerator().toByteArray());
            balance.putByteArray("D", fraction.getDenominator().toByteArray());
            credits.add(balance);
        });
        tag.put("ProcessCredits", credits);
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        outputMark = ItemStack.parseOptional(registries, tag.getCompound("OutputMark"));
        CompoundTag inventory = tag.getCompound("Items").copy();
        if (inventory.getInt("Size") == LEGACY_STORAGE + 3) {
            // The star, module and target followed the original 27 storage slots.
            ListTag items = inventory.getList("Items", Tag.TAG_COMPOUND);
            for (int i = 0; i < items.size(); i++) {
                CompoundTag item = items.getCompound(i);
                int slot = item.getInt("Slot");
                if (slot >= LEGACY_STORAGE && slot < LEGACY_STORAGE + 3) {
                    item.putInt("Slot", slot + STORAGE - LEGACY_STORAGE);
                }
            }
        }
        inventory.putInt("Size", SLOTS);
        slots.deserializeNBT(registries, inventory);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        balances.clear();
        for (Tag entry : tag.getList("ProcessCredits", Tag.TAG_COMPOUND)) {
            CompoundTag credit = (CompoundTag)entry;
            byte[] n = credit.getByteArray("N");
            byte[] d = credit.getByteArray("D");
            if (n.length == 0 || d.length == 0 || n.length > 256 || d.length > 256) continue;
            BigInteger num = new BigInteger(n), den = new BigInteger(d);
            if (num.signum() > 0 && den.compareTo(num) > 0 && credit.contains("Item", Tag.TAG_COMPOUND))
                ItemStack.parse(registries, credit.get("Item")).ifPresent(stack ->
                        balances.put(ItemInfo.fromStack(stack), new BigFraction(num, den)));
        }
        buffer = Math.max(0, tag.getLong("Buffer"));
        running = tag.getBoolean("Running") && hasModule() && !target().isEmpty();
        status = 0;
    }

    private final class AutomationInventory implements IItemHandler {
        private final boolean virtual;

        private AutomationInventory(boolean virtual) { this.virtual = virtual; }

        @Override public int getSlots() { return virtual ? STORAGE + 1 : STORAGE; }
        @Override public ItemStack getStackInSlot(int slot) {
            if (isRemoved() || slot < 0) return ItemStack.EMPTY;
            if (slot < STORAGE) return slots.getStackInSlot(slot);
            if (!virtual || slot != STORAGE) return ItemStack.EMPTY;
            ItemStack item = automationTarget();
            Exchange exchange = exchange(item, item.getMaxStackSize());
            return exchange == null ? ItemStack.EMPTY : item.copyWithCount(exchange.count());
        }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return isItemValid(slot, stack) ? slots.insertItem(slot, stack, simulate) : stack;
        }
        @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (isRemoved() || slot < 0 || amount <= 0) return ItemStack.EMPTY;
            if (slot < STORAGE) return slots.extractItem(slot, amount, simulate);
            if (!virtual || slot != STORAGE) return ItemStack.EMPTY;
            ItemStack item = automationTarget();
            Exchange exchange = exchange(item, amount);
            if (exchange == null || (!simulate && !pay(exchange.unitCost() * exchange.count()))) return ItemStack.EMPTY;
            return item.copyWithCount(exchange.count());
        }
        @Override public int getSlotLimit(int slot) { return slot >= 0 && slot < getSlots() ? 64 : 0; }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return !isRemoved() && slot >= 0 && slot < STORAGE; }
    }
}
