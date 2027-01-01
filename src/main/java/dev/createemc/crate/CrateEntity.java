package dev.createemc.crate;

import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage;
import com.yaskulsky.equivox.gameObjs.block_entities.CondenserBlockEntity;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.CreateEmc;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.emc.EmcStorageAccess;
import dev.createemc.emc.Knowledge;
import dev.createemc.tech.Prices;
import dev.createemc.energy.EnergyStore;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

public final class CrateEntity extends BlockEntity implements MenuProvider, IEmcStorage {
    public static final int STORAGE = 54;
    public static final int STAR = STORAGE;
    public static final int MODULE = STAR + 1;
    public static final int STOCK = MODULE + 1;
    public static final int SUPPLY = STOCK + 1;
    public static final int SLOTS = SUPPLY + 1;
    private static final int LEGACY_STORAGE = 27;

    private UUID owner;
    private boolean migrationNotice;
    private final Map<ItemInfo, BigFraction> balances = new HashMap<>();
    private long buffer;
    private StockOrder order = new StockOrder();
    static class CrateInventory extends ItemStacksResourceHandler {
        CrateInventory() { super(SLOTS); }

        void restore(int slot, ItemStack stack) { stacks.set(slot, stack); }

        ItemStack stack(int slot) { return stacks.get(slot); }

        void setStack(int slot, ItemStack stack) { set(slot, ItemResource.of(stack), stack.getCount()); }

        @Override protected int getCapacity(int slot, ItemResource resource) {
            return slot >= STORAGE ? 1 : Math.min(64, super.getCapacity(slot, resource));
        }

