package dev.createemc.backpack;

import static dev.createemc.backpack.BackpackMenu.*;
import static dev.createemc.backpack.Building.*;
import static dev.createemc.backpack.EnergyBackpack.*;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.CraftingPlanner.State;
import dev.createemc.crafting.Shortage;
import dev.createemc.tech.Prices;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** Saved shopping lists contain no inventory, quotes, player permissions or balances. */
final class Presets {
    static final int SIZE = 3, LINES = 9, MAX = 576;
    static final int SELECT = 7, ADD = 8, SET = 9, REMOVE = 10, SOURCE = 11, PREPARE = 12;

    record Line(ItemInfo item, int count) {
        static final Codec<Line> CODEC = RecordCodecBuilder.create(i -> i.group(
                ItemStack.CODEC.xmap(ItemInfo::fromStack, ItemInfo::createStack).fieldOf("item").forGetter(Line::item),
                Codec.intRange(1, MAX).fieldOf("count").forGetter(Line::count)).apply(i, Line::new));
    }
    record Kit(int source, List<Line> lines) {
        static final Codec<Kit> CODEC = RecordCodecBuilder.<Kit>create(i -> i.group(
                Codec.intRange(STOCK, CRAFT).fieldOf("source").forGetter(Kit::source),
                Line.CODEC.listOf(0, LINES).fieldOf("lines").forGetter(Kit::lines)).apply(i, Kit::new))
                .validate(kit -> kit.lines.stream().map(Line::item).distinct().count() == kit.lines.size()
                        && kit.lines.stream().allMatch(l -> safe(l.item.createStack()))
                        ? DataResult.success(kit) : DataResult.error(() -> "Invalid building preset"));
    }
    static final Codec<List<Kit>> CODEC = Kit.CODEC.listOf(SIZE, SIZE);
    static List<Kit> empty() { return Collections.nCopies(SIZE, new Kit(STOCK, List.of())); }

    // Only simple visual variants are saved. Even those can only be counted, never fabricated.
    private static boolean safe(ItemStack stack) {
        if (stack.isEmpty() || !EnergyBackpack.fits(stack) || stack.has(DataComponents.BLOCK_ENTITY_DATA)
                || stack.has(DataComponents.CONTAINER) || stack.has(DataComponents.CUSTOM_DATA)) return false;
        for (var type : stack.getComponentsPatch().keySet()) {
            if (type != DataComponents.CUSTOM_NAME && type != DataComponents.DYED_COLOR
                    && type != DataComponents.POTION_CONTENTS && type != DataComponents.BLOCK_STATE) return false;
        }
        return true;
    }

    private int selected;
    private Fabrication snapshot;

    void handle(BackpackMenu menu, ServerPlayer player, BackpackNetwork.Action msg) {
        if (!menu.presetView || menu.source != WORN) return;
        var kits = player.getData(PRESETS);
        int index = msg.index(), value = msg.destination();
        if (msg.action() == SELECT) {
            if (index < 0 || index >= SIZE) return;
            selected = index;
        }
        var kit = kits.get(selected);
        var lines = new ArrayList<>(kit.lines);
        int source = kit.source;
        boolean valid = true;
        switch (msg.action()) {
            case SELECT, PREPARE -> {}
            case ADD -> {
                if (!playerSlot(index) && !cargoSlot(index)) return;
                var sample = menu.getSlot(index).getItem();
                if (!safe(sample) || sample.getCount() > MAX || !sample.isItemEnabled(player.level().enabledFeatures())) valid = false;
                else {
                    var item = ItemInfo.fromStack(sample);
                    if (lines.size() >= LINES || lines.stream().anyMatch(l -> l.item.equals(item))) valid = false;
                    else lines.add(new Line(item, sample.getCount()));
                }
            }
            case SET, REMOVE -> {
                if (index < 0 || index >= lines.size()) return;
                if (msg.action() == REMOVE) lines.remove(index);
                else if (value > 0 && value <= MAX) lines.set(index, new Line(lines.get(index).item, value));
                else valid = false;
            }
            case SOURCE -> {
                if (value < STOCK || value > CRAFT) return;
                source = value;
            }
            default -> { return; }
        }
        var next = new Kit(source, List.copyOf(lines));
        if (!kit.equals(next)) {
            var edited = new ArrayList<>(kits);
            edited.set(selected, next);
            player.setData(PRESETS, List.copyOf(edited));
        }
        var provider = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (provider == null) return;
        var shop = new Fabrication(menu, player, provider, Prices.of(player), true);
        var order = plan(shop, next);
        String notice = valid ? null : "preset.invalid";
        if (msg.action() == PREPARE) {
            // Never commit the cached preview. A changed quote requires a second explicit click.
            var quote = menu.quote;
            if (quote == null || index != selected || value != quote.sequence() || quote.source() != source || !snapshot.unchanged()
                    || !quote.rows().equals(order.rows) || !quote.cost().equals(order.state.cost())
                    || !shop.deliverPreset(order.state, order.slots, order.amount())) {
                notice = "preset.changed";
            } else {
                notice = "preset.done";
                shop = new Fabrication(menu, player, provider, Prices.of(player), true);
                order = plan(shop, next);
                menu.broadcastChanges();
            }
        }
        snapshot = shop;
        menu.quote = new BackpackNetwork.Quote(menu.session, menu.sequence, selected, source, order.state.cost(), order.rows);
        PacketDistributor.sendToPlayer(player, menu.quote);
        if (notice != null) PacketDistributor.sendToPlayer(player, new BackpackNetwork.Notice(menu.session, menu.sequence, label(notice)));
    }

