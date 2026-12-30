package dev.createemc.backpack;

import static dev.createemc.backpack.BackpackMenu.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.IKnowledgeProvider;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.tech.Prices;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** One immutable input snapshot. A preview is never a payment authorization. */
final class Fabrication {
    final BackpackMenu menu;
    final ServerPlayer player;
    final IKnowledgeProvider provider;
    final Prices prices;
    final BigInteger balance;
    final boolean module;
    final State state;
    final CraftingPlanner planner;
    private final List<ItemStack> before = new ArrayList<>();
    private final ItemStack original;
    private static final int SIZE = UPGRADE - PLAYER;

    Fabrication(BackpackMenu menu, ServerPlayer player, IKnowledgeProvider provider, Prices prices) {
        this.menu = menu;
        this.player = player;
        this.provider = provider;
        this.prices = prices;
        balance = provider.getEmc();
        module = menu.module();
        original = menu.bag.copy();
        var inputs = new ArrayList<ItemStack>();
        for (int i = PLAYER; i < UPGRADE; i++) {
            var stack = menu.getSlot(i).getItem().copy();
            before.add(stack);
            inputs.add(usable(i, stack) ? stack : ItemStack.EMPTY);
        }
        state = new State(inputs, ProcessCredits.read(original, player.registryAccess()));
        planner = new CraftingPlanner(player.level(), prices, provider::hasKnowledge, module, balance);
    }

    private boolean usable(int slot, ItemStack stack) {
        // Never feed equipped, named, enchanted or data-bearing equipment to a generic ingredient.
        return (slot < ARMOR || slot >= STORAGE) && slot != menu.lockedSlot() && !stack.isEmpty()
                && stack.getComponentsPatch().isEmpty() && EnergyBackpack.fits(stack);
    }

    boolean unchanged() {
        if (menu.module() != module || !balance.equals(provider.getEmc()) || Prices.of(player) != prices
                || !ItemStack.matches(original, menu.bag)) return false;
        if (module) for (int i = 0; i < SIZE; i++)
            if (!ItemStack.matches(before.get(i), menu.getSlot(PLAYER + i).getItem())) return false;
        return true;
    }

    long unit(ItemInfo target) {
        return provider.hasKnowledge(target) ? prices.exchange(target) : 0;
    }

