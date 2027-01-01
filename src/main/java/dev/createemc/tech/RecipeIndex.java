package dev.createemc.tech;

import com.mojang.logging.LogUtils;
import com.simibubi.create.AllTags.AllItemTags;
import com.simibubi.create.api.registry.CreateDataMaps;
import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.simibubi.create.content.kinetics.deployer.ItemApplicationRecipe;
import com.simibubi.create.content.processing.recipe.*;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import com.simibubi.create.foundation.item.CookingFuelHelper;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import dev.createemc.emc.Knowledge;
import dev.createemc.tech.Route.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;

final class RecipeIndex {
    final Map<ItemInfo, List<Route>> outputs = new HashMap<>();
    final Map<ItemInfo, List<Route>> downstream = new HashMap<>();
    // Unlike downstream (prices), this graph includes every automatable namespace.
    private record Use(Route route, int slot) {}
    private final Map<ItemInfo, List<Use>> consumers = new HashMap<>();
    private final List<Route> withoutItems = new ArrayList<>();
    final List<Route> pricingRoutes = new ArrayList<>();
    final Set<ItemInfo> noExchange = itemIds(Rules.exchangeBlacklist.get());
    final Set<ItemInfo> noCrafting = itemIds(Rules.craftingBlacklist.get());
    final Set<ItemInfo> externalOutputs = new HashSet<>();
    final Set<ItemInfo> forbidden = new HashSet<>();
    final Map<ItemInfo, Long> bases = new HashMap<>();
    final Map<ItemInfo, Long> minimums = new HashMap<>();
    final Map<String, Tech> types = new HashMap<>();
    final Map<String, Long> fluids = Rules.prices(Rules.fluids.get());

    private final ServerLevel level;

    // Use the recipe ID, not the output item or serializer. Unrelated mods can
    // unpack vanilla crops or register recipes using Create's own serializers.
    private static Set<String> pricingNamespaces() {
        Set<String> ids = new HashSet<>(Set.of("minecraft", "create"));
        for (var mod : ModList.get().getMods()) {
            if (mod.getDependencies().stream().anyMatch(dep ->
                    dep.getType() == IModInfo.DependencyType.REQUIRED && dep.getModId().equals("create")))
                ids.add(mod.getModId());
        }
        return ids;
    }

