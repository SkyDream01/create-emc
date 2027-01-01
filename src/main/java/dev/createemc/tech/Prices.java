package dev.createemc.tech;

import com.mojang.logging.LogUtils;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.event.EMCRemapEvent;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.TransmutationContainer;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import com.yaskulsky.equivox.utils.EMCHelper;
import dev.createemc.CreateEmc;
import dev.createemc.backpack.BackpackMenu;
import dev.createemc.crate.CrateMenu;
import dev.createemc.emc.Knowledge;
import dev.createemc.energy.EnergyStore;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

public final class Prices {
    // A zero unit cost disables purchases only. A blacklist entry also blocks resale.
    private static final long FORBIDDEN = -1L;
    private static boolean refreshPending;
    private static RecipeManager manager;
    private static RecipeIndex index;
    private static final Map<Integer, Prices> cache = new LinkedHashMap<>(32, .75f, true);
    public static Prices client = new Prices(0, Map.of(), Set.of(), Set.of());
    public static void disconnect() { client = new Prices(0, Map.of(), Set.of(), Set.of()); }
    public Set<ItemInfo> extensions() { return Collections.unmodifiableSet(changes.keySet()); }
    public final int mask;
    private final Map<ItemInfo, Long> changes;
    private final Set<ItemInfo> noExchange, noCrafting;
    private final Map<ItemInfo, List<Route>> enabledRoutes = new HashMap<>();
    private final Set<Route> underpriced = Collections.newSetFromMap(new IdentityHashMap<>());

    private Prices(int mask, Map<ItemInfo, Long> changes, Set<ItemInfo> noExchange, Set<ItemInfo> noCrafting) {
        this.mask = mask;
        this.noExchange = noExchange;
        this.noCrafting = noCrafting;
        this.changes = changes;
    }

    public static Prices of(Player player) {
        return player instanceof ServerPlayer sp ? get(sp.level(), sp.getUUID()) : client;
    }

    public static Prices get(ServerLevel level, UUID owner) {
        if (manager != level.getServer().getRecipeManager()) {
            cache.clear();
            index = new RecipeIndex(level);
            manager = level.getServer().getRecipeManager();
        }
        return forMask(TechnologyData.get(level).mask(owner));
    }

    private static Prices forMask(int mask) {
        Prices existing = cache.get(mask);
        if (existing != null) return existing;
        Prices result = new Prices(mask, new HashMap<>(), index.noExchange, index.noCrafting);
        result.resolve();
        if (cache.size() >= 64) cache.remove(cache.keySet().iterator().next());
        cache.put(mask, result);
        return result;
    }

    private void resolve() {
        // Discover priceable items first. Zero means unavailable, so keep sub-unit
        // ingredients available until their downstream costs have been evaluated.
        index.forbidden.forEach(i -> changes.put(i, FORBIDDEN));
        var pack = ItemInfo.fromItem(CreateEmc.BACKPACK.get());
        changes.put(pack, 0L);
        index.minimums.forEach((item, minimum) -> {
            long original = Knowledge.value(item);
            if (original > 0 && original < minimum && !index.forbidden.contains(item)) changes.put(item, minimum);
        });
        index.bases.forEach(this::lower);
        Set<Route> queue = new LinkedHashSet<>();
        for (Route r : index.pricingRoutes) if (allowed(r)) queue.add(r);
        int left = Rules.limit.get();
        while (!queue.isEmpty() && left-- > 0) {
            var iterator = queue.iterator();
            Route r = iterator.next();
            iterator.remove();
            var cost = r.cost(this::value);
            if (cost == null) continue;
            var price = Route.ceil(cost.multiply(r.attempts()).divide(r.count()));
            if (price.bitLength() > 63 || !lower(r.output(), price.longValue())) continue;
            if (r.risky() && Rules.debug.get())
                LogUtils.getLogger().info("No extra resale credit for {}: chance or secondary outputs", r.output());
            for (Route next : index.downstream.getOrDefault(r.output(), List.of())) if (allowed(next)) queue.add(next);
        }
        if (!queue.isEmpty()) LogUtils.getLogger().warn("EMC evaluation limit reached, {} routes pending", queue.size());
        resolveUnitPrices();
        // Some physical inputs (sturdy sheets, mechanisms, the crate) have no base EMC.
        // Quote this one assembled item at the fully resolved material cost. This avoids
        // cross-player resale arbitrage without unlocking the inputs or their recipes.
        int enabled = Tech.enabled();
        if ((mask & Tech.MECHANICAL.bit()) != 0 && (mask & enabled) != enabled)
            changes.put(pack, forMask(enabled).valuation(pack));
        // Filter after prices settle so a cheaper intermediate cannot bypass a floor.
        index.minimums.forEach((item, minimum) -> {
            for (Route route : index.outputs.getOrDefault(item, List.of())) {
                if (!allowed(route)) continue;
                var cost = route.cost(this::value);
                if (cost != null && Route.ceil(cost.multiply(route.attempts()).divide(route.count()))
                        .compareTo(BigInteger.valueOf(minimum)) < 0) underpriced.add(route);
            }
        });
        if (Rules.debug.get()) LogUtils.getLogger().info("Technology mask {}: {} price changes", mask, changes.size());
    }

