package dev.createemc.crafting;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.emc.Knowledge;
import dev.createemc.tech.*;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.ShapedRecipe;

public final class CraftingPlanner {
    private final Prices prices;
    private static final int MAX_WORK = 4096;

    private final ServerLevel level;
    private final Predicate<ItemInfo> learned;
    private final boolean hasModule;
    private final BigInteger budget;
    private int work;
    private int workFloor;
    private int orderWork = -1;
    private int frames;
    private int cuts;
    private int cycles;
    private int reached;
    private Request failedRequest;
    private BigInteger bestCost;
    private boolean estimate;
    private boolean noSpace;
    private State rejected;
    private Predicate<State> fits;
    // Price/knowledge observations never outlive a single request. Layouts contain
    // only static recipe data and are discarded with the Prices-bound planner.
    private final Map<ItemInfo, Long> quotes = new HashMap<>();
    private final Map<ItemInfo, Boolean> knowledge = new HashMap<>();
    private final Map<Route, RecipeLayout> layouts = new IdentityHashMap<>();

    public enum Problem {
        CYCLE, LIMIT, SPACE;

        public String translation() {
            return "create_emc.planner." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }
    // Several material and packing probes may be needed for a single backpack click.
    // Keep one aggregate cap for that click in addition to the per-search ceiling.
    public void beginDelivery() { orderWork = MAX_WORK * 2; }

    public boolean noSpace() { return noSpace; }
    public int reached() { return reached; }
    public Request failedRequest() { return failedRequest; }

    // Damage counts uses. All other requests consume exact, component-sensitive units.
    public record Request(ItemInfo item, long count, boolean damage) {}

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
        private final Map<ItemInfo, Problem> blocked = new LinkedHashMap<>();
        private final Set<ItemInfo> purchases = new HashSet<>();
        private Prices quote;
        private boolean preview;

        public Map<ItemInfo, Problem> blocked() { return Collections.unmodifiableMap(blocked); }
        public boolean authorized(Prices current, Predicate<ItemInfo> learned) {
            return !preview && (quote == null || quote == current) && purchases.stream().allMatch(learned);
        }

        private final Set<ItemInfo> crafted;
        private BigInteger cost;
        private int technology;
        public int technology() { return technology; }
        private BigFraction fees = BigFraction.ZERO;
        private BigFraction fuel = BigFraction.ZERO;
        private final Map<ItemInfo, BigFraction> balances = new HashMap<>();
        private final Map<ItemInfo, Long> bought = new LinkedHashMap<>();
        private long targetBatches;
        public long targetBatches() { return targetBatches; }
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
            blocked.putAll(original.blocked);
            purchases.addAll(original.purchases);
            quote = original.quote;
            preview = original.preview;
            crafted = new LinkedHashSet<>(original.crafted);
            cost = original.cost;
            technology = original.technology;
            fees = original.fees;
            fuel = original.fuel;
            balances.putAll(original.balances);
            bought.putAll(original.bought);
            made.putAll(original.made);
            targetBatches = original.targetBatches;
            materials.putAll(original.materials);
            unexpanded = original.unexpanded.clone();
        }

        public Map<ItemInfo, Long> stock() { return Collections.unmodifiableMap(stock); }
        public Map<ItemInfo, Long> missing() { return Collections.unmodifiableMap(missing); }
        public Set<ItemInfo> crafted() { return Collections.unmodifiableSet(crafted); }
        public BigInteger cost() { return fees.equals(BigFraction.ZERO) ? cost : cost.add(Route.ceil(fees)); }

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