    RecipeIndex(ServerLevel level) {
        this.level = level;
        for (Tech tech : Tech.values()) {
            forbidden.add(ItemInfo.fromItem(tech.book.get()));
            if (tech == Tech.ALL || tech == Tech.SUPERHEAT) continue;
            for (String type : Rules.types.get(tech).get().split("[, ]+")) if (!type.isBlank()) types.put(type, tech);
        }
        forbidden.addAll(itemIds(Rules.items.get()));
        Rules.prices(Rules.bases.get()).forEach((id, value) -> {
            Item item = item(id);
            if (value > 0 && item != Items.AIR) bases.put(ItemInfo.fromItem(item), value);
        });
        Set<String> blacklist = new HashSet<>(Arrays.asList(Rules.recipes.get().split("\\s*,\\s*")));
        var metals = List.of(new Metal("zinc"), new Metal("brass"));
        for (var metal : metals) {
            // Old server configurations also seeded zinc nuggets and blocks.
            bases.remove(metal.nugget());
            bases.remove(metal.block());
        }
        var namespaces = pricingNamespaces();
        Map<ItemInfo, List<Route>> pricedOutputs = new HashMap<>();
        var holders = level.getServer().getRecipeManager().getRecipes().stream().sorted(Comparator.comparing(h -> h.id().identifier())).toList();
        for (var holder : holders) {
            if (namespaces.contains(holder.id().identifier().getNamespace())
                    && holder.value() instanceof SequencedAssemblyRecipe seq && !seq.getTransitionalItem().isEmpty())
                forbidden.add(ItemInfo.fromStack(seq.getTransitionalItem()));
        }
        for (var holder : holders) {
            if (blacklist.contains(holder.id().identifier().toString())) continue;
            if ((holder.value() instanceof AbstractCookingRecipe || holder.value() instanceof ItemApplicationRecipe) && !com.simibubi.create.AllRecipeTypes.CAN_BE_AUTOMATED.test(holder)) continue;
            try {
                Route route = parse(holder.value(), level);
                if (route == null || route.inputs().size() > 100 || route.inputs().isEmpty() && route.charges().isEmpty()) {
                    // A display is evidence of an external process, never a source of quantities or permission.
                    for (var display : holder.value().display()) {
                        for (var stack : display.result().resolveForStacks(SlotDisplayContext.fromLevel(level)))
                            if (!stack.isEmpty()) externalOutputs.add(ItemInfo.fromStack(stack));
                    }
                    continue;
                }
                // Filter the automation graph (including catalog reachability), not physical inputs or valuation.
                if (!(route.output().getItem().value() instanceof dev.createemc.backpack.EnergyBackpack)
                        && !noCrafting.contains(route.output().itemOnly())
                        && (route.returned() == null || !noCrafting.contains(route.returned().itemOnly()))) {
                    outputs.computeIfAbsent(route.output(), k -> new ArrayList<>()).add(route);
                    if (route.inputs().isEmpty()) withoutItems.add(route);
                    for (int i = 0; i < route.inputs().size(); i++) {
                        var use = new Use(route, i);
                        for (var item : route.inputs().get(i).choices())
                            consumers.computeIfAbsent(item, k -> new ArrayList<>()).add(use);
                    }
                }
                // Keep automation available independently of personal price discovery.
                if (!namespaces.contains(holder.id().identifier().getNamespace())) continue;
                // Keep both crafting directions, but price these metals from ingots outward.
                if (metals.stream().anyMatch(metal -> metal.excludesFromPricing(route))) continue;
                pricingRoutes.add(route);
                pricedOutputs.computeIfAbsent(route.output(), k -> new ArrayList<>()).add(route);
                for (Input input : route.inputs()) for (ItemInfo choice : input.choices()) {
                    depend(choice, route);
                    if (input.container()) {
                        var remainder = Route.remainder(choice.createStack());
                        if (!remainder.isEmpty()) depend(ItemInfo.fromStack(remainder), route);
                    }
                }
                for (Charge charge : route.charges()) for (Source source : charge.options()) {
                    depend(source.item(), route);
                    depend(source.empty(), route);
                }
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("Skipping recipe {}: {}", holder.id(), ex.toString());
            }
        }
        protectConversions(pricedOutputs);
        protectReversibleBatches(pricedOutputs);
        if (Rules.debug.get()) LogUtils.getLogger().info("Indexed {} EMC routes", pricingRoutes.size());
    }

    // Reachability is an overestimate. Only the planner checks quantities and EMC.
    Set<ItemInfo> craftable(Set<ItemInfo> sources, java.util.function.Predicate<Route> enabled) {
        var result = new LinkedHashSet<ItemInfo>();
        var pending = new ArrayDeque<>(sources);
        var matched = new IdentityHashMap<Route, BitSet>();
        for (var route : withoutItems) if (enabled.test(route) && result.add(route.output())
                && !sources.contains(route.output())) pending.add(route.output());
        while (!pending.isEmpty()) {
            for (var use : consumers.getOrDefault(pending.removeFirst(), List.of())) {
                var route = use.route;
                if (result.contains(route.output()) || !enabled.test(route)) continue;
                var satisfied = matched.computeIfAbsent(route, r -> new BitSet(r.inputs().size()));
                satisfied.set(use.slot);
                if (satisfied.cardinality() != route.inputs().size()) continue;
                result.add(route.output());
                if (!sources.contains(route.output())) pending.add(route.output());
            }
        }
        return result;
    }

    private record Metal(ItemInfo ingot, ItemInfo nugget, ItemInfo block) {
        Metal(String name) {
            this(ItemInfo.fromItem(item("create:" + name + "_ingot")),
                    ItemInfo.fromItem(item("create:" + name + "_nugget")),
                    ItemInfo.fromItem(item("create:" + name + "_block")));
        }

        boolean excludesFromPricing(Route route) {
            if (route.output().equals(ingot))
                return converts(route, nugget, 9, 1) || converts(route, block, 1, 9);
            if (route.output().equals(nugget)) return !converts(route, ingot, 1, 9);
            if (route.output().equals(block)) return !converts(route, ingot, 9, 1);
            return false;
        }

        private static boolean converts(Route route, ItemInfo from, int inputs, int outputs) {
            return route.count() == outputs && !route.inputs().isEmpty()
                    && route.inputs().stream().allMatch(input -> input.choices().contains(from))
                    && route.inputs().stream().mapToInt(Input::units).sum() == inputs;
        }
    }

