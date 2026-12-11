package dev.createemc.crafting;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.emc.Knowledge;
import dev.createemc.mixin.MechanicalInputAccess;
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
import java.util.WeakHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

public final class CraftingPlanner {
    private static final int MAX_DEPTH = 24;
    private static final int MAX_WORK = 4096;
    private static final Map<RecipeManager, Map<ItemInfo, List<RecipeOption>>> RECIPES = new WeakHashMap<>();

    private final ServerLevel level;
    private final Predicate<ItemInfo> learned;
    private final boolean hasModule;
    private final BigInteger budget;
    private int work;
    private int workFloor;

    public CraftingPlanner(ServerLevel level, Predicate<ItemInfo> learned, boolean hasModule, BigInteger budget) {
        this.level = level;
        this.learned = learned;
        this.hasModule = hasModule;
        this.budget = budget;
    }

    public static final class State {
        private final Map<ItemInfo, Long> stock;
        private final Map<ItemInfo, Long> missing;
        private final Set<ItemInfo> crafted;
        private BigInteger cost;
        private final long[] unexpanded;

        public State(List<ItemStack> inventory) {
            stock = new LinkedHashMap<>();
            missing = new LinkedHashMap<>();
            crafted = new LinkedHashSet<>();
            cost = BigInteger.ZERO;
            unexpanded = new long[MAX_DEPTH + 1];
            for (ItemStack stack : inventory) {
                if (!stack.isEmpty()) add(ItemInfo.fromStack(stack), stack.getCount());
            }
        }

        private State(State original) {
            stock = new LinkedHashMap<>(original.stock);
            missing = new LinkedHashMap<>(original.missing);
            crafted = new LinkedHashSet<>(original.crafted);
            cost = original.cost;
            unexpanded = original.unexpanded.clone();
        }

        public Map<ItemInfo, Long> stock() { return Collections.unmodifiableMap(stock); }
        public Map<ItemInfo, Long> missing() { return Collections.unmodifiableMap(missing); }
        public Set<ItemInfo> crafted() { return Collections.unmodifiableSet(crafted); }
        public BigInteger cost() { return cost; }

        public void addStack(ItemStack stack) {
            if (!stack.isEmpty()) add(ItemInfo.fromStack(stack), stack.getCount());
        }

        public long useDurability(Predicate<ItemStack> predicate, long uses) {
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
            return missingOrder < 0 || missingOrder == 0 && cost.compareTo(other.cost) < 0;
        }

        private boolean addsNoShortageOrCost(State initial) {
            return Arrays.equals(unexpanded, initial.unexpanded) && missing.equals(initial.missing) && cost.equals(initial.cost);
        }
    }

    public State acquire(State initial, ItemStack target, long count, boolean forecast) {
        work = MAX_WORK;
        workFloor = 0;
        return acquireInBatches(new State(initial), ItemInfo.fromStack(target), count, forecast, Set.of());
    }

    public State craftOnce(State initial, ItemStack target) {
        return craftOnce(initial, target, false);
    }

    public State previewCraft(State initial, ItemStack target) {
        return craftOnce(initial, target, true);
    }

    private State craftOnce(State initial, ItemStack target, boolean forecast) {
        work = MAX_WORK;
        workFloor = 0;
        ItemInfo item = ItemInfo.fromStack(target);
        long existing = initial.stock.getOrDefault(item, 0L);
        return searchRecipes(initial, item, 1, forecast, Set.of(),
                output -> output.stock.getOrDefault(item, 0L) > existing ? output : null);
    }

    public boolean knows(State state, ItemInfo item) {
        return learned.test(item) || state.crafted.contains(Knowledge.persistent(item));
    }

    private State acquireInBatches(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path) {
        while (count > 0) {
            count = takeOrExchange(state, target, count, forecast);
            if (count == 0) return state;
            if (path.contains(target)) return null;

            State produced = searchRecipes(state, target, count, forecast, path, Function.identity());
            if (produced == null) return recordShortage(state, target, count, forecast, path.size());
            long taken = produced.take(target, count);
            if (taken == 0) return null;
            count -= taken;
            state = produced;
        }
        return state;
    }

    private State acquireIngredient(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path,
                                    Function<State, State> complete) {
        long needed = takeOrExchange(state, target, count, forecast);
        if (needed == 0) return complete.apply(state);
        if (path.contains(target)) return null;

        // Include the following slots when comparing recipes for this ingredient.
        State result = searchRecipes(state, target, needed, forecast, path, produced -> {
            long left = needed - produced.take(target, needed);
            State supplied = acquireInBatches(produced, target, left, forecast, path);
            return supplied == null ? null : complete.apply(supplied);
        });
        if (result != null) return result;
        State missing = recordShortage(state, target, needed, forecast, path.size());
        return missing == null ? null : complete.apply(missing);
    }

    private long takeOrExchange(State state, ItemInfo target, long count, boolean forecast) {
        count -= state.take(target, count);
        if (count == 0) return 0;
        long exchange = Knowledge.exchangeValue(target);
        if (exchange == 0 || !knows(state, target)) return count;
        BigInteger unit = BigInteger.valueOf(exchange);
        long provided = forecast ? count : budget.subtract(state.cost).max(BigInteger.ZERO).divide(unit)
                .min(BigInteger.valueOf(count)).longValueExact();
        state.cost = state.cost.add(unit.multiply(BigInteger.valueOf(provided)));
        return count - provided;
    }

    private State recordShortage(State state, ItemInfo target, long count, boolean forecast, int depth) {
        if (!forecast) return null;
        state.missing.merge(target, count, CraftingPlanner::sum);
        if (hasModule && !recipesFor(target).isEmpty()) state.unexpanded[depth] = sum(state.unexpanded[depth], count);
        return state;
    }