        @Override public boolean isValid(int slot, ItemResource resource) {
            return switch (slot) {
                case STAR -> resource.toStack(1).getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY) != null;
                case MODULE -> resource.is(CreateEmc.MODULE.get());
                case STOCK, SUPPLY -> false;
                default -> true;
            };
        }
    }

    private final CrateInventory slots = new CrateInventory() {
        @Override protected void onContentsChanged(int slot, ItemStack previous) {
            if (slot == SUPPLY) return;
            if (slot == STOCK) order = new StockOrder();
            order.wake();
            setChanged();
        }
    };
    private final AutomationInventory automation = new AutomationInventory(true);
    private final AutomationInventory physical = new AutomationInventory(false);
    private record EmcSnapshot(long buffer, ItemStack star) {}
    private final SnapshotJournal<EmcSnapshot> emcJournal = new SnapshotJournal<>() {
        @Override protected EmcSnapshot createSnapshot() { return new EmcSnapshot(buffer, slots.stack(STAR).copy()); }

        @Override protected void revertToSnapshot(EmcSnapshot snapshot) {
            buffer = snapshot.buffer();
            slots.restore(STAR, snapshot.star());
        }

        @Override protected void onRootCommit(EmcSnapshot original) { setChanged(); }
    };

    public CrateEntity(BlockPos position, BlockState state) {
        super(CreateEmc.CRATE_ENTITY.get(), position, state);
    }

    public ItemStacksResourceHandler slots() { return slots; }
    public ItemStack stockTarget() { return slots.stack(STOCK); }
    public boolean hasModule() { return slots.stack(MODULE).is(CreateEmc.MODULE.get()); }
    public ItemStack supplyTarget() { return slots.stack(SUPPLY); }

    public boolean setSupplyTarget(ItemStack sample) {
        if (!(level instanceof ServerLevel server) || isRemoved()) return false;
        if (!sample.isEmpty() && prices().exchange(ItemInfo.fromStack(sample)) <= 0) return false;
        if (ItemStack.isSameItemSameComponents(supplyTarget(), sample)) return true;
        slots.restore(SUPPLY, sample.copyWithCount(1));
        setChanged();
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
        return true;
    }

    public boolean running() { return order.running(); }
    public StockOrder order() { return order; }
    boolean linked() {
        return order.mode == StockOrder.Mode.MAINTAIN && ItemStack.isSameItemSameComponents(stockTarget(), supplyTarget());
    }
    public int stockCount() {
        int count = 0;
        for (int i = 0; i < STORAGE; i++) {
            if (ItemStack.isSameItemSameComponents(stockTarget(), slots.stack(i))) count += slots.stack(i).getCount();
        }
        return count;
    }
    public ResourceHandler<ItemResource> automation(Direction direction) {
        if (direction != null && level != null && level.isLoaded(worldPosition.relative(direction))
                && level.getBlockEntity(worldPosition.relative(direction)) instanceof SchematicannonBlockEntity) return physical;
        return automation;
    }

    public boolean canUse(Player player) {
        return !isRemoved() && player.level() == level && player.isWithinBlockInteractionRange(worldPosition, 4)
                && (owner == null || owner.equals(player.getUUID()));
    }

    public void claim(Player player) {
        if (owner == null) {
            owner = player.getUUID();
            setChanged();
        }
    }

    public void setStockTarget(ItemStack item) {
        if (!ItemStack.isSameItemSameComponents(stockTarget(), item)) slots.setStack(STOCK, item.copyWithCount(1));
    }

    public boolean startOrder(int minimum, int goal) {
        if (isRemoved() || !(level instanceof ServerLevel) || !StockOrder.valid(stockTarget(), minimum, goal)) return false;
        order = new StockOrder(minimum == 0 ? StockOrder.Mode.FIXED : StockOrder.Mode.MAINTAIN, minimum, goal, hasModule());
        setChanged();
        return true;
    }

    void cancelOrder() {
        order = new StockOrder();
        setChanged();
    }

    int directCapacity(ItemInfo item) {
        long price = prices().exchange(item);
        if (price <= 0 || !learning().test(item)) return 0;
        int room = 0;
        int limit = Math.min(64, stockTarget().getMaxStackSize());
        for (int i = 0; i < STORAGE; i++) {
            ItemStack stack = slots.stack(i);
            if (stack.isEmpty()) room += limit;
            else if (ItemStack.isSameItemSameComponents(stack, stockTarget())) room += Math.max(0, limit - stack.getCount());
        }
        return (int) Math.min(room, availableEmc() / price);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, CrateEntity crate) {
        if (!crate.running()) return;
        // Spread adjacent orders over ten ticks without changing the legacy cadence.
        int phase = crate.order.mode == StockOrder.Mode.LEGACY ? 0 : Math.floorMod(3 * pos.getX() + pos.getY() + 7 * pos.getZ(), 10);
        long now = level.getGameTime();
        if (now % 10 == phase) crate.order.tick(crate, now);
    }

    public State snapshot() { return new State(storage(), balances); }

    public Prices prices() { return Prices.get((ServerLevel)level, owner); }

    public CraftingPlanner planner() {
        return new CraftingPlanner((ServerLevel) level, prices(), learning(), hasModule(), BigInteger.valueOf(availableEmc()));
    }

    State previewStock(int count) {
        return planner().stock(snapshot(), ItemInfo.fromStack(stockTarget()), count, true, this::canFit);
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
        for (int slot = 0; slot < STORAGE; slot++) inventory.add(slots.stack(slot).copy());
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
            if (!ItemStack.matches(slots.stack(slot), inventory.get(slot))) slots.setStack(slot, inventory.get(slot));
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

    public long availableEmc() { return useSources(Long.MAX_VALUE, EmcAction.SIMULATE, null); }

    private boolean pay(long amount) {
        if (amount == 0) return true;
        try (Transaction transaction = Transaction.openRoot()) {
            if (!pay(amount, transaction)) return false;
            transaction.commit();
            return true;
        }
    }

    private boolean pay(long amount, TransactionContext parent) {
        try (Transaction transaction = Transaction.open(parent)) {
            emcJournal.updateSnapshots(transaction);
            if (useSources(amount, EmcAction.EXECUTE, transaction) != amount) return false;
            transaction.commit();
            return true;
        }
    }

    private long useSources(long amount, EmcAction action, TransactionContext transaction) {
        long fromBuffer = Math.min(buffer, amount);
        long remaining = amount - fromBuffer;
        ItemStack star = slots.stack(STAR);
        if (remaining > 0 && !star.isEmpty() && !EnergyStore.invalidStarCharge(star)) {
            var holder = star.getCapability(PECapabilities.EMC_HOLDER_ITEM_CAPABILITY);
            if (holder != null) remaining -= holder.extractEmc(star, remaining, action);
        }
        if (remaining > 0 && level instanceof ServerLevel server) {
            for (Direction direction : Direction.values()) {
                BlockPos neighbor = worldPosition.relative(direction);
                if (!server.isLoaded(neighbor) || !(server.getBlockEntity(neighbor) instanceof CondenserBlockEntity condenser)) continue;
                remaining -= ((EmcStorageAccess) condenser).createEmc$takeFromBuffer(remaining, transaction);
                if (remaining == 0) break;
            }
        }
        if (action.execute()) buffer -= fromBuffer;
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
        if (!canUse(player)) return null;
        if (migrationNotice) {
            player.sendSystemMessage(Component.translatable("create_emc.crate.migrated"));
            migrationNotice = false;
            setChanged();
        }
        return new CrateMenu(id, inventory, this);
    }

    @Override public void preRemoveSideEffects(BlockPos position, BlockState state) {
        super.preRemoveSideEffects(position, state);
        if (!(level instanceof ServerLevel)) return;
        for (int slot = 0; slot < STOCK; slot++) {
            ItemStack stack = slots.stack(slot);
            if (!stack.isEmpty()) Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), stack);
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.store("SupplyTarget", ItemStack.OPTIONAL_CODEC, registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), supplyTarget());
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        // Ghost samples are settings, never physical inventory or drops.
        output.store("SupplyTarget", ItemStack.OPTIONAL_CODEC, supplyTarget());
        output.store("StockTarget", ItemStack.OPTIONAL_CODEC, stockTarget());
        if (migrationNotice) output.putBoolean("MigrationNotice", true);
        var inventory = output.child("Items");
        inventory.putInt("Size", STOCK);
        var entries = inventory.list("Items", ItemStackWithSlot.CODEC);
        for (int slot = 0; slot < STOCK; slot++) {
            ItemStack stack = slots.stack(slot);
            if (stack.isEmpty()) continue;
            entries.add(new ItemStackWithSlot(slot, stack));
        }
        output.storeNullable("Owner", UUIDUtil.CODEC, owner);
        order.save(output);
        saveBalances(output);
    }

    // Inventory drops separately. Paid but unused process inputs travel with the crate.
    void saveBalances(ValueOutput output) {
        if (buffer > 0) output.putLong("Buffer", buffer);
        if (balances.isEmpty()) return;
        var credits = output.childrenList("ProcessCredits");
        balances.forEach((item, balance) -> {
            var credit = credits.addChild();
            credit.store("Item", ItemStack.CODEC, item.createStack());
            credit.putString("N", balance.getNumerator().toString());
            credit.putString("D", balance.getDenominator().toString());
        });
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        // The client receives only SupplyTarget. A saved empty target is explicit:
        // never fall back to the stock order after the one-time legacy import.
        var supply = input.read("SupplyTarget", ItemStack.OPTIONAL_CODEC);
        var stock = input.read("StockTarget", ItemStack.OPTIONAL_CODEC);
        boolean upgrading = supply.isEmpty() && stock.isEmpty();
        ItemStack oldTarget = ItemStack.EMPTY;
        var inventory = input.childOrEmpty("Items");
        boolean legacy = inventory.getIntOr("Size", SLOTS) == LEGACY_STORAGE + 3;
        for (int slot = 0; slot < SLOTS; slot++) slots.restore(slot, ItemStack.EMPTY);
        for (var entry : inventory.listOrEmpty("Items", ItemStackWithSlot.CODEC)) {
            int slot = entry.slot();
            if (legacy && slot >= LEGACY_STORAGE && slot < LEGACY_STORAGE + 3) slot += STORAGE - LEGACY_STORAGE;
            if (slot >= 0 && slot < STOCK) slots.restore(slot, entry.stack());
            else if (slot == STOCK && upgrading) oldTarget = entry.stack();
        }
        if (upgrading) {
            var mark = input.read("OutputMark", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
            slots.restore(SUPPLY, (mark.isEmpty() ? oldTarget : mark).copyWithCount(1));
            slots.restore(STOCK, oldTarget.copyWithCount(1));
            migrationNotice = !supplyTarget().isEmpty();
        } else {
            slots.restore(SUPPLY, supply.orElse(ItemStack.EMPTY).copyWithCount(1));
            slots.restore(STOCK, stock.orElse(ItemStack.EMPTY).copyWithCount(1));
            migrationNotice = input.getBooleanOr("MigrationNotice", false);
        }
        balances.clear();
        for (var credit : input.childrenListOrEmpty("ProcessCredits")) {
            var n = credit.getStringOr("N", "");
            var d = credit.getStringOr("D", "");
            if (!n.matches("[0-9]{1,617}") || !d.matches("[0-9]{1,617}")) continue;
            var num = new BigInteger(n);
            var den = new BigInteger(d);
            if (num.signum() > 0 && den.compareTo(num) > 0)
                credit.read("Item", ItemStack.CODEC).ifPresent(stack ->
                        balances.put(ItemInfo.fromStack(stack), new BigFraction(num, den)));
        }
        owner = input.read("Owner", UUIDUtil.CODEC).orElse(null);
        buffer = Math.max(0, input.getLongOr("Buffer", 0));
        order = StockOrder.load(input, this);
    }

    private final class AutomationInventory implements ResourceHandler<ItemResource> {
        private final boolean virtual;

        private AutomationInventory(boolean virtual) { this.virtual = virtual; }

        @Override public int size() { return virtual ? STORAGE + 1 : STORAGE; }
        private boolean active(int slot) { return !isRemoved() && slot >= 0 && slot < size(); }

        @Override public ItemResource getResource(int slot) {
            if (!active(slot)) return ItemResource.EMPTY;
            if (slot < STORAGE) return slots.getResource(slot);
            return getAmountAsLong(slot) == 0 ? ItemResource.EMPTY : ItemResource.of(supplyTarget());
        }
        @Override public long getAmountAsLong(int slot) {
            if (!active(slot)) return 0;
            if (slot < STORAGE) return slots.getAmountAsLong(slot);
            if (linked()) return 0;
            ItemStack item = supplyTarget();
            Exchange exchange = exchange(item, item.getMaxStackSize());
            return exchange == null ? 0 : exchange.count();
        }
        @Override public long getCapacityAsLong(int slot, ItemResource resource) {
            if (!active(slot)) return 0;
            return slot < STORAGE ? slots.getCapacityAsLong(slot, resource) : 64;
        }
        @Override public boolean isValid(int slot, ItemResource resource) { return active(slot) && slot < STORAGE; }
        @Override public int insert(int slot, ItemResource resource, int amount, TransactionContext transaction) {
            if (amount <= 0 || resource.isEmpty() || !isValid(slot, resource)) return 0;
            return slots.insert(slot, resource, amount, transaction);
        }
        @Override public int extract(int slot, ItemResource resource, int amount, TransactionContext transaction) {
            if (amount <= 0 || resource.isEmpty() || !active(slot)) return 0;
            if (slot < STORAGE) return slots.extract(slot, resource, amount, transaction);
            ItemStack target = supplyTarget();
            if (linked() || !resource.matches(target)) return 0;
            Exchange exchange = exchange(target, amount);
            return exchange != null && pay(exchange.unitCost() * exchange.count(), transaction) ? exchange.count() : 0;
        }
    }
}
