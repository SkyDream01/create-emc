package dev.createemc.cannon;

import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.foundation.item.IItemHandler;
import com.simibubi.create.foundation.item.ItemHandlerHelper;
import com.simibubi.create.foundation.item.ResourceHandlerItemAdapter;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.crafting.CraftingPlanner.Request;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crate.CrateEntity;
import dev.createemc.tech.Prices;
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
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;

public final class CannonSupply {
    private CannonSupply() {}

    public record Demand(StackRequirement requirement, long count) {
        boolean damage() { return requirement.usage == ItemUseType.DAMAGE; }

        boolean matches(ItemStack candidate) {
            // Create's default matcher only compares IDs, even for a component-bearing sample.
            return requirement.matches(candidate) && (damage() || requirement.stack.getComponentsPatch().isEmpty()
                    || ItemStack.isSameItemSameComponents(requirement.stack, candidate));
        }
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
        Allocation stock = reserve(cannon, crates, demands, null);
        if (stock.shortages.isEmpty()) return new Shot(cannon, stock, null, null, null);

        var requests = requests(stock.shortages);
        Shot cheapest = null;
        int furthest = -1;
        StackRequirement missing = stock.shortages.getFirst().requirement;
        for (CrateEntity crate : crates) {
            var planner = crate.planner();
            var plan = planner.acquireAll(stock.crates.get(crate), requests, false, crate::canFit);
            if (plan != null && (cheapest == null || plan.improvesOn(cheapest.plan))) {
                cheapest = new Shot(cannon, stock, crate, plan, null);
                if (plan.cost().signum() == 0) break;
            }
            if (planner.reached() > furthest && planner.failedRequest() != null) {
                furthest = planner.reached();
                var failed = planner.failedRequest();
                for (var demand : stock.shortages) {
                    if (demand.damage() == failed.damage() && ItemInfo.fromStack(demand.requirement.stack).equals(failed.item())) {
                        missing = demand.requirement;
                        break;
                    }
                }
            }
        }
        return cheapest != null ? cheapest : new Shot(cannon, stock, null, null, missing);
    }

    private static List<Request> requests(List<Demand> shortages) {
        return shortages.stream().map(d -> new Request(ItemInfo.fromStack(d.requirement.stack), d.count, d.damage())).toList();
    }

    public record Physical(Map<ItemInfo, Long> external, Map<ItemInfo, Long> stored, Map<ItemInfo, Long> uses) {
        Physical() { this(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>()); }

        void record(Demand demand, long count, boolean outside) {
            if (count <= 0) return;
            var items = demand.damage() ? uses : outside ? external : stored;
            items.merge(ItemInfo.fromStack(demand.requirement.stack), count, Long::sum);
        }
    }

    public record Estimate(boolean crafting, BigInteger emc, Map<ItemInfo, Long> missing,
                           Prices prices, State plan, Physical physical, CrateEntity supplier) {}

    public static Estimate estimate(SchematicannonBlockEntity cannon, List<CrateEntity> crates, List<Demand> demands) {
        var physical = new Physical();
        if (cannon.hasCreativeCrate) return new Estimate(crates.stream().anyMatch(CrateEntity::hasModule), BigInteger.ZERO, Map.of(), null, null, physical, null);
        Allocation stock = reserve(cannon, crates, demands, physical);
        var requests = requests(stock.shortages);
        State best = null;
        CrateEntity selected = null;
        int bestRank = -1;
        for (CrateEntity crate : crates) {
            var state = crate.planner().acquireAll(stock.crates.get(crate), requests, true, crate::canFit);
            if (state == null) continue;
            // A real, affordable shot takes precedence over a cheaper quote from an empty crate.
            int rank = !state.missing().isEmpty() || !state.blocked().isEmpty() ? (crate.hasModule() ? 1 : 0)
                    : state.cost().compareTo(BigInteger.valueOf(crate.availableEmc())) <= 0 ? 3 : 2;
            if (rank > bestRank || rank == bestRank && state.improvesOn(best)) {
                bestRank = rank;
                best = state;
                selected = crate;
            }
        }
        if (best == null) {
            var missing = new LinkedHashMap<ItemInfo, Long>();
            for (var request : requests) missing.merge(request.item(), request.count(),
                    (a, b) -> a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b);
            return new Estimate(false, BigInteger.ZERO, missing, crates.isEmpty() ? null : crates.getFirst().prices(), null, physical, null);
        }
        return new Estimate(selected.hasModule(), best.cost(), best.missing(), selected.prices(), best, physical, selected);
    }