    private State searchRecipes(State state, ItemInfo target, long count, boolean forecast, Set<ItemInfo> path,
                                Function<State, State> complete) {
        if (!hasModule || work <= workFloor || path.size() >= MAX_DEPTH) return null;
        var recipes = recipesFor(target);
        if (recipes.isEmpty()) return null;
        Set<ItemInfo> ingredientsPath = new HashSet<>(path);
        ingredientsPath.add(target);
        State best = null;
        int inheritedFloor = workFloor;
        boolean learnFirst = Knowledge.exchangeValue(target) > 0 && !knows(state, target);
        for (int index = 0; index < recipes.size() && work > inheritedFloor; index++) {
            work--;
            RecipeOption option = recipes.get(index);
            int outputCount = option.outputCount();
            long batches = count / outputCount + (count % outputCount == 0 ? 0 : 1);
            if (learnFirst) batches = 1;

            // Leave room to try another recipe when the first has many ingredient combinations.
            workFloor = inheritedFloor + Math.min((recipes.size() - index - 1) * 32, (work - inheritedFloor) / 2);
            try {
                State candidate = fillGrid(state, option.recipe(), target, batches, forecast, ingredientsPath, complete);
                if (candidate != null && candidate.addsNoShortageOrCost(state)) return candidate;
                if (candidate != null && candidate.improvesOn(best)) best = candidate;
                if (batches > 1 && (candidate == null || candidate.shortage() > state.shortage())) {
                    State single = fillGrid(state, option.recipe(), target, 1, false, ingredientsPath, complete);
                    if (single != null && single.addsNoShortageOrCost(state)) return single;
                    if (single != null && single.improvesOn(best)) best = single;
                }
            } finally {
                workFloor = inheritedFloor;
            }
        }
        return best;
    }

    private List<RecipeOption> recipesFor(ItemInfo target) {
        return RECIPES.computeIfAbsent(level.getServer().getRecipeManager(), this::index).getOrDefault(target, List.of());
    }

    private Map<ItemInfo, List<RecipeOption>> index(RecipeManager manager) {
        Map<ItemInfo, List<RecipeOption>> index = new HashMap<>();
        manager.getRecipes().stream().sorted(Comparator.comparing(holder -> holder.id().identifier())).forEach(holder -> {
            if (!(holder.value() instanceof ShapedRecipe || holder.value() instanceof ShapelessRecipe
                    || holder.value() instanceof MechanicalCraftingRecipe)) return;
            var recipe = (CraftingRecipe) holder.value();
            if (!(recipe instanceof MechanicalCraftingRecipe) && recipe.isSpecial()) return;
            ItemStack result = recipe.assemble(CraftingInput.EMPTY);
            if (!result.isEmpty()) index.computeIfAbsent(ItemInfo.fromStack(result), ignored -> new ArrayList<>())
                    .add(new RecipeOption(recipe, result.getCount()));
        });
        return index;
    }

    private record RecipeOption(CraftingRecipe recipe, int outputCount) {}

    private static List<Optional<Ingredient>> ingredientsOf(CraftingRecipe recipe) {
        return switch (recipe) {
            case MechanicalCraftingRecipe mechanical -> mechanical.getPattern().ingredients();
            case ShapedRecipe shaped -> shaped.getIngredients();
            default -> recipe.placementInfo().ingredients().stream().map(Optional::of).toList();
        };
    }

    private State fillGrid(State state, CraftingRecipe recipe, ItemInfo target, long batches, boolean forecast,
                           Set<ItemInfo> path, Function<State, State> complete) {
        var ingredients = ingredientsOf(recipe);
        if (ingredients.isEmpty() || ingredients.size() > 81) return null;
        List<ItemStack> grid = new ArrayList<>(Collections.nCopies(ingredients.size(), ItemStack.EMPTY));
        List<Integer> occupied = new ArrayList<>();
        for (int slot = 0; slot < ingredients.size(); slot++) {
            if (ingredients.get(slot).isPresent()) occupied.add(slot);
        }
        if (occupied.isEmpty()) return null;
        occupied.sort(Comparator.comparingLong(slot -> ingredients.get(slot).orElseThrow().items().count()));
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
        int width = switch (recipe) {
            case MechanicalCraftingRecipe mechanical -> mechanical.getPattern().width();
            case ShapedRecipe shaped -> shaped.getWidth();
            default -> Math.min(3, grid.size());
        };
        int height = (grid.size() + width - 1) / width;
        List<ItemStack> inputItems = new ArrayList<>(width * height);
        for (ItemStack stack : grid) inputItems.add(stack.copy());
        while (inputItems.size() < width * height) inputItems.add(ItemStack.EMPTY);
        CraftingInput input = recipe instanceof MechanicalCraftingRecipe
                ? MechanicalInputAccess.createEmc$input(width, height, inputItems) : CraftingInput.of(width, height, inputItems);
        if (!recipe.matches(input, level)) return null;
        ItemStack output = recipe.assemble(input);
        if (output.isEmpty() || !target.equals(ItemInfo.fromStack(output))) return null;

        var remainders = recipe.getRemainingItems(input);
        if (batches > 1 && remainders.stream().anyMatch(stack -> !stack.isEmpty())) return null;
        for (ItemStack remainder : remainders) {
            if (!remainder.isEmpty()) state.add(ItemInfo.fromStack(remainder), remainder.getCount());
        }
        state.add(target, multiply(output.getCount(), batches));
        if (Knowledge.value(target) > 0 && !knows(state, target)) state.crafted.add(Knowledge.persistent(target));
        return state;
    }

    private static long sum(long left, long right) {
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }

    private static long multiply(long left, long right) {
        return left > Long.MAX_VALUE / right ? Long.MAX_VALUE : left * right;
    }
}
