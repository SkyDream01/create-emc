package dev.createemc.crafting;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.emc.Knowledge;
import dev.createemc.tech.*;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

public final class CraftingPlanner {
    private final Prices prices;
    private static final int MAX_WORK = 4096;

    private final ServerLevel level;
    private final Predicate<ItemInfo> learned;
    private final boolean hasModule;
    private final BigInteger budget;
    private int work;
    private int workFloor;
    private int frames;
    private Set<ItemInfo> reachable;

    public CraftingPlanner restrictTo(Set<ItemInfo> reachable) {
        this.reachable = reachable;
        return this;
    }

    public CraftingPlanner(ServerLevel level, Prices prices, Predicate<ItemInfo> learned, boolean hasModule, BigInteger budget) {
        this.level = level;
        this.prices = prices;
        this.learned = learned;
        this.hasModule = hasModule;
        this.budget = budget;
    }

    public static final class State {
        // Every branch of the search refers to the same original crate snapshot.
        private final List<ItemStack> initialItems;
        private final Map<ItemInfo, BigFraction> initialBalances;
        private final Map<ItemInfo, Long> stock;
        private final Map<ItemInfo, Long> missing;
        private final Set<ItemInfo> crafted;
        private BigInteger cost;
        private int technology;
        public int technology() { return technology; }
        private BigFraction fees = BigFraction.ZERO;
        private BigFraction fuel = BigFraction.ZERO;
        private final Map<ItemInfo, BigFraction> balances = new HashMap<>();
        private final Map<ItemInfo, Long> bought = new LinkedHashMap<>();
        private final Map<ItemInfo, Long> made = new LinkedHashMap<>();
        private final Map<ItemInfo, Long> materials = new LinkedHashMap<>();

        public Map<ItemInfo, BigFraction> balances() { return Collections.unmodifiableMap(balances); }
        public Map<ItemInfo, Long> bought() { return Collections.unmodifiableMap(bought); }
        public Map<ItemInfo, Long> made() { return Collections.unmodifiableMap(made); }
        public Map<ItemInfo, Long> materials() { return Collections.unmodifiableMap(materials); }
        public BigInteger fuel() { return Route.ceil(fuel); }
        public boolean matchesInputs(List<ItemStack> inventory, Map<ItemInfo, BigFraction> credits) {
            if (inventory.size() != initialItems.size() || !credits.equals(initialBalances)) return false;
            for (int i = 0; i < inventory.size(); i++) {
                if (!ItemStack.matches(initialItems.get(i), inventory.get(i))) return false;
            }
            return true;
        }
        private final long[] unexpanded;

        public State(List<ItemStack> inventory) {
            this(inventory, Map.of());
        }

        public State(List<ItemStack> inventory, Map<ItemInfo, BigFraction> credits) {
            initialItems = inventory;
            initialBalances = Map.copyOf(credits);
            balances.putAll(credits);
            stock = new LinkedHashMap<>();
            missing = new LinkedHashMap<>();
            crafted = new LinkedHashSet<>();
            cost = BigInteger.ZERO;
            unexpanded = new long[Rules.depth.get() + 1];
            for (ItemStack stack : inventory) {
                if (!stack.isEmpty()) add(ItemInfo.fromStack(stack), stack.getCount());
            }
        }

        private State(State original) {
            initialItems = original.initialItems;
            initialBalances = original.initialBalances;
            stock = new LinkedHashMap<>(original.stock);
            missing = new LinkedHashMap<>(original.missing);
            crafted = new LinkedHashSet<>(original.crafted);
            cost = original.cost;
            technology = original.technology;
            fees = original.fees;
            fuel = original.fuel;
            balances.putAll(original.balances);
            bought.putAll(original.bought);
            made.putAll(original.made);
            materials.putAll(original.materials);
            unexpanded = original.unexpanded.clone();
        }

        public Map<ItemInfo, Long> stock() { return Collections.unmodifiableMap(stock); }
        public Map<ItemInfo, Long> missing() { return Collections.unmodifiableMap(missing); }
        public Set<ItemInfo> crafted() { return Collections.unmodifiableSet(crafted); }
        public BigInteger cost() { return cost.add(Route.ceil(fees)); }

        public void addStack(ItemStack stack) {
            if (!stack.isEmpty()) add(ItemInfo.fromStack(stack), stack.getCount());
        }