    private static Allocation reserve(SchematicannonBlockEntity cannon, List<CrateEntity> crates, List<Demand> demands, Physical physical) {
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
            if (physical != null) physical.record(demand, demand.count - left, true);
            long afterExternal = left;
            for (State state : states.values()) {
                if (left == 0) break;
                left -= demand.damage() ? state.useDurability(demand::matches, left)
                        : state.takeMatching(demand::matches, left);
            }
            if (physical != null) physical.record(demand, afterExternal - left, false);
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
            var source = level.getBlockEntity(pos);
            IItemHandler handler = new ResourceHandlerItemAdapter(inventory);
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack stack = handler.getStackInSlot(slot);
                if (stack.isEmpty()) continue;
                ItemStack available = handler.extractItem(slot, stack.getCount(), true);
                if (!available.isEmpty()) slots.add(new ExternalSlot(direction, source, slot, available.copy()));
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
            if (missing != null || cannon.isRemoved()) return false;
            Map<ExternalSlot, ItemStack> extracted = new LinkedHashMap<>();
            for (ExternalSlot slot : allocation.external) {
                if (slot.used == 0) continue;
                if (!slot.recheck(cannon)) {
                    extracted.forEach(this::returnItem);
                    return false;
                }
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
        private final Direction direction;
        private final BlockEntity source;
        private IItemHandler handler;
        private final int index;
        private final ItemStack initial;
        private ItemStack worn = ItemStack.EMPTY;
        private int used;

        private ExternalSlot(Direction direction, BlockEntity source, int index, ItemStack initial) {
            this.direction = direction;
            this.source = source;
            this.index = index;
            this.initial = initial;
        }

        // Capabilities can be wrapped or invalidated between simulation and extraction.
        private boolean recheck(SchematicannonBlockEntity cannon) {
            Level level = cannon.getLevel();
            var pos = cannon.getBlockPos().relative(direction);
            if (level == null || !level.isLoaded(pos) || level.getBlockEntity(pos) != source) return false;
            var current = level.getCapability(Capabilities.Item.BLOCK, pos, direction.getOpposite());
            if (current == null) return false;
            handler = new ResourceHandlerItemAdapter(current);
            if (index >= handler.getSlots()) return false;
            var sample = handler.extractItem(index, used, true);
            return sample.getCount() == used && ItemStack.isSameItemSameComponents(sample, initial);
        }

        private long reserve(Demand demand, long count) {
            if (!demand.damage()) {
                long taken = 0;
                if (demand.matches(initial)) {
                    taken = Math.min(count, initial.getCount() - used);
                    used += (int) taken;
                }
                if (taken < count && !worn.isEmpty() && demand.matches(worn)) {
                    worn = ItemStack.EMPTY;
                    taken++;
                }
                return taken;
            }
            if (!initial.isDamageableItem()) return 0;
            long left = count;
            while (left > 0) {
                if (worn.isEmpty()) {
                    if (used == initial.getCount() || !demand.matches(initial)) break;
                    worn = initial.copyWithCount(1);
                    used++;
                }
                if (!demand.matches(worn)) break;
                int use = (int) Math.min(left, worn.getMaxDamage() - worn.getDamageValue());
                worn.setDamageValue(worn.getDamageValue() + use);
                left -= use;
                if (worn.getDamageValue() >= worn.getMaxDamage()) worn = ItemStack.EMPTY;
            }
            return count - left;
        }
    }
}
