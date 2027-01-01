package dev.createemc.backpack;

import static dev.createemc.backpack.BackpackMenu.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.IKnowledgeProvider;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import dev.createemc.CreateEmc;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.Shortage;
import dev.createemc.tech.Prices;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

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
    private final ItemStack bag, original;
    private final NonNullList<ItemStack> cargo;
    private final Building.Settings building;
    private final boolean preset;
    private final int locked;
    private final BigInteger budget;
    private static final int SIZE = UPGRADE - PLAYER;

    Fabrication(BackpackMenu menu, ServerPlayer player, IKnowledgeProvider provider, Prices prices) {
        this(menu, player, provider, prices, false);
    }

    Fabrication(BackpackMenu menu, ServerPlayer player, IKnowledgeProvider provider, Prices prices, boolean preset) {
        this(menu, player, provider, prices, menu.bag, menu.cargo.getItems(), null, preset);
    }

    Fabrication(ServerPlayer player, IKnowledgeProvider provider, Prices prices, ItemStack bag,
                NonNullList<ItemStack> cargo, Building.Settings building) {
        this(null, player, provider, prices, bag, cargo, building, false);
    }

    private Fabrication(BackpackMenu menu, ServerPlayer player, IKnowledgeProvider provider, Prices prices,
                        ItemStack bag, NonNullList<ItemStack> cargo, Building.Settings building, boolean preset) {
        this.preset = preset;
        this.menu = menu;
        this.bag = bag;
        this.cargo = cargo;
        this.building = building;
        locked = menu == null ? -100 : menu.lockedSlot();
        this.player = player;
        this.provider = provider;
        this.prices = prices;
        balance = provider.getEmc();
        budget = building == null ? balance : balance.min(BigInteger.valueOf(building.remaining()));
        module = cargo.get(27).is(CreateEmc.MODULE.get()) && (building == null || building.source() == Building.CRAFT);
        original = bag.copy();
        var inputs = new ArrayList<ItemStack>();
        for (int i = PLAYER; i < UPGRADE; i++) {
            var stack = stackAt(i).copy();
            before.add(stack);
            inputs.add(usable(i, stack) ? stack : ItemStack.EMPTY);
        }
        state = new State(inputs, ProcessCredits.read(original, player.registryAccess()));
        planner = new CraftingPlanner(player.level(), prices, provider::hasKnowledge, module, budget);
    }

    // The closed pack uses the same slot order as the menu, without opening a temporary container.
    private ItemStack stackAt(int slot) {
        if (menu != null) return menu.getSlot(slot).getItem();
        if (slot >= STORAGE) return cargo.get(slot - STORAGE);
        if (slot >= ARMOR) return ItemStack.EMPTY;
        return player.getInventory().getItem((slot - PLAYER + 9) % 36);
    }

    private boolean usable(int slot, ItemStack stack) {
        // Never feed equipped, named, enchanted or data-bearing equipment to a generic ingredient.
        if ((building != null || preset) && (stack.isDamageableItem() || stack.isEnchanted() || stack.has(DataComponents.CONTAINER))) return false;
        return (slot < (building == null && !preset ? ARMOR : HOTBAR) || slot >= STORAGE) && slot != locked && !stack.isEmpty()
                && stack.getComponentsPatch().isEmpty() && EnergyBackpack.fits(stack);
    }

    boolean unchanged() {
        if (menu != null && menu.module() != module || !balance.equals(provider.getEmc()) || Prices.of(player) != prices
                || !ItemStack.matches(original, bag)) return false;
        if (preset || module || building != null) for (int i = 0; i < SIZE; i++)
            if (!ItemStack.matches(before.get(i), stackAt(PLAYER + i))) return false;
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
                if (i == locked) continue;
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
            if (insert(slots, remainder, n, PLAYER, building == null && !preset ? ARMOR : HOTBAR) != 0) return false;
        }
        return true;
    }

    int carried(ItemInfo item) {
        int count = 0;
        for (int i = PLAYER; i < UPGRADE; i++) {
            if (!playerSlot(i) && !cargoSlot(i)) continue;
            var stack = before.get(i - PLAYER);
            if (!stack.isEmpty() && ItemInfo.fromStack(stack).equals(item)) count += stack.getCount();
        }
        return count;
    }

    List<ItemStack> packPreset(State plan, Map<ItemInfo, Long> reserved) {
        var left = new LinkedHashMap<>(plan.stock());
        reserved.forEach((item, count) -> left.merge(item, count, Math::addExact));
        var slots = remaining(left);
        return packReturns(slots, left) ? slots : null;
    }

    boolean deliverPreset(State plan, List<ItemStack> slots, int count) {
        if (!preset || count <= 0 || slots == null || !plan.missing().isEmpty() || !plan.blocked().isEmpty()
                || !menu.stillValid(player) || player.containerMenu != menu || !menu.presetView
                || !menu.getCarried().isEmpty() || !unchanged() || !plan.authorized(prices, provider::hasKnowledge)) return false;
        var credits = ProcessCredits.encode(original, player.registryAccess(), plan.balances());
        return commit(new Delivery(plan, slots, ItemStack.EMPTY, count), SHIFT, credits) == count;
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
        if (plan == null || !plan.missing().isEmpty() || plan.cost().compareTo(budget) > 0) return null;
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
                if (i != locked) available += room(before.get(i - PLAYER), sample);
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
        return commit(best, destination, credits);
    }

    private Component refillFailure(ItemInfo target) {
        if (module && !prices.routes(target).isEmpty()) {
            // This diagnostic shares the same work cap as the order and can never commit.
            var preview = planner.supply(state, target, 1, true);
            if (preview == null) return Component.translatable("create_emc.planner.limit");
            if (!preview.blocked().isEmpty()) return Component.translatable(preview.blocked().values().iterator().next().translation());
            if (!preview.missing().isEmpty()) {
                var missing = preview.missing().entrySet().iterator().next();
                var key = missing.getKey();
                var reason = Shortage.of(key, null, prices, true, provider::hasKnowledge);
                return EnergyBackpack.label("missing", key.createStack().getHoverName(), missing.getValue())
                        .append(" · ").append(reason.text(prices, key));
            }
            if (preview.cost().compareTo(budget) <= 0) return Component.translatable("create_emc.planner.space");
        } else if (unit(target) <= 0) {
            if (building.source() == Building.EXCHANGE && prices.exchangeBlocked(target))
                return Shortage.restriction(prices, target).text(prices, target);
            if (building.source() == Building.EXCHANGE && !prices.routes(target).isEmpty())
                return prices.exchange(target) > 0 ? Shortage.UNLEARNED.text(prices, target) : EnergyBackpack.label("preset.disabled");
            return Shortage.of(target, null, prices, module, provider::hasKnowledge).text(prices, target);
        }
        if (building.remaining() == 0) return EnergyBackpack.label("build.exhausted");
        return EnergyBackpack.label(budget.compareTo(balance) < 0 ? "build.cap" : "build.balance");
    }

    void refill(ItemInfo target, int slot, int count) {
        planner.beginDelivery();
        var best = largestDelivery(target, HOTBAR + slot, count);
        if (best == null) {
            player.sendOverlayMessage(refillFailure(target));
            return;
        }
        var credits = ProcessCredits.encode(original, player.registryAccess(), best.plan().balances());
        if (player.containerMenu != player.inventoryMenu || !player.isAlive() || player.hasInfiniteMaterials()
                || player.getData(EnergyBackpack.BACK) != bag || player.getData(EnergyBackpack.BUILD) != building
                || !player.getInventory().getItem(slot).isEmpty() || !unchanged()
                || !best.plan().authorized(prices, provider::hasKnowledge)) return;
        if (commit(best, HOTBAR + slot, credits) == 0) player.sendOverlayMessage(EnergyBackpack.label("failed"));
    }

    private int commit(Delivery best, int destination, CustomData credits) {
        var plan = best.plan();
        var after = balance.subtract(plan.cost());
        provider.setEmc(after);
        if (!provider.getEmc().equals(after)) {
            provider.setEmc(balance);
            return 0;
        }
        for (int i = 0; i < SIZE; i++) {
            if (ItemStack.matches(before.get(i), best.slots().get(i))) continue;
            if (PLAYER + i >= STORAGE) cargo.set(PLAYER + i - STORAGE, best.slots().get(i));
            else if (menu == null) player.getInventory().setItem((i + 9) % 36, best.slots().get(i));
            else menu.getSlot(PLAYER + i).set(best.slots().get(i));
        }
        if (credits.isEmpty()) bag.remove(DataComponents.CUSTOM_DATA);
        else bag.set(DataComponents.CUSTOM_DATA, credits);
        if (building != null) {
            Building.save(bag, cargo);
            player.getInventory().setChanged();
            long remaining = building.remaining() - plan.cost().longValueExact();
            if (plan.cost().signum() > 0) {
                player.setData(EnergyBackpack.BUILD, new Building.Settings(building.slots(), building.count(),
                        building.source(), remaining));
                player.sendOverlayMessage(EnergyBackpack.label("build.spent", plan.cost(), remaining));
            }
        } else {
            menu.saveCargo();
            if (destination == CURSOR) menu.setCarried(best.output());
            else if (destination > 0 && destination < PLAYER) menu.getSlot(destination).set(best.output());
        }
        provider.syncEmc(player);
        if (!plan.made().isEmpty()) {
            if (menu != null) menu.workingUntil = player.tickCount + 30;
            var table = new TransmutationInventory(player);
            for (var made : plan.crafted()) if (prices.exchange(made) > 0) table.handleKnowledge(made);
        }
        EnergyBackpack.updateLook(player);
        return best.count();
    }
}