        public long useDurability(Predicate<ItemStack> predicate, long uses) {
            if (uses <= 0) return 0;
            long remaining = uses;
            for (ItemInfo item : List.copyOf(stock.keySet())) {
                if (remaining == 0) break;
                ItemStack tool = item.createStack();
                if (!tool.isDamageableItem() || !predicate.test(tool)) continue;
                int durability = tool.getMaxDamage() - tool.getDamageValue();
                if (durability <= 0) continue;
                long broken = Math.min(stock.getOrDefault(item, 0L), remaining / durability);
                remaining -= take(item, broken) * durability;
                if (remaining > 0 && remaining < durability && take(item, 1) == 1) {
                    tool.setDamageValue(tool.getDamageValue() + (int) remaining);
                    addStack(tool);
                    remaining = 0;
                }
            }
            return uses - remaining;
        }

        public long takeMatching(Predicate<ItemStack> predicate, long count) {
            long remaining = count;
            for (var iterator = stock.entrySet().iterator(); iterator.hasNext() && remaining > 0;) {
                var entry = iterator.next();
                if (!predicate.test(entry.getKey().createStack())) continue;
                long taken = Math.min(remaining, entry.getValue());
                if (taken == entry.getValue()) iterator.remove();
                else entry.setValue(entry.getValue() - taken);
                remaining -= taken;
            }
            return count - remaining;
        }

        private long take(ItemInfo item, long count) {
            long available = stock.getOrDefault(item, 0L);
            long taken = Math.min(count, available);
            if (available == taken) stock.remove(item);
            else stock.put(item, available - taken);
            return taken;
        }

        private void add(ItemInfo item, long count) {
            stock.merge(item, count, CraftingPlanner::sum);
        }

        private long shortage() {
            return missing.values().stream().reduce(0L, CraftingPlanner::sum);
        }

        public boolean improvesOn(State other) {
            if (other == null) return true;
            // A dependency left unresolved near the output hides more of the recipe tree.
            int expansionOrder = Arrays.compare(unexpanded, other.unexpanded);
            if (expansionOrder != 0) return expansionOrder < 0;
            int missingOrder = Long.compare(shortage(), other.shortage());
            return missingOrder < 0 || missingOrder == 0 && cost().compareTo(other.cost()) < 0;
        }

        private boolean addsNoShortageOrCost(State initial) {
            return Arrays.equals(unexpanded, initial.unexpanded) && missing.equals(initial.missing) && cost().equals(initial.cost());
        }
    }

    public State acquire(State initial, ItemStack target, long count, boolean forecast) {
        if (count < 0 || target.isEmpty()) return null;
        if (count == 0) return new State(initial);
        work = MAX_WORK;
        workFloor = 0;
        return acquireInBatches(new State(initial), ItemInfo.fromStack(target), count, forecast, Set.of());
    }

    // Request new units. Existing copies may neither satisfy the order nor feed a circular recipe.
    public State supply(State initial, ItemInfo target, long count, boolean forecast) {
        if (count <= 0) return null;
        var trial = new State(initial);
        long reserved = trial.take(target, Long.MAX_VALUE);
        work = MAX_WORK;
        workFloor = 0;
        State result = acquireInBatches(trial, target, count, forecast, Set.of());
        if (result != null && reserved > 0) result.add(target, reserved);
        return result;
    }

    public State craftOnce(State initial, ItemStack target) {
        return craftOnce(initial, target, false);
    }

    public State previewCraft(State initial, ItemStack target) {
        return craftOnce(initial, target, true);
    }

    private State craftOnce(State initial, ItemStack target, boolean forecast) {
        if (target.isEmpty()) return null;
        work = MAX_WORK;
        workFloor = 0;
        ItemInfo item = ItemInfo.fromStack(target);
        long existing = initial.stock.getOrDefault(item, 0L);
        State best = searchRecipes(initial, item, 1, forecast, Set.of(),
                output -> output.stock.getOrDefault(item, 0L) > existing ? output : null);
        long unit = prices.exchange(item);
        if (hasModule && unit > 0 && knows(initial, item)) {
            State direct = new State(initial);
            direct.cost = direct.cost.add(BigInteger.valueOf(unit));
            direct.add(item, 1);
            direct.bought.merge(item, 1L, CraftingPlanner::sum);
            if ((forecast || direct.cost().compareTo(budget) <= 0) && direct.improvesOn(best)) return direct;
        }
        return best;
    }

    public boolean knows(State state, ItemInfo item) {
        return learned.test(item) || state.crafted.contains(Knowledge.persistent(item));
    }

    private State acquireInBatches(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path) {
        return acquireIngredient(state, target, count, forecast, path, Function.identity());
    }