    // Use each whole-EMC purchase quote for downstream costs, including when an
    // intermediate can itself be bought and used in a downstream recipe.
    private void resolveUnitPrices() {
        Map<ItemInfo, BigFraction> bulk = new HashMap<>();
        Set<Route> queue = new LinkedHashSet<>();
        for (Route route : index.pricingRoutes) if (allowed(route)) queue.add(route);
        int left = Rules.limit.get();
        while (!queue.isEmpty() && left-- > 0) {
            var iterator = queue.iterator();
            var route = iterator.next();
            iterator.remove();
            var item = route.output();
            if (index.minimums.containsKey(item)) continue;
            long purchase = valuation(item);
            if (purchase <= 0) continue;
            var cost = route.cost(this::value, bulk);
            if (cost == null) continue;
            var total = cost.multiply(route.attempts());
            if (route.returned() != null)
                total = total.subtract(new BigFraction(value(route.returned())).multiply(route.returnedCount()));
            var unit = total.compareTo(BigFraction.ZERO) <= 0 ? BigFraction.ZERO : total.divide(route.count());
            var previous = bulk.getOrDefault(item, new BigFraction(purchase));
            if (unit.compareTo(previous) >= 0) continue;
            long floor = unit.getNumerator().divide(unit.getDenominator()).longValueExact();
            // Sub-unit items cannot be bought. Their physical inputs still cost EMC.
            bulk.put(item, floor == 0 && unit.getDenominator().bitLength() <= 96 ? unit : new BigFraction(floor));
            for (var next : index.downstream.getOrDefault(item, List.of())) if (allowed(next)) queue.add(next);
        }
        if (!queue.isEmpty()) LogUtils.getLogger().warn("EMC unit price evaluation limit reached, {} routes pending", queue.size());
        bulk.forEach((item, price) -> changes.put(item, price.longValue()));
    }

    private boolean lower(ItemInfo item, long price) {
        if ((mask & Tech.MECHANICAL.bit()) == 0 && item.getItem().value() instanceof dev.createemc.backpack.EnergyBackpack) return false;
        if (price < index.minimums.getOrDefault(item, 1L) || index.forbidden.contains(item) || item.hasModifiedComponents()) return false;
        long old = valuation(item);
        if (old > 0 && old <= price) return false;
        changes.put(item, price);
        return true;
    }

    private boolean allowed(Route route) { return (mask & route.required()) == route.required(); }

    public List<Route> routes(ItemInfo item) {
        var routes = index.outputs.get(item);
        if (routes == null) return List.of();
        return enabledRoutes.computeIfAbsent(item, key -> routes.stream().filter(this::allowed)
                .filter(route -> !underpriced.contains(route)).toList());
    }

    public Set<ItemInfo> craftable(Set<ItemInfo> sources) {
        return index.craftable(sources, route -> allowed(route) && !underpriced.contains(route));
    }

    public Set<ItemInfo> recipeOutputs() { return Collections.unmodifiableSet(index.outputs.keySet()); }

    public boolean externalProcess(ItemInfo item) { return index.externalOutputs.contains(item); }

    public Tech missing(ItemInfo item) {
        int best = -1;
        int enabled = Tech.enabled();
        for (Route route : index.outputs.getOrDefault(item, List.of())) {
            if ((route.required() & ~enabled) != 0) continue;
            int required = route.required() & ~mask;
            if (required != 0 && Integer.bitCount(required) < Integer.bitCount(best)) best = required;
        }
        return best == -1 ? null : Tech.first(best);
    }

    public boolean exchangeBlocked(ItemInfo item) { return !noExchange.isEmpty() && noExchange.contains(item.itemOnly()); }
    public boolean craftingBlocked(ItemInfo item) { return !noCrafting.isEmpty() && noCrafting.contains(item.itemOnly()); }

    // Keep the underlying quote for resale. Never propagate a forbidden purchase into a downstream quote.
    public long value(ItemInfo item) {
        return exchangeBlocked(item) ? 0 : valuation(item);
    }

    private long valuation(ItemInfo item) {
        if (item.hasModifiedComponents() && changes.containsKey(item.itemOnly())) return 0;
        Long price = changes.get(item);
        return price != null ? Math.max(0L, price) : Knowledge.value(item);
    }

