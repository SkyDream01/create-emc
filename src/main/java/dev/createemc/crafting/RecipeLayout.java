package dev.createemc.crafting;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.tech.Route;
import java.util.*;
import net.minecraft.world.item.crafting.ShapedRecipe;

/** Static slot positions and display choices live only as long as the planner's recipe index. */
final class RecipeLayout {
    record Slot(Route.Input input, int units, List<Integer> positions) {}

    private final List<Slot> original = new ArrayList<>();
    private final List<Slot> grouped = new ArrayList<>();
    final int gridSize;
    private final boolean flexibleGrid;

    RecipeLayout(Route route) {
        var shape = route.grid() instanceof ShapedRecipe shaped ? shaped.getIngredients() : null;
        gridSize = shape == null ? route.inputs().size() : shape.size();
        flexibleGrid = route.grid() != null && route.inputs().stream().anyMatch(input -> input.choices().size() > 1);
        Map<ItemInfo, Integer> groups = new HashMap<>();
        int position = 0;
        for (var input : route.inputs()) {
            while (shape != null && shape.get(position).isEmpty()) position++;
            var slot = new Slot(input, input.units(), List.of(position++));
            original.add(slot);
            // Combining these inputs cannot change the variant, order of returns or tool wear.
            if (!input.catalyst() && !input.held() && input.ingredient().getCustomIngredient() == null
                    && input.choices().size() == 1 && route.attempts().equals(BigFraction.ONE)) {
                var key = input.choices().getFirst();
                if (!input.container() || Route.remainder(key.createStack()).isEmpty()) {
                    var previous = groups.putIfAbsent(key, grouped.size());
                    if (previous != null) {
                        var old = grouped.get(previous);
                        if (old.units <= Integer.MAX_VALUE - input.units()) {
                            var positions = new ArrayList<>(old.positions);
                            positions.addAll(slot.positions);
                            grouped.set(previous, new Slot(old.input, old.units + input.units(), positions));
                            continue;
                        }
                    }
                } else groups.clear();
            } else if (route.grid() == null) {
                // Keep the order of processing steps across catalysts and returns.
                groups.clear();
            }
            grouped.add(slot);
        }
        if (route.grid() != null) {
            grouped.sort(Comparator.comparingInt(s -> s.input.choices().size()));
            original.sort(Comparator.comparingInt(s -> s.input.choices().size()));
        }
    }

    List<Slot> slots(Map<ItemInfo, Long> stock) {
        // A generic ingredient can also accept a named or otherwise modified stack.
        if (original.size() != grouped.size()) {
            for (var key : stock.keySet()) if (key.hasModifiedComponents()) return original;
        }
        return grouped;
    }

    // A grid slot must use the same variant throughout a run. If e.g. four
    // planks per table do not divide evenly across log types, find the largest
    // stock-only run, then replan its tail with the actual remaining capacities.
    long stockRun(Map<ItemInfo, Long> stock, long batches) {
        if (!flexibleGrid || batches <= 1 || stock.isEmpty()) return 0;
        var slots = slots(stock);
        if (match(slots, stock, batches, true) != null || match(slots, stock, 1, true) == null) return 0;
        long low = 1, high = Math.min(batches - 1, Collections.max(stock.values()));
        while (low < high) {
            long mid = low + (high - low + 1) / 2;
            if (match(slots, stock, mid, true) == null) high = mid - 1;
            else low = mid;
        }
        return low;
    }

    // Compute a preferred assignment only. A recursive supplier, new returns or a later
    // target can still override it. Each unit slot here represents one entire batch run.
    static ItemInfo[] match(List<Slot> slots, Map<ItemInfo, Long> stock, long batches, boolean requireAll) {
        if (stock.isEmpty() || slots.size() < 2 && !requireAll) return null;
        boolean flexible = false;
        for (var slot : slots) if (slot.input.choices().size() > 1) { flexible = true; break; }
        if (!flexible) return null;
        var capacity = new HashMap<ItemInfo, Long>();
        stock.forEach((key, n) -> { if (n >= batches) capacity.put(key, n / batches); });
        var preferred = new ItemInfo[slots.size()];
        var open = new ArrayList<Integer>();
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var input = slot.input;
            if (input.catalyst() || input.held()) continue;
            if (input.choices().size() == 1) {
                var key = input.choices().getFirst();
                if (requireAll && capacity.getOrDefault(key, 0L) < slot.units) return null;
                capacity.computeIfPresent(key, (k, n) -> Math.max(0, n - slot.units));
            } else if (slot.units == 1) open.add(i);
            else if (requireAll) return null;
        }
        var owners = new HashMap<ItemInfo, List<Integer>>();
        for (int i : open) {
            if (!assign(i, slots, preferred, owners, capacity, new HashSet<>()) && requireAll) return null;
        }
        return preferred;
    }

    private static boolean assign(int index, List<Slot> slots, ItemInfo[] preferred,
                                  Map<ItemInfo, List<Integer>> owners, Map<ItemInfo, Long> capacity,
                                  Set<ItemInfo> visited) {
        for (var item : slots.get(index).input.choices()) {
            long available = capacity.getOrDefault(item, 0L);
            if (available == 0 || !visited.add(item)) continue;
            var used = owners.computeIfAbsent(item, ignored -> new ArrayList<>());
            if (used.size() < available) {
                used.add(index);
                preferred[index] = item;
                return true;
            }
            for (int j = 0; j < used.size(); j++) {
                if (assign(used.get(j), slots, preferred, owners, capacity, visited)) {
                    used.set(j, index);
                    preferred[index] = item;
                    return true;
                }
            }
        }
        return false;
    }
}