    // A discounted nugget can be packed and then converted with the Philosopher's Stone.
    // Derive the smallest safe whole-EMC quote from the actual reversible recipes.
    private void protectConversions(Map<ItemInfo, List<Route>> pricedOutputs) {
        for (Item base : List.of(Items.IRON_INGOT, Items.GOLD_INGOT, Items.COPPER_INGOT,
                Items.NETHERITE_INGOT, Items.DIAMOND, Items.EMERALD)) {
            var parent = ItemInfo.fromItem(base);
            long value = Knowledge.value(parent);
            if (value <= 0) continue;
            minimums.put(parent, value);
            for (Route pack : pricedOutputs.getOrDefault(parent, List.of())) {
                int size = pack.inputs().size();
                if (pack.grid() == null || pack.count() != 1 || size < 2) continue;
                for (var part : pack.inputs().getFirst().choices()) {
                    if (pack.inputs().stream().anyMatch(input -> !input.choices().contains(part))) continue;
                    boolean reversible = pricedOutputs.getOrDefault(part, List.of()).stream().anyMatch(reverse ->
                            reverse.grid() != null && reverse.count() == size && reverse.inputs().size() == 1
                                    && reverse.inputs().getFirst().choices().contains(parent));
                    if (reversible) minimums.merge(part, Math.ceilDiv(value, size), Math::max);
                }
            }
        }
    }

    // Rounding 6 dirt -> 4 stairs down to 1 EMC per stair makes the reverse
    // 2 stairs -> 3 dirt worth less than 1 EMC per dirt. Protect both ends.
    private void protectReversibleBatches(Map<ItemInfo, List<Route>> pricedOutputs) {
        for (Route unpack : pricingRoutes) {
            int parts = unpack.inputs().size();
            int blocks = unpack.count();
            if (unpack.grid() == null || parts < 2 || blocks <= parts || blocks % parts == 0) continue;
            var base = unpack.output();
            if (Knowledge.value(base) != 1) continue;
            var choices = unpack.inputs().getFirst().choices();
            if (choices.size() != 1 || unpack.inputs().stream().anyMatch(i -> !i.choices().equals(choices))) continue;
            var part = choices.getFirst();
            // Only raise the buy price when Equivox already caps resale at the rounded-down value.
            if (Knowledge.value(part) != blocks / parts) continue;
            boolean reversible = pricedOutputs.getOrDefault(part, List.of()).stream().anyMatch(pack ->
                    pack.grid() != null && (long) pack.inputs().size() * parts == (long) pack.count() * blocks
                            && pack.inputs().stream().allMatch(i -> i.choices().contains(base)));
            if (reversible) {
                minimums.putIfAbsent(base, 1L);
                minimums.merge(part, Math.ceilDiv((long) blocks, parts), Math::max);
            }
        }
    }

    private void depend(ItemInfo item, Route route) {
        if (item != null) downstream.computeIfAbsent(item, k -> new ArrayList<>()).add(route);
    }

    private static Set<ItemInfo> itemIds(String config) {
        Set<ItemInfo> result = new HashSet<>();
        for (String entry : config.split(",")) {
            if (entry.isBlank()) continue;
            Item value = item(entry.trim());
            if (value != Items.AIR) result.add(ItemInfo.fromItem(value));
            else LogUtils.getLogger().warn("Ignoring unknown item ID in Create: EMC blacklist: {}", entry.trim());
        }
        return Set.copyOf(result);
    }

    private static Item item(String id) {
        Identifier key = Identifier.tryParse(id);
        return key == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(key);
    }

