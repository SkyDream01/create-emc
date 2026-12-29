package dev.createemc.cannon;

import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.foundation.item.IItemHandler;
import com.simibubi.create.foundation.item.ItemHandlerHelper;
import com.simibubi.create.foundation.item.ResourceHandlerItemAdapter;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crate.CrateEntity;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;

public final class CannonSupply {
    private CannonSupply() {}

    public record Demand(StackRequirement requirement, long count) {
        boolean damage() { return requirement.usage == ItemUseType.DAMAGE; }
    }

    public static List<CrateEntity> connected(SchematicannonBlockEntity cannon) {
        List<CrateEntity> crates = new ArrayList<>();
        Level level = cannon.getLevel();
        if (level == null || level.isClientSide()) return crates;
        for (Direction direction : Direction.values()) {
            BlockPos position = cannon.getBlockPos().relative(direction);
            if (level.isLoaded(position) && level.getBlockEntity(position) instanceof CrateEntity crate && !crate.isRemoved()) {
                crates.add(crate);
            }
        }
        return crates;
    }

    public static Shot planShot(SchematicannonBlockEntity cannon, List<CrateEntity> crates, List<StackRequirement> requirements) {
        var demands = requirements.stream().map(requirement -> new Demand(requirement, requirement.usage == ItemUseType.DAMAGE
                ? 1 : requirement.stack.getCount())).toList();
        Allocation stock = reserve(cannon, crates, demands);
        if (stock.shortages.isEmpty()) return new Shot(cannon, stock, null, null, null);

        Shot best = null;
        Shot cheapest = null;
        int furthest = -1;
        for (CrateEntity crate : crates) {
            State state = stock.crates.get(crate);
            var planner = crate.planner();
            int fulfilled = 0;
            for (Demand demand : stock.shortages) {
                ItemStack item = demand.requirement.stack;
                long count = units(demand);
                State supplied = planner.acquire(state, item, count, false);
                if (supplied == null) break;
                if (demand.damage()) {
                    ItemStack worn = item.copyWithCount(1);
                    worn.setDamageValue(worn.getDamageValue() + 1);
                    if (worn.getDamageValue() < worn.getMaxDamage()) supplied.addStack(worn);
                }
                state = supplied;
                fulfilled++;
            }
            if (fulfilled == stock.shortages.size() && crate.canFit(state)) {
                if (cheapest == null || state.improvesOn(cheapest.plan)) cheapest = new Shot(cannon, stock, crate, state, null);
                continue;
            }
            if (fulfilled == stock.shortages.size()) fulfilled--;
            if (fulfilled > furthest) {
                furthest = fulfilled;
                best = new Shot(cannon, stock, null, null, stock.shortages.get(fulfilled).requirement);
            }
        }
        return cheapest == null ? best : cheapest;
    }

    public record Estimate(boolean crafting, BigInteger emc, Map<ItemInfo, Long> missing,
                           dev.createemc.tech.Prices prices, State plan) {}

    public static Estimate estimate(SchematicannonBlockEntity cannon, List<CrateEntity> crates, List<Demand> demands) {
        if (cannon.hasCreativeCrate) return new Estimate(crates.stream().anyMatch(CrateEntity::hasModule), BigInteger.ZERO, Map.of(), null, null);
        Allocation stock = reserve(cannon, crates, demands);
        State best = null;
        CrateEntity selected = null;
        for (CrateEntity crate : crates) {
            State state = stock.crates.get(crate);
            var planner = crate.planner();
            for (Demand demand : stock.shortages) {
                State forecast = planner.acquire(state, demand.requirement.stack, units(demand), true);
                if (forecast != null) state = forecast;
            }
            if (best == null || state.missing().isEmpty() && !best.missing().isEmpty()
                    || state.missing().isEmpty() == best.missing().isEmpty()
                    && (crate.hasModule() == selected.hasModule() || state.missing().isEmpty()
                    ? state.improvesOn(best) : crate.hasModule())) {
                best = state;
                selected = crate;
            }
        }
        return new Estimate(selected.hasModule(), best.cost(), best.missing(), selected.prices(), best);
    }

    private static long units(Demand demand) {
        if (!demand.damage()) return demand.count;
        ItemStack tool = demand.requirement.stack;
        int durability = Math.max(1, tool.getMaxDamage() - tool.getDamageValue());
        return 1 + (demand.count - 1) / durability;
    }

    private static Allocation reserve(SchematicannonBlockEntity cannon, List<CrateEntity> crates, List<Demand> demands) {
        var external = externalStock(cannon);
        Map<CrateEntity, State> states = new LinkedHashMap<>();
        for (CrateEntity crate : crates) states.put(crate, crate.snapshot());
        List<Demand> shortages = new ArrayList<>();
        for (Demand demand : demands) {
            long left = demand.count;
            if (left <= 0) continue;
            for (ExternalSlot slot : external) {
                left -= slot.reserve(demand, left);
                if (left == 0) break;
            }
            for (State state : states.values()) {
                if (left == 0) break;
                left -= demand.damage() ? state.useDurability(demand.requirement::matches, left)
                        : state.takeMatching(demand.requirement::matches, left);
            }
            if (left > 0) shortages.add(new Demand(demand.requirement, left));
        }
        return new Allocation(external, states, shortages);
    }