    private State acquireIngredient(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path,
                                    Function<State, State> complete) {
        // Continuations also recurse across sibling slots and repeated batches.
        if (frames >= 96) return null;
        frames++;
        try {
            return choose(state, target, count, forecast, path, complete);
        } finally {
            frames--;
        }
    }

    private State choose(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path,
                         Function<State, State> complete) {
        long needed = count - state.take(target, count);
        if (needed == 0) return complete.apply(state);
        if (!forecast && reachable != null && !reachable.contains(target) && !knows(state, target)) return null;
        State best = null;
        long unit = prices.exchange(target);
        if (unit > 0 && knows(state, target)) {
            State purchase = new State(state);
            purchase.cost = purchase.cost.add(BigInteger.valueOf(unit).multiply(BigInteger.valueOf(needed)));
            purchase.bought.merge(target, needed, CraftingPlanner::sum);
            if (forecast || purchase.cost().compareTo(budget) <= 0) best = complete.apply(purchase);
        }
        if (!path.contains(target) && hasModule && (best == null || !best.addsNoShortageOrCost(state))) {
            State result = searchRecipes(state, target, needed, forecast, path, produced -> {
                long left = needed - produced.take(target, needed);
                if (left == 0) return complete.apply(produced);
                // A just learned output may supply the remainder without repeating a large recipe tree.
                if (left >= needed || --work <= workFloor || needed > 128 && !knows(produced, target)) return null;
                return acquireIngredient(produced, target, left, forecast, path, complete);
            });
            if (result != null && result.improvesOn(best)) best = result;
        }
        if (best != null || path.contains(target)) return best;
        State missing = recordShortage(state, target, needed, forecast, path.size());
        return missing == null ? null : complete.apply(missing);
    }

    private State recordShortage(State state, ItemInfo target, long count, boolean forecast, int depth) {
        if (!forecast) return null;
        state.missing.merge(target, count, CraftingPlanner::sum);
        if (hasModule && !recipesFor(target).isEmpty()) state.unexpanded[depth] = sum(state.unexpanded[depth], count);
        return state;
    }

    private State searchRecipes(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path,
                                Function<State, State> complete) {
        if (!hasModule || work <= workFloor || path.size() >= Rules.depth.get()) return null;
        var recipes = recipesFor(target);
        if (recipes.isEmpty()) return null;
        Set<ItemInfo> ingredientsPath = new HashSet<>(path);
        ingredientsPath.add(target);
        State best = null;
        int inheritedFloor = workFloor;
        boolean learnFirst = prices.exchange(target) > 0 && !knows(state, target);
        for (int index = 0; index < recipes.size() && work > inheritedFloor; index++) {
            work--;
            Route option = recipes.get(index);
            int outputCount = option.count();
            long batches = count / outputCount + (count % outputCount == 0 ? 0 : 1);

            // Leave room to try another recipe when the first has many ingredient combinations.
            workFloor = inheritedFloor + Math.min((recipes.size() - index - 1) * 32, (work - inheritedFloor) / 2);
            try {
                State candidate = run(state, option, target, batches, forecast, ingredientsPath, complete);
                if (candidate != null && candidate.addsNoShortageOrCost(state)) return candidate;
                if (candidate != null && candidate.improvesOn(best)) best = candidate;
                if (batches > 1 && (learnFirst || candidate == null || candidate.shortage() > state.shortage())) {
                    State single = run(state, option, target, 1, forecast, ingredientsPath, complete);
                    if (single != null && single.addsNoShortageOrCost(state)) return single;
                    if (single != null && single.improvesOn(best)) best = single;
                }
            } finally {
                workFloor = inheritedFloor;
            }
        }
        return best;
    }

    private List<Route> recipesFor(ItemInfo target) {
        return prices.routes(target);
    }