    private int permission(Recipe<?> recipe) {
        // Create: Adapted registers mechanical recipes under vanilla crafting.
        // The serializer still carries the distinct permission key.
        var id = recipe instanceof MechanicalCraftingRecipe
                ? BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer())
                : BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        Tech tech = types.get(String.valueOf(id));
        return tech == null ? -1 : tech.bit();
    }

    private Route parse(Recipe<?> recipe, ServerLevel level) {
        boolean ordinary = recipe.getType() == RecipeType.CRAFTING && !recipe.isSpecial()
                && (recipe instanceof ShapedRecipe shaped && shaped.getWidth() <= 3 && shaped.getHeight() <= 3
                    || recipe instanceof ShapelessRecipe && recipe.placementInfo().ingredients().size() <= 9);
        int required = ordinary ? 0 : permission(recipe);
        if (required < 0) return null;
        List<Input> inputs = new ArrayList<>();
        List<Charge> fees = new ArrayList<>();
        BigFraction attempts = BigFraction.ONE;
        boolean risky = false;
        ItemStack result;
        if (recipe instanceof SequencedAssemblyRecipe seq) {
            if (seq.getLoops() <= 0 || seq.getSequence().isEmpty() || seq.resultPool.isEmpty()) return null;
            inputs.add(input(seq.getIngredient(), 1, false, false));
            for (var step : seq.getSequence()) {
                var process = step.getRecipe();
                if (process.getIngredients().isEmpty() || !process.getIngredients().getFirst().test(seq.getTransitionalItem()))
                    throw new IllegalArgumentException("Missing transition input");
                required |= process(process, inputs, fees, seq.getLoops(), 1);
            }
            var main = seq.resultPool.getFirst();
            result = main.getStack();
            BigFraction weight = BigFraction.ZERO;
            for (var output : seq.resultPool) {
                if (output.getChance() < 0) throw new IllegalArgumentException("Negative weight");
                weight = weight.add(Route.decimal(output.getChance()));
            }
            if (main.getChance() <= 0) throw new IllegalArgumentException("Zero success weight");
            attempts = weight.divide(Route.decimal(main.getChance()));
            risky = seq.resultPool.size() > 1;
        } else if (recipe instanceof ProcessingRecipe<?, ?> process) {
            boolean draining = "create:emptying".equals(BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString());
            if (process.getRollableResults().isEmpty() || draining) {
                // A crate has item slots only. Accumulate whole batches until they fill
                // an integral number of real buckets and supply every shell explicitly.
                if (process.getFluidResults().size() != 1) return null;
                var fluid = process.getFluidResults().getFirst();
                if (fluid.isEmpty() || !fluid.getComponentsPatch().isEmpty()) return null;
                Item bucket = fluid.getFluid().getBucket();
                if (bucket == null || bucket == Items.AIR) return null;
                int divisor = java.math.BigInteger.valueOf(fluid.getAmount()).gcd(java.math.BigInteger.valueOf(1000)).intValue();
                int buckets = fluid.getAmount() / divisor;
                required |= process(process, inputs, fees, 1000 / divisor, 0);
                inputs.add(input(Ingredient.of(Items.BUCKET), buckets, false, false));
                if (required < 0) return null;
                ItemInfo returned = null;
                int returnedCount = 0;
                if (draining && !process.getRollableResults().isEmpty()) {
                    var shell = process.getRollableResults().getFirst();
                    if (shell.getChance() != 1 || shell.getStack().isEmpty()) throw new IllegalArgumentException("Ambiguous drain remainder");
                    returned = ItemInfo.fromStack(shell.getStack());
                    returnedCount = Math.multiplyExact(shell.getStack().getCount(), 1000 / divisor);
                }
                return new Route(required, ItemInfo.fromItem(bucket), buckets, inputs, fees, BigFraction.ONE,
                        null, draining, returned, returnedCount);
            }
            required |= process(process, inputs, fees, 1, 0);
            var main = process.getRollableResults().getFirst();
            result = main.getStack();
            if (!(main.getChance() > 0 && main.getChance() <= 1)) throw new IllegalArgumentException("Invalid chance");
            attempts = Route.decimal(main.getChance()).reciprocal();
            risky = main.getChance() < 1 || process.getRollableResults().size() > 1 || !process.getFluidResults().isEmpty();
        } else if (ordinary || recipe instanceof MechanicalCraftingRecipe || recipe instanceof AbstractCookingRecipe) {
            result = recipe instanceof MechanicalCraftingRecipe mechanical ? mechanical.getResultStack()
                    : recipe instanceof AbstractCookingRecipe cooking ? cooking.assemble(new SingleRecipeInput(ItemStack.EMPTY))
                    : ((CraftingRecipe)recipe).assemble(CraftingInput.EMPTY);
            var ingredients = recipe instanceof MechanicalCraftingRecipe mechanical
                    ? mechanical.getPattern().ingredients().stream().flatMap(Optional::stream).toList()
                    : recipe instanceof ShapedRecipe shaped
                    ? shaped.getIngredients().stream().flatMap(Optional::stream).toList()
                    : recipe.placementInfo().ingredients();
            for (var ingredient : ingredients)
                inputs.add(input(ingredient, 1, false, !(recipe instanceof AbstractCookingRecipe)));
        } else return null;
        if (result.isEmpty() || required < 0) return null;
        return new Route(required, ItemInfo.fromStack(result), result.getCount(), inputs, fees, attempts,
                ordinary ? (CraftingRecipe)recipe : null, risky, null, 0);
    }

    private Input input(Ingredient ingredient, int units, boolean catalyst, boolean container) {
        return input(ingredient, units, catalyst, container, false);
    }

    private Input input(Ingredient ingredient, int units, boolean catalyst, boolean container, boolean held) {
        var choices = ingredient.display().resolveForStacks(SlotDisplayContext.fromLevel(level)).stream().filter(s -> !s.isEmpty() && ingredient.test(s))
                .map(ItemInfo::fromStack).distinct().toList();
        return new Input(ingredient, choices, units, catalyst, container, held);
    }

    private int process(ProcessingRecipe<?, ?> recipe, List<Input> inputs, List<Charge> charges, int loops, int skip) {
        int mask = permission(recipe);
        for (int i = skip; i < recipe.getIngredients().size(); i++) {
            boolean keep = i == 1 && recipe instanceof ItemApplicationRecipe app && app.shouldKeepHeldItem();
            boolean held = i == 1 && recipe instanceof ItemApplicationRecipe;
            inputs.add(input(recipe.getIngredients().get(i), loops, keep,
                    held || recipe instanceof com.simibubi.create.content.processing.basin.BasinRecipe, held));
        }
        if ("create:sandpaper_polishing".equals(BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString()))
            inputs.add(input(Ingredient.of(BuiltInRegistries.ITEM.getOrThrow(AllItemTags.SANDPAPER.tag)), loops, false, false, true));
        for (var ingredient : recipe.getFluidIngredients()) {
            List<Source> sources = new ArrayList<>();
            if (ingredient.amount() <= 0) throw new IllegalArgumentException("Invalid fluid amount");
            for (var holder : ingredient.ingredient().fluids()) {
                var fluid = holder.value();
                if (!ingredient.test(new net.neoforged.neoforge.fluids.FluidStack(fluid, ingredient.amount()))) continue;
                Long fixed = fluids.get(BuiltInRegistries.FLUID.getKey(fluid).toString());
                if (fluid.getBucket() != Items.AIR && fluid.getBucket() != null)
                    sources.add(new Source(ItemInfo.fromItem(fluid.getBucket()), ItemInfo.fromItem(Items.BUCKET), fixed));
                else if (fixed != null) sources.add(new Source(null, null, fixed));
            }
            charges.add(new Charge(sources, new BigFraction(ingredient.amount(), 1000).multiply(loops), false));
        }
        if (recipe.getRequiredHeat() != HeatCondition.NONE) {
            boolean hot = recipe.getRequiredHeat() == HeatCondition.SUPERHEATED;
            if (hot) mask |= Tech.SUPERHEAT.bit();
            Item fuel = item((hot ? Rules.special : Rules.normal).get());
            var holder = fuel.builtInRegistryHolder();
            var special = holder.getData(CreateDataMaps.SUPERHEATED_BLAZE_BURNER_FUELS);
            var regular = holder.getData(CreateDataMaps.REGULAR_BLAZE_BURNER_FUELS);
            int burn = hot ? special != null ? special.burnTime() : AllItemTags.BLAZE_BURNER_FUEL_SPECIAL.matches(fuel.getDefaultInstance()) ? 3200 : 0
                    : regular != null ? regular.burnTime() : CookingFuelHelper.burnDuration(level, BlockPos.ZERO, fuel.getDefaultInstance());
            if (!hot && burn == 0 && AllItemTags.BLAZE_BURNER_FUEL_REGULAR.matches(fuel.getDefaultInstance())) burn = 1600;
            int rpm = Rules.rpm.get();
            int duration = recipe.getProcessingDuration();
            // Create keeps the mixer head down between consecutive batches. One tick initializes the timer.
            int ticks = Math.max(1, Mth.log2(512 / rpm) * Mth.ceil((duration > 0 ? duration / 100f : 1f) * 15f) + 1) + 1;
            if (recipe instanceof com.simibubi.create.content.kinetics.mixer.CompactingRecipe) {
                int speed = (int)Mth.lerp(rpm / 512f, 1f, 60f);
                ticks = Math.ceilDiv(120, speed) + 120 / speed + 1;
            }
            charges.add(new Charge(List.of(new Source(ItemInfo.fromItem(fuel), null, null)), Route.fuel(burn, ticks).multiply(loops), true));
        }
        return mask;
    }
}