    private static List<ExternalSlot> externalStock(SchematicannonBlockEntity cannon) {
        List<ExternalSlot> slots = new ArrayList<>();
        Level level = cannon.getLevel();
        if (level == null) return slots;
        // Wrapped capabilities can hide handler identity. Count crates only through their snapshots.
        for (Direction direction : Direction.values()) {
            BlockPos pos = cannon.getBlockPos().relative(direction);
            if (!level.isLoaded(pos) || level.getBlockEntity(pos) instanceof CrateEntity) continue;
            var inventory = level.getCapability(Capabilities.Item.BLOCK, pos, direction.getOpposite());
            if (inventory == null) continue;
            IItemHandler handler = new ResourceHandlerItemAdapter(inventory);
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack stack = handler.getStackInSlot(slot);
                if (stack.isEmpty()) continue;
                ItemStack available = handler.extractItem(slot, stack.getCount(), true);
                if (!available.isEmpty()) slots.add(new ExternalSlot(handler, slot, available.copy()));
            }
        }
        return slots;
    }

    private record Allocation(List<ExternalSlot> external, Map<CrateEntity, State> crates, List<Demand> shortages) {}

    public static final class Shot {
        private final SchematicannonBlockEntity cannon;
        private final Allocation allocation;
        private final CrateEntity supplier;
        private final State plan;
        private final StackRequirement missing;
        private boolean committed;

        private Shot(SchematicannonBlockEntity cannon, Allocation allocation, CrateEntity supplier, State plan, StackRequirement missing) {
            this.cannon = cannon;
            this.allocation = allocation;
            this.supplier = supplier;
            this.plan = plan;
            this.missing = missing;
        }

        public boolean permits(StackRequirement requirement) { return missing != requirement; }

        public boolean commit() {
            if (committed) return true;
            if (missing != null) return false;
            Map<ExternalSlot, ItemStack> extracted = new LinkedHashMap<>();
            for (ExternalSlot slot : allocation.external) {
                if (slot.used == 0) continue;
                ItemStack stack = slot.handler.extractItem(slot.index, slot.used, false);
                extracted.put(slot, stack);
                if (stack.getCount() != slot.used || !ItemStack.isSameItemSameComponents(stack, slot.initial)) {
                    extracted.forEach(this::returnItem);
                    return false;
                }
            }
            // An external extraction can also change a neighbouring crate. Check every
            // physical reservation again before charging the single EMC supplier.
            for (var entry : allocation.crates.entrySet()) {
                if (entry.getKey() != supplier && !entry.getKey().canFit(entry.getValue())) {
                    extracted.forEach(this::returnItem);
                    return false;
                }
            }
            if (supplier != null && !supplier.commit(plan)) {
                extracted.forEach(this::returnItem);
                return false;
            }
            allocation.crates.forEach((crate, state) -> {
                if (crate != supplier) crate.commit(state);
            });
            extracted.keySet().forEach(slot -> returnItem(slot, slot.worn));
            committed = true;
            return true;
        }

        private void returnItem(ExternalSlot slot, ItemStack item) {
            if (item.isEmpty()) return;
            ItemStack left = slot.handler.insertItem(slot.index, item, false);
            if (!left.isEmpty()) left = ItemHandlerHelper.insertItemStacked(slot.handler, left, false);
            if (!left.isEmpty()) {
                BlockPos position = cannon.getBlockPos();
                Containers.dropItemStack(cannon.getLevel(), position.getX(), position.getY(), position.getZ(), left);
            }
        }
    }

    private static final class ExternalSlot {
        private final IItemHandler handler;
        private final int index;
        private final ItemStack initial;
        private ItemStack worn = ItemStack.EMPTY;
        private int used;

        private ExternalSlot(IItemHandler handler, int index, ItemStack initial) {
            this.handler = handler;
            this.index = index;
            this.initial = initial;
        }

        private long reserve(Demand demand, long count) {
            if (!demand.damage()) {
                long taken = 0;
                if (demand.requirement.matches(initial)) {
                    taken = Math.min(count, initial.getCount() - used);
                    used += (int) taken;
                }
                if (taken < count && !worn.isEmpty() && demand.requirement.matches(worn)) {
                    worn = ItemStack.EMPTY;
                    taken++;
                }
                return taken;
            }
            if (!initial.isDamageableItem()) return 0;
            long left = count;
            while (left > 0) {
                if (worn.isEmpty()) {
                    if (used == initial.getCount() || !demand.requirement.matches(initial)) break;
                    worn = initial.copyWithCount(1);
                    used++;
                }
                if (!demand.requirement.matches(worn)) break;
                int use = (int) Math.min(left, worn.getMaxDamage() - worn.getDamageValue());
                worn.setDamageValue(worn.getDamageValue() + use);
                left -= use;
                if (worn.getDamageValue() >= worn.getMaxDamage()) worn = ItemStack.EMPTY;
            }
            return count - left;
        }
    }
}