    private State run(State state, Route route, ItemInfo target, long batches, boolean forecast,
                      Set<ItemInfo> path, Function<State, State> complete) {
        if (route.grid() != null) return fillGrid(state, route.grid(), target, batches, forecast, path, complete);
        if (batches > Long.MAX_VALUE / route.count()) return null;
        State trial = new State(state);
        trial.technology |= route.required();
        for (Route.Charge charge : route.charges()) {
            BigFraction amount = charge.amount().multiply(batches).multiply(route.attempts());
            Route.Source source = null;
            BigFraction bestFee = null;
            for (var candidate : charge.options()) {
                long price = candidate.value(prices::value);
                BigFraction need = amount;
                if (candidate.item() != null) need = need.subtract(trial.balances.getOrDefault(candidate.item(), BigFraction.ZERO))
                        .subtract(new BigFraction(trial.stock.getOrDefault(candidate.item(), 0L)));
                if (need.compareTo(BigFraction.ZERO) > 0 && price < 0) continue;
                BigFraction fee = need.compareTo(BigFraction.ZERO) <= 0 ? BigFraction.ZERO : need.multiply(price);
                if (bestFee == null || fee.compareTo(bestFee) < 0) {
                    source = candidate;
                    bestFee = fee;
                }
            }
            if (source == null) return null;
            long unit = source.value(prices::value);
            if (unit == 0) continue;
            if (source.item() != null) {
                BigFraction owed = amount.subtract(trial.balances.getOrDefault(source.item(), BigFraction.ZERO));
                if (owed.compareTo(BigFraction.ZERO) > 0) {
                    long taken = trial.take(source.item(), Route.ceil(owed).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());
                    if (taken > 0) {
                        trial.materials.merge(source.item(), taken, CraftingPlanner::sum);
                        if (source.empty() != null) trial.add(source.empty(), taken);
                        owed = owed.subtract(new BigFraction(taken));
                    }
                }
                if (owed.compareTo(BigFraction.ZERO) < 0) trial.balances.put(source.item(), owed.negate());
                else trial.balances.remove(source.item());
                amount = owed.compareTo(BigFraction.ZERO) > 0 ? owed : BigFraction.ZERO;
            }
            BigFraction fee = amount.multiply(unit);
            trial.fees = trial.fees.add(fee);
            if (charge.heat()) trial.fuel = trial.fuel.add(fee);
        }
        if (!forecast && trial.cost().compareTo(budget) > 0) return null;
        return processSlot(trial, route, batches, forecast, path, 0, complete);
    }

    private State processSlot(State state, Route route, long batches, boolean forecast, Set<ItemInfo> path,
                              int index, Function<State, State> complete) {
        if (--work <= workFloor) return null;
        if (index == route.inputs().size()) {
            if (route.returned() != null) {
                if (batches > Long.MAX_VALUE / route.returnedCount()) return null;
                state.add(route.returned(), route.returnedCount() * batches);
            }
            produce(state, route.output(), route.count() * batches);
            return complete.apply(state);
        }
        Route.Input input = route.inputs().get(index);
        if (batches > Long.MAX_VALUE / input.units()) return null;
        long needed = input.catalyst() ? 1 : batches * input.units();
        Set<ItemInfo> choices = new LinkedHashSet<>();
        for (ItemInfo stock : state.stock.keySet()) if (input.ingredient().test(stock.createStack())) choices.add(stock);
        choices.addAll(input.choices());
        State best = null;
        for (ItemInfo item : choices) {
            if (work <= workFloor) break;
            State trial = new State(state);
            if (!route.attempts().equals(BigFraction.ONE) && !input.catalyst()) {
                BigFraction unit = input.unitCost(item, prices::value);
                if (unit == null && forecast) {
                    trial.missing.merge(item, needed, CraftingPlanner::sum);
                    State missing = processSlot(trial, route, batches, true, path, index + 1, complete);
                    if (missing != null && missing.improvesOn(best)) best = missing;
                }
                if (unit == null) continue;
                trial.fees = trial.fees.add(route.attempts().subtract(BigFraction.ONE).multiply(needed).multiply(unit));
                if (!forecast && trial.cost().compareTo(budget) > 0) continue;
            }
            var tool = item.createStack();
            boolean wear = input.held() && !input.catalyst() && tool.isDamageableItem();
            int remaining = tool.getMaxDamage() - tool.getDamageValue();
            if (wear && remaining <= 0) continue;
            long copies = wear ? Math.ceilDiv(needed, remaining) : needed;
            State candidate = acquireIngredient(trial, item, copies, forecast, path, supplied -> {
                if (input.catalyst()) supplied.add(item, 1);
                else {
                    supplied.materials.merge(item, copies, CraftingPlanner::sum);
                    if (wear && needed % remaining != 0) {
                        var worn = tool.copy();
                        worn.setDamageValue(tool.getDamageValue() + (int)(needed % remaining));
                        supplied.addStack(worn);
                    } else if (!wear && input.container()) {
                        var returned = Route.remainder(tool);
                        if (!returned.isEmpty()) supplied.add(ItemInfo.fromStack(returned), multiply(needed, returned.getCount()));
                    }
                }
                return processSlot(supplied, route, batches, forecast, path, index + 1, complete);
            });
            if (candidate == null) continue;
            if (candidate.addsNoShortageOrCost(state)) return candidate;
            if (candidate.improvesOn(best)) best = candidate;
        }
        return best;
    }