        public long take(ItemInfo item, long count) {
            long available = stock.getOrDefault(item, 0L);
            long taken = Math.min(count, available);
            if (taken == 0) return 0;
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
            if (missing.isEmpty() != other.missing.isEmpty()) return missing.isEmpty();
            if (blocked.isEmpty() != other.blocked.isEmpty()) return blocked.isEmpty();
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

    // The execution pass never assumes a missing input. Only if it finds no complete
    // route does a forecast spend a second bounded pass explaining the shortage.
    private State search(boolean forecast, Predicate<State> fits, Function<Boolean, State> solve) {
        quotes.clear();
        knowledge.clear();
        this.fits = fits;
        estimate = forecast;
        cuts = cycles = reached = workFloor = 0;
        bestCost = null;
        failedRequest = null;
        rejected = null;
        noSpace = false;
        work = MAX_WORK;
        State result = solve.apply(false);
        if (result != null || !forecast) return result;
        if (rejected != null) return rejected;
        work = MAX_WORK;
        return solve.apply(true);
    }

    private boolean affordable(State state) {
        if (bestCost != null && state.cost().compareTo(bestCost) >= 0) return false;
        return estimate || state.cost().compareTo(budget) <= 0;
    }

    private State deliver(State state, ItemInfo target) {
        state.quote = prices;
        state.preview |= estimate;
        if (state.missing.isEmpty()) {
            if (!affordable(state)) return null;
            if (!fits.test(state)) {
                noSpace = true;
                if (estimate) {
                    state.blocked.put(target, Problem.SPACE);
                    if (state.improvesOn(rejected)) rejected = state;
                }
                return null;
            }
            bestCost = state.cost();
        }
        return state;
    }

    public State acquire(State initial, ItemStack target, long count, boolean forecast) {
        if (count < 0 || target.isEmpty()) return null;
        if (count == 0) return acquireAll(initial, List.of(), forecast, s -> true);
        return acquireAll(initial, List.of(new Request(ItemInfo.fromStack(target), count, false)), forecast, s -> true);
    }

    public State acquireAll(State initial, List<Request> requests, boolean forecast, Predicate<State> fits) {
        record Key(ItemInfo item, boolean damage) {}
        var totals = new LinkedHashMap<Key, Long>();
        for (var request : requests) {
            if (request.count <= 0) return null;
            var key = new Key(request.item, request.damage);
            long previous = totals.getOrDefault(key, 0L);
            if (request.count > Long.MAX_VALUE - previous) return null;
            totals.put(key, previous + request.count);
        }
        var goals = new ArrayList<Request>();
        totals.forEach((key, n) -> goals.add(new Request(key.item, n, key.damage)));
        if (goals.isEmpty()) {
            var unchanged = new State(initial);
            unchanged.preview |= forecast;
            return fits.test(unchanged) ? unchanged : null;
        }
        return search(forecast, fits, explain -> goals(new State(initial), goals, 0, explain));
    }

    private State goals(State state, List<Request> goals, int index, boolean explain) {
        while (index < goals.size()) {
            var goal = goals.get(index);
            if (index >= reached) {
                reached = index;
                failedRequest = goal;
            }
            var tool = goal.damage ? goal.item.createStack() : ItemStack.EMPTY;
            int life = goal.damage ? tool.getMaxDamage() - tool.getDamageValue() : 1;
            if (life <= 0 || goal.damage && !tool.isDamageableItem()) return null;
            long count = Math.ceilDiv(goal.count, life);
            // Long checklists of independent leaves do not need a Java frame per entry.
            if (!hasModule || recipesFor(goal.item).isEmpty() || state.stock.getOrDefault(goal.item, 0L) >= count) {
                long needed = count - state.take(goal.item, count);
                if (needed > 0 && !buy(state, goal.item, needed)) {
                    if (!explain) return null;
                    shortage(state, goal.item, needed, 0, null);
                }
                returnTool(state, tool, goal.count % life);
                index++;
                continue;
            }
            int next = index + 1;
            State result = acquireIngredient(state, goal.item, count, explain, Set.of(), supplied -> {
                returnTool(supplied, tool, goal.count % life);
                return goals(supplied, goals, next, explain);
            });
            if (result != null || !explain) return result;
            // A frame or work limit must never make the unvisited tail appear free.
            for (int i = index; i < goals.size(); i++) {
                var unresolved = goals.get(i);
                shortage(state, unresolved.item, unresolved.count, 0, Problem.LIMIT);
            }
            return state;
        }
        return deliver(state, goals.getLast().item);
    }

    private static void returnTool(State state, ItemStack tool, long wear) {
        if (wear == 0) return;
        var worn = tool.copy();
        worn.setDamageValue(worn.getDamageValue() + (int) wear);
        state.addStack(worn);
    }

    // An order asks for new units. Neither the order nor a circular recipe may eat old copies.
    public State supply(State initial, ItemInfo target, long count, boolean forecast) {
        return supply(initial, target, count, forecast, s -> true);
    }

    public State supply(State initial, ItemInfo target, long count, boolean forecast, Predicate<State> fits) {
        return supply(initial, target, count, forecast, fits, false);
    }

    // In-crate delivery must pack the requested units together with all surplus and returns.
    public State stock(State initial, ItemInfo target, int count, boolean forecast, Predicate<State> fits) {
        return supply(initial, target, count, forecast, fits, true);
    }

    private State supply(State initial, ItemInfo target, long count, boolean forecast, Predicate<State> fits, boolean store) {
        if (count <= 0) return null;
        return search(forecast, fits, explain -> {
            var trial = new State(initial);
            long reserved = trial.take(target, Long.MAX_VALUE);
            return acquireIngredient(trial, target, count, explain, Set.of(), supplied -> {
                if (reserved > 0) supplied.add(target, reserved);
                if (store) supplied.add(target, count);
                return deliver(supplied, target);
            });
        });
    }

    public State craftOnce(State initial, ItemStack target) {
        return craftOnce(initial, target, false, s -> true);
    }

    public State previewCraft(State initial, ItemStack target) {
        return craftOnce(initial, target, true, s -> true);
    }

    public State craftOnce(State initial, ItemStack target, boolean forecast, Predicate<State> fits) {
        if (target.isEmpty() || !hasModule) return null;
        ItemInfo item = ItemInfo.fromStack(target);
        return search(forecast, fits, explain -> {
            var trial = new State(initial);
            long reserved = trial.take(item, Long.MAX_VALUE);
            Function<State, State> complete = output -> {
                if (output.stock.getOrDefault(item, 0L) == 0) return null;
                if (reserved > 0) output.add(item, reserved);
                return deliver(output, item);
            };
            State best = searchRecipes(trial, item, 1, explain, Set.of(), complete);
            // Prefer the whole recipe batch on a tie. A direct quote remains available
            // even if the recipe search used up its branch budget.
            if (buy(trial, item, 1)) {
                trial.add(item, 1);
                State direct = complete.apply(trial);
                if (direct != null && direct.improvesOn(best)) return direct;
            }
            if (best == null && explain && !recipesFor(item).isEmpty() && (cuts > 0 || cycles > 0)) {
                shortage(trial, item, 1, 0, cuts > 0 ? Problem.LIMIT : Problem.CYCLE);
                return trial;
            }
            return best;
        });
    }

    private long exchange(ItemInfo item) {
        return quotes.computeIfAbsent(item, prices::exchange);
    }

    private boolean knows(State state, ItemInfo item) {
        return knowledge.computeIfAbsent(item, learned::test)
                || !state.crafted.isEmpty() && state.crafted.contains(Knowledge.persistent(item));
    }

    private boolean buy(State state, ItemInfo item, long count) {
        long unit = exchange(item);
        if (unit <= 0 || !knows(state, item)) return false;
        BigInteger amount = BigInteger.valueOf(unit).multiply(BigInteger.valueOf(count));
        var total = state.cost().add(amount);
        if (!estimate && total.compareTo(budget) > 0 || bestCost != null && total.compareTo(bestCost) >= 0) return false;
        state.cost = state.cost.add(amount);
        state.bought.merge(item, count, CraftingPlanner::sum);
        if (!state.crafted.contains(item)) state.purchases.add(item);
        return true;
    }

    private boolean step() {
        if (work <= workFloor || orderWork == 0) {
            cuts++;
            return false;
        }
        work--;
        if (orderWork > 0) orderWork--;
        return true;
    }

    private State acquireIngredient(State state, ItemInfo target, long count, boolean explain, Set<ItemInfo> path,
                                    Function<State, State> complete) {
        if (frames >= 96) {
            cuts++;
            return null;
        }
        if (!affordable(state)) return null;
        frames++;
        try {
            long needed = count - state.take(target, count);
            if (needed == 0) return complete.apply(state);
            if (!explain && reachable != null && !reachable.contains(target) && !knows(state, target)) return null;
            boolean loop = path.contains(target);
            boolean expand = !loop && hasModule && !recipesFor(target).isEmpty();
            State best = null;
            if (exchange(target) > 0 && knows(state, target)) {
                State purchase = expand || explain ? new State(state) : state;
                if (buy(purchase, target, needed)) best = complete.apply(purchase);
            }
            if (loop) {
                if (best == null) cycles++;
                return best;
            }
            int beforeCuts = cuts;
            int beforeCycles = cycles;
            if (expand && affordable(state)) {
                State result = searchRecipes(state, target, needed, explain, path, produced -> {
                    long left = needed - produced.take(target, needed);
                    if (left == 0) return complete.apply(produced);
                    if (left >= needed || !step()) return null;
                    return acquireIngredient(produced, target, left, explain, path, complete);
                });
                if (result != null && result.improvesOn(best)) best = result;
            }
            if (best != null || !explain) return best;
            shortage(state, target, needed, path.size(), cuts != beforeCuts ? Problem.LIMIT
                    : cycles != beforeCycles ? Problem.CYCLE : null);
            return complete.apply(state);
        } finally {
            frames--;
        }
    }

    private void shortage(State state, ItemInfo target, long count, int depth, Problem problem) {
        state.missing.merge(target, count, CraftingPlanner::sum);
        if (problem != null) state.blocked.put(target, problem);
        if (hasModule && !recipesFor(target).isEmpty()) state.unexpanded[depth] = sum(state.unexpanded[depth], count);
    }

    private State searchRecipes(State state, ItemInfo target, long count, boolean explain, Set<ItemInfo> path,
                                Function<State, State> complete) {
        var recipes = recipesFor(target);
        if (recipes.isEmpty()) return null;
        if (path.size() >= Rules.depth.get()) {
            cuts++;
            return null;
        }
        Set<ItemInfo> ingredientsPath = new HashSet<>(path);
        ingredientsPath.add(target);
        State best = null;
        int inheritedFloor = workFloor;
        boolean learnFirst = exchange(target) > 0 && !knows(state, target);
        for (int index = 0; index < recipes.size() && affordable(state) && step(); index++) {
            Route option = recipes.get(index);
            long batches = Math.ceilDiv(count, option.count());
            // Keep alternatives reachable even if a conversion loop has a very wide subtree.
            workFloor = inheritedFloor + Math.min((recipes.size() - index - 1) * 32, (work - inheritedFloor) / 2);
            try {
                long stocked = layouts.computeIfAbsent(option, RecipeLayout::new).stockRun(state.stock, batches);
                if (stocked > 0 && step()) {
                    var split = run(state, option, stocked, explain, ingredientsPath, complete);
                    if (split != null && split.addsNoShortageOrCost(state)) return split;
                    if (split != null && split.improvesOn(best)) best = split;
                }
                State candidate = run(state, option, batches, explain, ingredientsPath, complete);
                if (candidate != null && candidate.addsNoShortageOrCost(state)) return candidate;
                if (candidate != null && candidate.improvesOn(best)) best = candidate;
                if (batches <= 1 || !affordable(state)) continue;
                // Split at a real inventory boundary instead of recursing once per item.
                long partial = partialBatches(state, option, batches);
                if (partial > 1 && partial != stocked && step()) {
                    var split = run(state, option, partial, explain, ingredientsPath, complete);
                    if (split != null && split.addsNoShortageOrCost(state)) return split;
                    if (split != null && split.improvesOn(best)) best = split;
                }
                boolean retry = batches <= 128 && (candidate == null || candidate.shortage() > state.shortage());
                if (stocked != 1 && (learnFirst || partial == 1 || retry) && affordable(state) && step()) {
                    State single = run(state, option, 1, explain, ingredientsPath, complete);
                    if (single != null && single.addsNoShortageOrCost(state)) return single;
                    if (single != null && single.improvesOn(best)) best = single;
                }
            } finally {
                workFloor = inheritedFloor;
            }
        }
        return best;
    }

    private long partialBatches(State state, Route option, long batches) {
        long split = 0;
        for (var slot : layouts.computeIfAbsent(option, RecipeLayout::new).slots(state.stock)) {
            if (slot.input().catalyst() || slot.input().held()) continue;
            for (var item : slot.input().choices()) {
                long n = state.stock.getOrDefault(item, 0L) / slot.units();
                if (n < batches) split = Math.max(split, n);
            }
        }
        return split;
    }

    private List<Route> recipesFor(ItemInfo target) {
        return prices.routes(target);
    }

    private State run(State state, Route route, long batches, boolean explain,
                      Set<ItemInfo> path, Function<State, State> complete) {
        if (batches > Long.MAX_VALUE / route.count()) return null;
        State trial = new State(state);
        trial.technology |= route.required();
        if (path.size() == 1) trial.targetBatches = sum(trial.targetBatches, batches);
        return charges(trial, route, batches, explain, path, 0, complete);
    }

    private State charges(State trial, Route route, long batches, boolean explain, Set<ItemInfo> path,
                          int start, Function<State, State> complete) {
        for (int index = start; index < route.charges().size(); index++) {
            var charge = route.charges().get(index);
            var amount = charge.amount().multiply(batches).multiply(route.attempts());
            var options = charge.options();
            if (options.isEmpty()) return null;
            if (options.size() == 1) {
                if (!applyCharge(trial, charge, options.getFirst(), amount, explain, path.size())) return null;
                continue;
            }
            // A bucket that is cheap here may be needed intact by a later ingredient.
            if (frames >= 96) {
                cuts++;
                return null;
            }
            State best = null;
            frames++;
            int inheritedFloor = workFloor;
            try {
                for (int i = 0; i < options.size() && step(); i++) {
                    var branch = new State(trial);
                    if (!applyCharge(branch, charge, options.get(i), amount, explain, path.size()) || !affordable(branch)) continue;
                    workFloor = inheritedFloor + Math.min((options.size() - i - 1) * 8, (work - inheritedFloor) / 2);
                    var result = charges(branch, route, batches, explain, path, index + 1, complete);
                    workFloor = inheritedFloor;
                    if (result != null && result.addsNoShortageOrCost(trial)) return result;
                    if (result != null && result.improvesOn(best)) best = result;
                }
            } finally {
                workFloor = inheritedFloor;
                frames--;
            }
            return best;
        }
        if (!affordable(trial)) return null;
        var layout = layouts.computeIfAbsent(route, RecipeLayout::new);
        var slots = layout.slots(trial.stock);
        List<ItemStack> grid = route.grid() == null ? null : new ArrayList<>(Collections.nCopies(layout.gridSize, ItemStack.EMPTY));
        var preferred = RecipeLayout.match(slots, trial.stock, batches, false);
        return processSlot(trial, route, batches, explain, path, slots, preferred, grid, 0, complete);
    }

    private boolean applyCharge(State trial, Route.Charge charge, Route.Source source, BigFraction amount,
                                boolean explain, int depth) {
        // A fixed fluid price cannot override a requirement to supply a real bucket.
        boolean restricted = source.item() != null && prices.exchangeBlocked(source.item());
        long unit = restricted ? -1 : source.value(prices::value);
        if (unit == 0) return true;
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
        if (unit < 0 && amount.compareTo(BigFraction.ZERO) > 0) {
            if (!explain || !restricted) return false;
            shortage(trial, source.item(), Route.ceil(amount).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue(), depth, null);
            return true;
        }
        BigFraction fee = amount.multiply(unit);
        trial.fees = trial.fees.add(fee);
        if (charge.heat()) trial.fuel = trial.fuel.add(fee);
        return true;
    }

    private State processSlot(State state, Route route, long batches, boolean explain, Set<ItemInfo> path,
                              List<RecipeLayout.Slot> slots, ItemInfo[] preferred, List<ItemStack> grid, int index,
                              Function<State, State> complete) {
        if (!step()) return null;
        if (index == slots.size()) {
            if (grid != null) {
                var output = finish(state, route.grid(), route.output(), grid, batches);
                return output == null ? null : complete.apply(output);
            }
            if (route.returned() != null) {
                if (batches > Long.MAX_VALUE / route.returnedCount()) return null;
                state.add(route.returned(), route.returnedCount() * batches);
            }
            produce(state, route.output(), route.count() * batches);
            return complete.apply(state);
        }
        var slot = slots.get(index);
        var input = slot.input();
        if (batches > Long.MAX_VALUE / slot.units()) return null;
        long needed = input.catalyst() ? 1 : batches * slot.units();
        var options = choices(state, input, preferred == null ? null : preferred[index]);
        State best = null;
        int inheritedFloor = workFloor;
        for (int i = 0; i < options.size() && affordable(state) && step(); i++) {
            var item = options.get(i);
            if (!explain && !state.stock.containsKey(item)
                    && (reachable != null && !reachable.contains(item) || recipesFor(item).isEmpty())
                    && (exchange(item) <= 0 || !knows(state, item))) continue;
            // The last (often only) choice owns the branch. No snapshot per fixed slot.
            boolean last = i + 1 == options.size();
            State trial = last ? state : new State(state);
            var tool = item.createStack();
            boolean wear = input.held() && !input.catalyst() && tool.isDamageableItem();
            int life = wear ? tool.getMaxDamage() - tool.getDamageValue() : 1;
            if (life <= 0) continue;
            long copies = Math.ceilDiv(needed, life);
            workFloor = inheritedFloor + Math.min((options.size() - i - 1) * 8, (work - inheritedFloor) / 2);
            try {
                if (!route.attempts().equals(BigFraction.ONE) && !input.catalyst()) {
                    BigFraction unit = input.unitCost(item, prices::value);
                    if (unit == null) {
                        if (explain) {
                            shortage(trial, item, needed, path.size(), null);
                            var missing = processSlot(trial, route, batches, true, path, slots, preferred, grid, index + 1, complete);
                            if (missing != null && missing.improvesOn(best)) best = missing;
                        }
                        continue;
                    }
                    trial.fees = trial.fees.add(route.attempts().subtract(BigFraction.ONE).multiply(needed).multiply(unit));
                }
                State candidate = acquireIngredient(trial, item, copies, explain, path, supplied -> {
                    if (grid != null) {
                        for (int position : slot.positions()) grid.set(position, tool);
                    } else if (input.catalyst()) supplied.add(item, 1);
                    else {
                        supplied.materials.merge(item, copies, CraftingPlanner::sum);
                        if (wear) returnTool(supplied, tool, needed % life);
                        else if (input.container()) {
                            var returned = Route.remainder(tool);
                            if (!returned.isEmpty()) supplied.add(ItemInfo.fromStack(returned), multiply(needed, returned.getCount()));
                        }
                    }
                    return processSlot(supplied, route, batches, explain, path, slots, preferred, grid, index + 1, complete);
                });
                if (candidate == null) continue;
                if (!last && candidate.addsNoShortageOrCost(state)) return candidate;
                if (candidate.improvesOn(best)) best = candidate;
            } finally {
                workFloor = inheritedFloor;
            }
        }
        return best;
    }

    private List<ItemInfo> choices(State state, Route.Input input, ItemInfo preferred) {
        if (state.stock.isEmpty()) return input.choices();
        boolean custom = input.ingredient().getCustomIngredient() != null;
        if (!custom && input.choices().size() == 1 && state.stock.keySet().stream().noneMatch(ItemInfo::hasModifiedComponents))
            return input.choices();
        var options = new LinkedHashSet<ItemInfo>();
        if (preferred != null && state.stock.containsKey(preferred)) options.add(preferred);
        for (var item : state.stock.keySet()) {
            if (custom || item.hasModifiedComponents()) {
                if (input.ingredient().test(item.createStack())) options.add(item);
            } else if (input.choices().contains(item)) options.add(item);
        }
        if (options.isEmpty()) return input.choices();
        options.addAll(input.choices());
        return List.copyOf(options);
    }

    private void produce(State state, ItemInfo target, long amount) {
        state.add(target, amount);
        state.made.merge(target, amount, CraftingPlanner::sum);
        if (prices.value(target) > 0 && !knows(state, target)) state.crafted.add(Knowledge.persistent(target));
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
