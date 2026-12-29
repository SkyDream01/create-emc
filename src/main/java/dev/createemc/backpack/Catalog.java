package dev.createemc.backpack;

import static dev.createemc.backpack.BackpackNetwork.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Route;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** Per-open catalog. Reuse indices across refreshes so a delayed request can never select a different item. */
final class Catalog {
    private final BackpackMenu menu;
    private final ServerPlayer player;
    private final Map<ItemInfo, Integer> ids = new HashMap<>();
    private final List<ItemInfo> keys = new ArrayList<>();
    private final Deque<ItemInfo> pending = new ArrayDeque<>();
    private final List<Offer> outgoing = new ArrayList<>();
    private Fabrication shop;
    private Set<ItemInfo> known;
    private Set<ItemInfo> possible;
    private boolean full, reset, expanded;
    private int lastTick = -1;
    private Probe probe;

    Catalog(BackpackMenu menu, ServerPlayer player) {
        this.menu = menu;
        this.player = player;
    }

    ItemInfo lookup(int index) { return index < 0 || index >= keys.size() ? null : keys.get(index); }

    void expand() {
        if (!expanded && menu.module()) shop = null;
        expanded = true;
    }

    private int id(ItemInfo item) {
        return ids.computeIfAbsent(item, key -> { keys.add(key); return keys.size() - 1; });
    }

    private void send(boolean more) {
        PacketDistributor.sendToPlayer(player, new Page(menu.session, shop.balance, reset, more, List.copyOf(outgoing)));
        reset = false;
        outgoing.clear();
    }

    private void add(Offer offer) {
        outgoing.add(offer);
        if (outgoing.size() >= 96) send(true);
    }

    void tick() {
        var provider = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (provider == null) return;
        // Equivox creates a new provider wrapper on every capability lookup.
        // Wallet-only changes do not require resending the direct exchange catalog.
        if (shop != null && !shop.module && !menu.module() && shop.prices == Prices.of(player)
                && !shop.balance.equals(provider.getEmc()) && full == provider.hasFullKnowledge()
                && known.equals(provider.getKnowledge())) {
            shop = new Fabrication(menu, player, provider, shop.prices);
            send(false);
        } else if (shop == null || !shop.unchanged() || full != provider.hasFullKnowledge()
                || player.tickCount % 10 == 0 && !known.equals(provider.getKnowledge())) {
            shop = new Fabrication(menu, player, provider, Prices.of(player));
            full = provider.hasFullKnowledge();
            known = Set.copyOf(provider.getKnowledge());
            refresh();
        }
        if (lastTick == player.tickCount || pending.isEmpty() && probe == null) return;
        lastTick = player.tickCount;
        // Never run a full binary search per recipe in the same frame.
        long deadline = System.nanoTime() + 2_000_000;
        do {
            if (probe == null) probe = new Probe(pending.removeFirst());
            if (probe.step()) probe = null;
        } while ((!pending.isEmpty() || probe != null) && System.nanoTime() < deadline);
        boolean more = !pending.isEmpty() || probe != null;
        if (!more || outgoing.size() >= 16 || !outgoing.isEmpty() && lastTick % 4 == 0) send(more);
    }

    private void refresh() {
        pending.clear();
        probe = null;
        outgoing.clear();
        reset = true;
        var all = new LinkedHashSet<>(known);
        if (full) all.addAll(shop.prices.extensions());
        var available = new HashSet<>(shop.state.stock().keySet());
        for (var item : all) {
            long price = shop.unit(item);
            if (price <= 0 || !item.createStack().isItemEnabled(player.level().enabledFeatures())) continue;
            var unit = BigInteger.valueOf(price);
            available.add(item);
            add(new Offer(id(item), item, shop.balance.divide(unit), unit, Detail.DIRECT));
        }
        if (shop.module) {
            // Forward ingredient closure rejects unreachable cycles before expensive branch planning.
            var routes = new ArrayList<Route>();
            for (var output : shop.prices.recipeOutputs()) routes.addAll(shop.prices.routes(output));
            possible = new LinkedHashSet<>();
            boolean changed;
            do {
                changed = false;
                for (var it = routes.iterator(); it.hasNext();) {
                    var route = it.next();
                    if (route.inputs().stream().anyMatch(i -> Collections.disjoint(available, i.choices()))) continue;
                    possible.add(route.output());
                    changed |= available.add(route.output());
                    it.remove();
                }
            } while (changed);
            shop.planner.restrictTo(available);
            pending.addAll(possible);
            if (expanded) for (var item : shop.prices.recipeOutputs())
                if (!possible.contains(item) && shop.unit(item) == 0) pending.add(item);
        }
        send(!pending.isEmpty());
    }

    private final class Probe {
        final ItemInfo item;
        final int index;
        final long direct;
        long low, high;
        BigInteger cost;
        Detail detail;

        Probe(ItemInfo item) {
            this.item = item;
            index = id(item);
            direct = shop.unit(item);
        }

        boolean step() {
            if (high == 0) {
                if (!item.createStack().isItemEnabled(player.level().enabledFeatures())) return true;
                var first = possible.contains(item) ? shop.preview(item, 1) : null;
                if (first == null) {
                    if (direct > 0 || !expanded) return true;
                    var tech = shop.prices.missing(item);
                    var routes = shop.prices.routes(item);
                    int required = routes.isEmpty() ? 0 : routes.getFirst().required();
                    ItemStack missing = ItemStack.EMPTY;
                    long shortage = 0;
                    var preview = possible.contains(item) ? shop.planner.supply(shop.state, item, 1, true) : null;
                    if (preview != null && !preview.missing().isEmpty()) {
                        var entry = preview.missing().entrySet().iterator().next();
                        missing = entry.getKey().createStack();
                        shortage = entry.getValue();
                    } else if (!routes.isEmpty()) {
                        for (var input : routes.getFirst().inputs()) {
                            if (input.choices().isEmpty() || input.choices().stream().anyMatch(x -> possible.contains(x)
                                    || shop.unit(x) > 0 || shop.state.stock().containsKey(x))) continue;
                            missing = input.choices().getFirst().createStack();
                            shortage = input.units();
                            break;
                        }
                    }
                    add(new Offer(index, item, BigInteger.ZERO, preview == null ? BigInteger.ZERO : preview.cost(),
                            new Detail(true, required, routes.isEmpty() && tech != null ? tech.bit() : 0, missing, shortage)));
                    return true;
                }
                cost = first.cost();
                detail = new Detail(true, first.technology(), 0, ItemStack.EMPTY, 0);
                low = 1;
                if (direct > 0) low = Math.max(1, shop.balance.divide(BigInteger.valueOf(direct))
                        .min(BigInteger.valueOf(Long.MAX_VALUE)).longValue());
                high = low;
            }
            if (low == high && low != Long.MAX_VALUE) {
                long next = low > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : low * 2;
                high = next;
                if (shop.preview(item, next) != null) low = next;
                return false;
            }
            if (high - low > 1) {
                long mid = low + (high - low) / 2;
                if (shop.preview(item, mid) == null) high = mid;
                else low = mid;
                return false;
            }
            var count = BigInteger.valueOf(low);
            if (direct > 0) count = count.max(shop.balance.divide(BigInteger.valueOf(direct)));
            add(new Offer(index, item, count, cost, detail));
            return true;
        }
    }
}