    private void produce(State state, ItemInfo target, long amount) {
        state.add(target, amount);
        state.made.merge(target, amount, CraftingPlanner::sum);
        if (prices.value(target) > 0 && !knows(state, target)) state.crafted.add(Knowledge.persistent(target));
    }

    private static List<Optional<Ingredient>> ingredientsOf(CraftingRecipe recipe) {
        return switch (recipe) {
            case ShapedRecipe shaped -> shaped.getIngredients();
            default -> recipe.placementInfo().ingredients().stream().map(Optional::of).toList();
        };
    }

    private State fillGrid(State state, CraftingRecipe recipe, ItemInfo target, long batches, boolean forecast,
                           Set<ItemInfo> path, Function<State, State> complete) {
        var ingredients = ingredientsOf(recipe);
        if (ingredients.isEmpty()) return null;
        List<ItemStack> grid = new ArrayList<>(Collections.nCopies(ingredients.size(), ItemStack.EMPTY));
        List<Integer> occupied = new ArrayList<>();
        long[] choices = new long[ingredients.size()];
        for (int slot = 0; slot < ingredients.size(); slot++) {
            if (ingredients.get(slot).isEmpty()) continue;
            Ingredient ingredient = ingredients.get(slot).orElseThrow();
            var custom = ingredient.getCustomIngredient();
            choices[slot] = custom == null ? ingredient.getValues().size() : custom.items().count();
            occupied.add(slot);
        }
        if (occupied.isEmpty()) return null;
        occupied.sort(Comparator.comparingLong(slot -> choices[slot]));
        return fillSlot(state, recipe, target, batches, forecast, path, ingredients, occupied, grid, 0, complete);
    }

    private State fillSlot(State state, CraftingRecipe recipe, ItemInfo target, long batches, boolean forecast,
                           Set<ItemInfo> path, List<Optional<Ingredient>> ingredients,
                           List<Integer> occupied, List<ItemStack> grid, int index,
                           Function<State, State> complete) {
        if (work <= workFloor) return null;
        work--;
        if (index == occupied.size()) {
            State output = finish(state, recipe, target, grid, batches);
            return output == null ? null : complete.apply(output);
        }

        int slot = occupied.get(index);
        Ingredient ingredient = ingredients.get(slot).orElseThrow();
        Set<ItemInfo> options = new LinkedHashSet<>();
        state.stock.keySet().stream().filter(item -> ingredient.test(item.createStack())).forEach(options::add);
        for (ItemStack stack : ingredient.display().resolveForStacks(SlotDisplayContext.fromLevel(level))) {
            if (!stack.isEmpty() && ingredient.test(stack)) options.add(ItemInfo.fromStack(stack));
        }

        State best = null;
        for (ItemInfo option : options) {
            if (work <= workFloor) break;
            State finished = acquireIngredient(new State(state), option, batches, forecast, path, supplied -> {
                grid.set(slot, option.createStack());
                return fillSlot(supplied, recipe, target, batches, forecast, path, ingredients, occupied, grid, index + 1, complete);
            });
            if (finished == null) continue;
            if (finished.addsNoShortageOrCost(state)) return finished;
            if (finished.improvesOn(best)) best = finished;
        }
        return best;
    }

    private State finish(State state, CraftingRecipe recipe, ItemInfo target, List<ItemStack> grid, long batches) {
        int width = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : Math.min(3, grid.size());
        int height = (grid.size() + width - 1) / width;
        List<ItemStack> inputItems = new ArrayList<>(width * height);
        for (ItemStack stack : grid) inputItems.add(stack.copy());
        while (inputItems.size() < width * height) inputItems.add(ItemStack.EMPTY);
        CraftingInput input = CraftingInput.of(width, height, inputItems);
        if (!recipe.matches(input, level)) return null;
        ItemStack output = recipe.assemble(input);
        if (output.isEmpty() || !target.equals(ItemInfo.fromStack(output))) return null;

        var remainders = recipe.getRemainingItems(input);
        for (ItemStack remainder : remainders) {
            if (!remainder.isEmpty()) state.add(ItemInfo.fromStack(remainder), multiply(batches, remainder.getCount()));
        }
        for (ItemStack used : grid) if (!used.isEmpty()) state.materials.merge(ItemInfo.fromStack(used), batches, CraftingPlanner::sum);
        produce(state, target, multiply(output.getCount(), batches));
        return state;
    }

    private static long sum(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static long multiply(long left, long right) {
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }
}