    private static int room(ItemStack existing, ItemStack sample) {
        if (!existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, sample)) return 0;
        return Math.max(0, sample.getMaxStackSize() - existing.getCount());
    }

    private long insert(List<ItemStack> slots, ItemStack sample, long left, int start, int end) {
        for (int pass = 0; pass < 2 && left > 0; pass++) {
            for (int i = start; i < end && left > 0; i++) {
                if (i == menu.lockedSlot()) continue;
                var old = slots.get(i - PLAYER);
                if (old.isEmpty() != (pass == 1)) continue;
                int put = (int)Math.min(left, room(old, sample));
                if (put > 0) slots.set(i - PLAYER, sample.copyWithCount(old.getCount() + put));
                left -= put;
            }
        }
        return left;
    }

    private record Delivery(State plan, List<ItemStack> slots, ItemStack output, int count) {}

    private List<ItemStack> remaining(Map<ItemInfo, Long> left) {
        var slots = new ArrayList<>(before);
        for (int i = 0; i < SIZE; i++) {
            var old = slots.get(i);
            if (!usable(i + PLAYER, old)) continue;
            var key = ItemInfo.fromStack(old);
            long available = left.getOrDefault(key, 0L);
            int kept = (int)Math.min(old.getCount(), available);
            left.put(key, available - kept);
            if (kept != old.getCount()) slots.set(i, old.copyWithCount(kept));
        }
        return slots;
    }

    private boolean packReturns(List<ItemStack> slots, Map<ItemInfo, Long> left) {
        for (var entry : left.entrySet()) {
            if (entry.getValue() <= 0) continue;
            var remainder = entry.getKey().createStack();
            long n = entry.getValue();
            if (EnergyBackpack.fits(remainder)) n = insert(slots, remainder, n, STORAGE, UPGRADE);
            if (insert(slots, remainder, n, PLAYER, ARMOR) != 0) return false;
        }
        return true;
    }

    State preview(ItemInfo target, long count) {
        return planner.supply(state, target, count, false, plan -> {
            if (plan.made().isEmpty() || plan.stock().isEmpty()) return true;
            var left = new LinkedHashMap<>(plan.stock());
            var slots = remaining(left);
            // Catalog totals span withdrawals. Returns other than the target must fit.
            left.remove(target);
            return packReturns(slots, left);
        });
    }

    private Delivery largestDelivery(ItemInfo target, int destination, int limit) {
        // Search material and EMC availability separately from inventory space.
        State plan = planner.supply(state, target, limit, false);
        int count = plan == null ? 0 : limit;
        while (limit - count > 1) {
            int mid = (count + limit) / 2;
            var candidate = planner.supply(state, target, mid, false);
            if (candidate == null) limit = mid;
            else { count = mid; plan = candidate; }
        }
        // Packing is not monotonic. A full batch can free an ingredient slot or leave
        // no surplus where a smaller order would fail. Check at most one stack.
        for (; count > 0; count--) {
            var delivery = stage(target, destination, count, plan);
            if (delivery != null) return delivery;
            if (plan != null && module && !prices.routes(target).isEmpty()) {
                int requested = count;
                // Do not spend extra ingredients just to free a slot for more of the
                // same overflow. A different batch size or direct exchange can fit exactly.
                long existing = state.stock().getOrDefault(target, 0L);
                boolean overflow = plan.stock().getOrDefault(target, 0L) > existing;
                if (!overflow || unit(target) > 0 || prices.routes(target).stream().anyMatch(r -> requested % r.count() == 0)) {
                    var fitting = planner.supply(state, target, count, false,
                            candidate -> (!overflow || candidate.stock().getOrDefault(target, 0L) == existing)
                                    && stage(target, destination, requested, candidate) != null);
                    if (fitting != null) return stage(target, destination, count, fitting);
                }
            }
            if (count > 1) plan = planner.supply(state, target, count - 1, false);
        }
        return null;
    }

    private Delivery stage(ItemInfo target, int destination, int count, State plan) {
        if (plan == null || !plan.missing().isEmpty() || plan.cost().compareTo(balance) > 0) return null;
        var left = new LinkedHashMap<>(plan.stock());
        var slots = remaining(left);
        var sample = target.createStack();
        var out = ItemStack.EMPTY;
        if (destination == SHIFT) {
            if (insert(slots, sample, count, PLAYER, ARMOR) != 0) return null;
        } else {
            var old = destination == CURSOR ? menu.getCarried() : destination >= HOTBAR ?
                    slots.get(destination - PLAYER) : menu.getSlot(destination).getItem();
            if (room(old, sample) < count) return null;
            out = sample.copyWithCount(old.getCount() + count);
            if (destination >= HOTBAR) slots.set(destination - PLAYER, out);
        }
        // Reserve the delivery first, then pack every batch surplus, bucket and worn tool.
        return packReturns(slots, left) ? new Delivery(plan, slots, out, count) : null;
    }

    int deliver(ItemInfo target, int destination, boolean one) {
        var sample = target.createStack();
        int limit = one ? 1 : sample.getMaxStackSize();
        var cursor = menu.getCarried().copy();
        var grid = destination > 0 && destination < PLAYER ? menu.getSlot(destination).getItem().copy() : ItemStack.EMPTY;
        if (destination != SHIFT) limit = Math.min(limit, room(destination == CURSOR ? cursor :
                menu.getSlot(destination).getItem(), sample));
        else if (!module || prices.routes(target).isEmpty()) {
            // A direct exchange cannot free any ingredient slots.
            int available = 0;
            for (int i = PLAYER; i < ARMOR && available < limit; i++)
                if (i != menu.lockedSlot()) available += room(before.get(i - PLAYER), sample);
            limit = Math.min(limit, available);
        }
        if (limit < 1) return 0;
        planner.beginDelivery();
        Delivery best = largestDelivery(target, destination, limit);
        if (best == null) return 0;
        var plan = best.plan();
        var credits = ProcessCredits.encode(original, player.registryAccess(), plan.balances());
        // Main-thread commit. No asynchronous recipe, capability or inventory operations between check and write.
        if (!menu.stillValid(player) || menu != player.containerMenu || !unchanged() || !plan.authorized(prices, provider::hasKnowledge)
                || !ItemStack.matches(cursor, menu.getCarried())
                || destination > 0 && destination < PLAYER && !ItemStack.matches(grid, menu.getSlot(destination).getItem())) return 0;
        for (int i = 0; i < SIZE; i++) {
            if (ItemStack.matches(before.get(i), best.slots().get(i))) continue;
            if (PLAYER + i >= STORAGE) menu.cargo.getItems().set(PLAYER + i - STORAGE, best.slots().get(i));
            else menu.getSlot(PLAYER + i).set(best.slots().get(i));
        }
        if (credits.isEmpty()) menu.bag.remove(DataComponents.CUSTOM_DATA);
        else menu.bag.set(DataComponents.CUSTOM_DATA, credits);
        menu.saveCargo();
        if (destination == CURSOR) menu.setCarried(best.output());
        else if (destination > 0 && destination < PLAYER) menu.getSlot(destination).set(best.output());
        provider.setEmc(balance.subtract(plan.cost()));
        provider.syncEmc(player);
        if (!plan.made().isEmpty()) {
            menu.workingUntil = player.tickCount + 30;
            var table = new TransmutationInventory(player);
            for (var made : plan.crafted()) if (prices.exchange(made) > 0) table.handleKnowledge(made);
        }
        EnergyBackpack.updateLook(player);
        return best.count();
    }
}
