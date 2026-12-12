package dev.createemc.tech;

import com.mojang.logging.LogUtils;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.event.EMCRemapEvent;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.gameObjs.container.TransmutationContainer;
import dev.createemc.emc.Knowledge;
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
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

public final class Prices {
    private static RecipeManager manager;
    private static RecipeIndex index;
    private static final Map<Integer, Prices> cache = new LinkedHashMap<>(32, .75f, true);
    public static Prices client = new Prices(0, new HashMap<>());
    public static void disconnect() { client = new Prices(0, new HashMap<>()); }
    public Set<ItemInfo> extensions() { return Collections.unmodifiableSet(changes.keySet()); }
    public final int mask;
    private final Map<ItemInfo, Long> changes;

    private Prices(int mask, Map<ItemInfo, Long> changes) {
        this.mask = mask;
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
        int mask = TechnologyData.get(level).mask(owner);
        Prices existing = cache.get(mask);
        if (existing != null) return existing;
        Prices previous = null;
        for (Prices p : cache.values()) {
            if ((p.mask & mask) == p.mask && (previous == null || Integer.bitCount(p.mask) > Integer.bitCount(previous.mask)))
                previous = p;
        }
        Prices result = new Prices(mask, previous == null ? new HashMap<>() : new HashMap<>(previous.changes));
        result.resolve(previous);
        if (cache.size() >= 64) cache.remove(cache.keySet().iterator().next());
        cache.put(mask, result);
        return result;
    }

    private void resolve(Prices previous) {
        if (previous == null) {
            index.forbidden.forEach(i -> changes.put(i, 0L));
            index.bases.forEach(this::lower);
        }
        Set<Route> queue = new LinkedHashSet<>();
        for (Route r : index.routes) if (allowed(r) && (previous == null || !previous.allowed(r))) queue.add(r);
        int left = Rules.limit.get();
        while (!queue.isEmpty() && left-- > 0) {
            var iterator = queue.iterator();
            Route r = iterator.next();
            iterator.remove();
            var cost = r.cost(this::value);
            if (cost == null) continue;
            var price = Route.ceil(cost.multiply(r.attempts()).divide(r.count()));
            // Equivox truncates some small denominations (9 x 28 < 256). Repricing the
            // parent from its own change also discounts every Philosopher's Stone conversion.
            if (price.bitLength() <= 63 && price.longValue() < Knowledge.value(r.output()) && lossyPacking(r)) {
                if (Rules.debug.get()) LogUtils.getLogger().info("Skipping lossy reversible packing of {}", r.output());
                continue;
            }
            if (price.bitLength() > 63 || !lower(r.output(), price.longValue())) continue;
            if (r.risky() && Rules.debug.get())
                LogUtils.getLogger().info("No extra resale credit for {}: chance or secondary outputs", r.output());
            for (Route next : index.downstream.getOrDefault(r.output(), List.of())) if (allowed(next)) queue.add(next);
        }
        if (!queue.isEmpty()) LogUtils.getLogger().warn("EMC evaluation limit reached, {} routes pending", queue.size());
        if (Rules.debug.get()) LogUtils.getLogger().info("Technology mask {}: {} price changes", mask, changes.size());
    }

    private boolean lossyPacking(Route route) {
        if (route.count() != 1 || route.inputs().size() < 2 || route.grid() == null) return false;
        for (ItemInfo choice : route.inputs().getFirst().choices()) {
            for (Route reverse : index.outputs.getOrDefault(choice, List.of())) {
                if (reverse.grid() == null || reverse.count() != route.inputs().size() || reverse.inputs().size() != 1) continue;
                if (reverse.inputs().getFirst().choices().contains(route.output())
                        && route.inputs().stream().allMatch(slot -> slot.choices().contains(reverse.output()))) return true;
            }
        }
        return false;
    }

    private boolean lower(ItemInfo item, long price) {
        if (price <= 0 || index.forbidden.contains(item) || item.hasModifiedComponents()) return false;
        long old = value(item);
        if (old > 0 && old <= price) return false;
        changes.put(item, price);
        return true;
    }

    private boolean allowed(Route route) { return (mask & route.required()) == route.required(); }

    public List<Route> routes(ItemInfo item) {
        return index.outputs.getOrDefault(item, List.of()).stream().filter(this::allowed).toList();
    }

    public Tech missing(ItemInfo item) {
        int best = -1;
        for (Route route : index.outputs.getOrDefault(item, List.of())) {
            int required = route.required() & ~mask;
            if (required != 0 && Integer.bitCount(required) < Integer.bitCount(best)) best = required;
        }
        return best == -1 ? null : Tech.first(best);
    }

    public long value(ItemInfo item) {
        if (item.hasModifiedComponents() && changes.containsKey(item.itemOnly())) return 0;
        Long price = changes.get(item);
        return price != null ? price : Knowledge.value(item);
    }

    public long exchange(ItemInfo item) { return item.equals(Knowledge.persistent(item)) ? value(item) : 0; }
    public long stack(ItemStack stack) { return stack.isEmpty() ? 0 : value(ItemInfo.fromStack(stack)); }
    public boolean changed(ItemInfo item) { return changes.containsKey(item); }

    // Technology affects purchases only. Retain Equivox's global sell price and configured loss.
    public long sell(ItemStack stack) {
        return IEMCProxy.INSTANCE.getSellValue(stack);
    }

    public static void sync(ServerPlayer player) {
        var p = of(player);
        PacketDistributor.sendToPlayer(player, new Sync(p.mask, p.changes));
    }

    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer sp) sync(sp);
    }

    private static void reset() {
        manager = null;
        index = null;
        cache.clear();
    }

    public static void stopped(ServerStoppedEvent event) { reset(); }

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
        if (server != null) server.execute(() -> {
            reset();
            server.getPlayerList().getPlayers().forEach(Prices::sync);
        });
    }

    public record Sync(int mask, Map<ItemInfo, Long> prices) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath("create_emc", "prices"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::mask,
                ByteBufCodecs.map(HashMap::new, ItemInfo.STREAM_CODEC, ByteBufCodecs.VAR_LONG), Sync::prices, Sync::new);
        @Override public Type<Sync> type() { return TYPE; }
        public void apply(Player player) {
            client = new Prices(mask, prices);
            if (player.containerMenu instanceof TransmutationContainer menu) menu.transmutationInventory.updateClientTargets(false);
        }
    }
}