    private record Order(State state, List<ItemStack> slots, List<BackpackNetwork.Material> rows) {
        int amount() { return rows.stream().mapToInt(BackpackNetwork.Material::available).sum(); }
    }

    private static Order plan(Fabrication shop, Kit kit) {
        boolean craft = kit.source == CRAFT && shop.module;
        var planner = craft == shop.module ? shop.planner
                : new CraftingPlanner(shop.player.level(), shop.prices, shop.provider::hasKnowledge, false, shop.balance);
        planner.beginDelivery();
        var rows = new ArrayList<BackpackNetwork.Material>();
        var reserved = new LinkedHashMap<ItemInfo, Long>();
        var state = shop.state;
        // Reserve every requested material before spending any ingredients, including later rows.
        for (var line : kit.lines) {
            long keep = state.take(line.item, line.count);
            if (keep > 0) reserved.put(line.item, keep);
        }
        for (var line : kit.lines) {
            int have = shop.carried(line.item);
            int need = Math.max(0, line.count - have);
            // Earlier recipes can leave intermediate products needed by this line.
            int surplus = (int)state.take(line.item, need);
            if (surplus > 0) reserved.merge(line.item, (long)surplus, Long::sum);
            need -= surplus;
            int obtained = 0;
            Component reason = Component.empty();
            if (need == 0) {
                rows.add(new BackpackNetwork.Material(line.item, line.count, have, surplus, reason));
                continue;
            } else if (!line.item.createStack().isItemEnabled(shop.player.level().enabledFeatures())) {
                reason = Component.translatable("create_emc.crate.preview.unknown_item");
            } else if (line.item.hasModifiedComponents()) {
                reason = Shortage.VARIANT.text(shop.prices, line.item);
            } else if (kit.source == STOCK) {
                reason = label("build.source_0");
            } else {
                int high = need;
                State best = null;
                boolean full = false;
                // Each probe starts from the same previous row, including its EMC and processing credits.
                for (int n = need; n > obtained;) {
                    int count = n;
                    var candidate = planner.supply(state, line.item, count, false,
                            trial -> fits(shop, trial, reserved, line.item, count));
                    if (candidate != null) {
                        best = candidate;
                        obtained = count;
                    } else {
                        full |= planner.noSpace();
                        high = count - 1;
                    }
                    n = (obtained + high + 1) / 2;
                }
                if (best != null) {
                    state = best;
                    reserved.merge(line.item, (long)obtained, Long::sum);
                }
                if (obtained < need) {
                    reason = full ? Shortage.SPACE.text(shop.prices, line.item)
                            : explain(shop, planner, state, line.item, kit.source);
                }
            }
            rows.add(new BackpackNetwork.Material(line.item, line.count, have, obtained + surplus, reason));
        }
        return new Order(state, shop.packPreset(state, reserved), List.copyOf(rows));
    }

    private static boolean fits(Fabrication shop, State plan, Map<ItemInfo, Long> reserved, ItemInfo item, int count) {
        var packed = new LinkedHashMap<>(reserved);
        packed.merge(item, (long)count, Long::sum);
        return shop.packPreset(plan, packed) != null;
    }

    private static Component explain(Fabrication shop, CraftingPlanner planner, State state, ItemInfo item, int source) {
        var preview = planner.supply(state, item, 1, true);
        if (preview == null) return Shortage.LIMIT.text(shop.prices, item);
        if (preview.missing().isEmpty()) return Shortage.ENERGY.text(shop.prices, item);
        var missing = preview.missing().entrySet().iterator().next();
        var key = missing.getKey();
        if (source == EXCHANGE && shop.prices.exchangeBlocked(key))
            return Shortage.restriction(shop.prices, key).text(shop.prices, key);
        if (source == EXCHANGE && !shop.prices.routes(key).isEmpty())
            return shop.prices.exchange(key) > 0 ? Shortage.UNLEARNED.text(shop.prices, key) : label("preset.disabled");
        var why = Shortage.of(key, preview.blocked().get(key), shop.prices, source == CRAFT && shop.module,
                shop.provider::hasKnowledge).text(shop.prices, key);
        return key.equals(item) ? why : label("missing", key.createStack().getHoverName(), missing.getValue()).append(" · ").append(why);
    }
}