    public long exchange(ItemInfo item) { return item.equals(Knowledge.persistent(item)) ? value(item) : 0; }
    public long stack(ItemStack stack) {
        if (stack.isEmpty()) return 0;
        if (stack.getItem() instanceof KleinStar star) {
            // Equivox's StoredEMCProcessor already adds charge to a normal stack quote.
            // Start from the empty star so a personal price can replace the shell alone.
            long shell = value(ItemInfo.fromItem(star));
            long stored = star.getStoredEmc(stack);
            if (shell <= 0 || EnergyStore.invalidStarCharge(stack) || stored > Long.MAX_VALUE - shell) return 0;
            return shell + stored;
        }
        return value(ItemInfo.fromStack(stack));
    }
    public boolean changed(ItemInfo item) { return changes.containsKey(item); }

    // Star quotes depend on the actual charge even when the shell has its default price.
    public boolean handlesSale(ItemStack stack) {
        return stack.getItem() instanceof KleinStar || changed(ItemInfo.fromItem(stack.getItem()));
    }

    public long sell(ItemStack stack) {
        if (stack.isEmpty() || EnergyStore.invalidStarCharge(stack)) return 0;
        var base = ItemInfo.fromItem(stack.getItem());
        Long price = changes.get(base);
        if (price != null && price == FORBIDDEN) return 0;
        // Equivox owns the payout, including loss, components and stored star charge.
        long original = IEMCProxy.INSTANCE.getSellValue(stack);
        if (original > 0 || price == null || price <= 0 || Knowledge.value(base) > 0) return original;
        // Only plain items without native EMC can use a technology-only quote.
        return base.equals(ItemInfo.fromStack(stack)) ? EMCHelper.getEmcSellValue(price) : 0;
    }

    public static Prices singleplayer(Level level) {
        if (!(level instanceof ServerLevel server)) return null;
        var profile = server.getServer().getSingleplayerProfile();
        return profile == null ? null : get(server, profile.id());
    }

    public static long machineSale(Level level, ItemStack stack) {
        if (EnergyStore.invalidStarCharge(stack)) return 0;
        var prices = singleplayer(level);
        return prices == null ? IEMCProxy.INSTANCE.getSellValue(stack) : prices.sell(stack);
    }

    public long condenserCost(ItemInfo item, long original) {
        return Math.max(original, index.minimums.getOrDefault(item.itemOnly(), 0L));
    }

    public Sync snapshot() { return new Sync(mask, changes, noExchange, noCrafting); }

    private static void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, of(player).snapshot());
        if (player.containerMenu instanceof CrateMenu menu) menu.refreshPreview(player);
    }

    static void learned(ServerPlayer player) {
        var level = player.level();
        var data = TechnologyData.get(level);
        int mask = data.mask(player.getUUID());
        // A different player may already have populated this combination.
        var previous = cache.remove(mask);
        var current = of(player);
        sync(player);
        if (previous != null && !previous.changes.equals(current.changes)) {
            for (var other : level.getServer().getPlayerList().getPlayers())
                if (other != player && data.mask(other.getUUID()) == mask) sync(other);
        }
    }

    public static void opened(PlayerContainerEvent.Open event) {
        if (event.getEntity() instanceof ServerPlayer sp &&
                (event.getContainer() instanceof TransmutationContainer || event.getContainer() instanceof CrateMenu
                        || event.getContainer() instanceof BackpackMenu))
            sync(sp);
    }

    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) sync(sp);
    }

    static void reset() {
        manager = null;
        index = null;
        cache.clear();
    }

    public static void stopped(ServerStoppedEvent event) { refreshPending = false; reset(); }

    public static void reload(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) {
            reset();
            event.getPlayerList().getPlayers().forEach(Prices::sync);
        }
    }

    public static void configChanged(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == Rules.SPEC) refresh();
    }

    public static void remap(EMCRemapEvent event) { refresh(); }

    private static void refresh() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        // A remap notification can run inline while the base values are being replaced.
        if (server != null) server.execute(() -> refreshPending = true);
    }

    public static void finishRefresh(ServerTickEvent.Post event) {
        if (!refreshPending) return;
        refreshPending = false;
        reset();
        event.getServer().getPlayerList().getPlayers().forEach(Prices::sync);
    }

    public record Sync(int mask, Map<ItemInfo, Long> prices, Set<ItemInfo> noExchange,
                       Set<ItemInfo> noCrafting) implements CustomPacketPayload {
        private static final StreamCodec<RegistryFriendlyByteBuf, Set<ItemInfo>> ITEMS =
                ItemInfo.STREAM_CODEC.apply(ByteBufCodecs.list()).map(Set::copyOf, List::copyOf);
        public static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath("create_emc", "prices"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::mask,
                ByteBufCodecs.map(HashMap::new, ItemInfo.STREAM_CODEC, ByteBufCodecs.VAR_LONG), Sync::prices,
                ITEMS, Sync::noExchange, ITEMS, Sync::noCrafting, Sync::new);
        @Override public Type<Sync> type() { return TYPE; }
        public void apply(Player player) {
            client = new Prices(mask, prices, noExchange, noCrafting);
            if (player.containerMenu instanceof TransmutationContainer menu) menu.transmutationInventory.updateClientTargets(false);
        }
    }
}
