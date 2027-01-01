package dev.createemc.backpack;

import static com.mojang.blaze3d.platform.InputConstants.*;
import static dev.createemc.backpack.BackpackMenu.*;
import static dev.createemc.backpack.BackpackNetwork.*;
import static dev.createemc.backpack.EnergyBackpack.label;
import static dev.createemc.client.GuiStyle.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import dev.createemc.crafting.Shortage;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.energy.EnergyStore;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Tech;
import dev.createemc.tech.TechBook;
import dev.createemc.tech.TechProgress;
import java.math.BigInteger;
import java.util.*;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.*;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

public final class BackpackScreen extends AbstractContainerScreen<BackpackMenu> {
    private static final String[] CATEGORIES = {"all", "blocks", "tools", "food", "other", "auto", "favorites"};
    private static final String[] SORT = {"name", "price", "quantity", "mod"};
    private record Entry(ItemStack stack, Identifier id, String name, String search, int category) {}
    private final Map<Integer, Entry> cache = new HashMap<>();
    private final List<Offer> visible = new ArrayList<>();
    private List<Identifier> favorites = List.of();
    private BrassButton exchangeTab, storageTab, buildTab, sourceButton, applyButton, stopButton;
    private final BrassButton[] hotbar = new BrassButton[9];
    private EditBox refillCount, budget;
    private int allowed, source;
    private BrassButton presetsButton, presetSource, setGoal, removeLine, prepare, refreshQuote;
    private final BrassButton[] kits = new BrassButton[Presets.SIZE];
    private EditBox goal;
    private int line;
    private Quote displayed;
    private BrassButton categoryButton, sortButton, modeButton, autoButton, favoriteButton, skills;
    private int category, sort, row, revision = -1, toGrid;
    private boolean showAll, draggingScroll, showSkills;
    private int consumed = -1;
    private EditBox search;
    private Offer hovered;
    private String filter = "";

    public BackpackScreen(BackpackMenu menu, Inventory inv, Component title) {
        super(menu, inv, title, 316, 236);
    }

    private BrassButton button(int x, int y, int w, Component name, Runnable press) {
        return addRenderableWidget(new BrassButton(leftPos + x, topPos + y, w, 16, name, b -> press.run()));
    }

    @Override protected void init() {
        super.init();
        boolean worn = menu.source == EnergyBackpack.WORN;
        exchangeTab = button(7, 6, worn ? 56 : 86, label("exchange"), () -> showTab(0));
        storageTab = button(worn ? 66 : 96, 6, worn ? 56 : 86, label("storage"), () -> showTab(1));
        if (worn) initBuilding();
        search = addRenderableWidget(new EditBox(font, leftPos + 10, topPos + 29, 100, 10, label("search")));
        search.setBordered(false);
        search.setHint(label("search"));
        search.setTextColor(TEXT);
        search.setValue(filter);
        search.setResponder(value -> { filter = value; refilter(); });
        categoryButton = button(116, 24, 66, Component.empty(), () -> {
            category = (category + 1) % CATEGORIES.length;
            refilter();
        });
        button(247, 28, 61, label(menu.source < 0 ? "remove" : "equip"), () -> send(EQUIP, 0, 0));
        skills = button(190, 28, 55, Component.empty(), () -> showSkills = !showSkills);
        sortButton = button(189, 145, 58, Component.empty(), () -> { sort = (sort + 1) % SORT.length; refilter(); });
        modeButton = button(249, 145, 60, Component.empty(), () -> {
            showAll = !showAll;
            if (showAll) send(SHOW_ALL, 0, 0);
            refilter();
        });
        favoriteButton = button(189, 163, 58, label("favorites"), () -> { category = category == 6 ? 0 : 6; refilter(); });
        autoButton = button(249, 163, 60, label("auto"), () -> { category = category == 5 ? 0 : 5; refilter(); });
        autoButton.setTooltip(Tooltip.create(label("auto_help")));
        showTab(menu.presetView ? 3 : menu.buildView ? 2 : menu.storageView ? 1 : 0);
    }

    private void initBuilding() {
        var current = menu.owner.getData(EnergyBackpack.BUILD);
        allowed = current.slots();
        source = current.source();
        buildTab = button(125, 6, 57, label("build.tab"), () -> showTab(2));
        initPresets();
        buildTab.setTooltip(Tooltip.create(label("build.help")));
        for (int i = 0; i < hotbar.length; i++) {
            int bit = 1 << i;
            hotbar[i] = button(9 + i * 19, 42, 17, Component.literal(Integer.toString(i + 1)), () -> allowed ^= bit);
        }
        sourceButton = button(9, 62, 169, Component.empty(), () -> source = (source + 1) % 3);
        sourceButton.setTooltip(Tooltip.create(label("build.sources")));
        refillCount = numberBox(9, 42, 2, "count", current.count());
        budget = numberBox(59, 119, 19, "budget", current.remaining());
        applyButton = button(9, 117, 103, Component.empty(), () -> configure(draft()));
        applyButton.setTooltip(Tooltip.create(label("build.apply_help")));
        stopButton = button(115, 117, 63, label("build.stop"), () -> configure(Building.Settings.OFF));
    }

    private EditBox numberBox(int x, int width, int length, String key, long value) {
        var box = addRenderableWidget(new EditBox(font, leftPos + x, topPos + 94, width, 18, label("build." + key)));
        box.setMaxLength(length);
        box.setValue(Long.toString(value));
        box.setTooltip(Tooltip.create(label("build." + key + "_help")));
        return box;
    }

    private Building.Settings draft() {
        try {
            return new Building.Settings(allowed, Integer.parseInt(refillCount.getValue()), source,
                    source == Building.STOCK ? 0 : Long.parseLong(budget.getValue()));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private void configure(Building.Settings settings) {
        if (settings == null || !settings.valid()) return;
        ClientPacketDistributor.sendToServer(new Configure(menu.session, ++menu.sequence, settings));
    }

    private void drawBuilding(GuiGraphicsExtractor g) {
        var current = menu.owner.getData(EnergyBackpack.BUILD);
        boolean on = current.slots() != 0;
        var next = draft();
        for (int i = 0; i < 9; i++) hotbar[i].setSelected((allowed & 1 << i) != 0);
        sourceButton.setMessage(label("build.source_" + source));
        budget.setEditable(source != Building.STOCK);
        applyButton.setMessage(label(on ? "build.apply" : "build.start"));
        applyButton.active = allowed != 0 && next != null && next.valid() && !next.equals(current);
        stopButton.active = on;
        g.text(font, label("build.slots"), 10, 29, INK, false);
        g.text(font, label("build.count"), 10, 82, INK, false);
        g.text(font, label("build.budget"), 60, 82, INK, false);
        display(g, 8, 135, 171, 16);
        g.text(font, fit(font, on ? label("build.running", current.remaining()) : label("build.off"), 163),
                12, 139, on ? ACCENT : MUTED, false);
        g.text(font, label("build.placement"), 190, 146, INK, false);
        g.text(font, label("build.pick"), 190, 159, INK, false);
    }

    private void initPresets() {
        presetsButton = button(189, 171, 120, label("preset.tab"), () -> showTab(3));
        presetsButton.setTooltip(Tooltip.create(label("preset.help")));
        for (int i = 0; i < kits.length; i++) {
            int index = i;
            kits[i] = button(8 + 31 * i, 25, 29, Component.literal("" + (i + 1)), () -> selectKit(index));
        }
        refreshQuote = button(102, 25, 77, label("preset.refresh"), () -> selectKit(menu.quote.selected()));
        goal = addRenderableWidget(new EditBox(font, leftPos + 9, topPos + 107, 42, 17, label("preset.goal")));
        goal.setMaxLength(3);
        goal.setTooltip(Tooltip.create(label("preset.goal")));
        setGoal = button(54, 107, 65, label("preset.set"), () -> send(Presets.SET, line, goalValue()));
        removeLine = button(122, 107, 57, label("preset.remove"), () -> {
            goal.setValue("");
            send(Presets.REMOVE, line, 0);
        });
        presetSource = button(8, 130, 171, Component.empty(),
                () -> send(Presets.SOURCE, 0, (menu.quote.source() + 1) % 3));
        presetSource.setTooltip(Tooltip.create(label("preset.sources")));
        prepare = button(189, 162, 120, label("preset.prepare"),
                () -> send(Presets.PREPARE, menu.quote.selected(), menu.quote.sequence()));
        displayed = null;
    }

    private boolean ready() {
        return menu.quote != null && menu.quote.sequence() == menu.sequence;
    }

    private int goalValue() {
        try { return Integer.parseInt(goal.getValue()); }
        catch (NumberFormatException invalid) { return 0; }
    }

    private void selectKit(int index) {
        goal.setValue("");
        line = 0;
        menu.notice = null;
        send(Presets.SELECT, index, 0);
    }

    private int presetIndex(int x, int y) {
        if (menu.quote == null || x < 8 || y < 44 || y >= 63) return -1;
        int i = (x - 8) / 19;
        return i < menu.quote.rows().size() ? i : -1;
    }

    private Component amounts(Material row) {
        return label("preset.amounts", row.have(), row.available(), row.external());
    }

    private void drawPresets(GuiGraphicsExtractor g) {
        var q = menu.quote;
        boolean ready = ready();
        boolean filled = q != null && !q.rows().isEmpty();
        refreshQuote.active = presetSource.active = ready;
        prepare.active = ready && menu.getCarried().isEmpty() && q.rows().stream().anyMatch(r -> r.available() > 0);
        for (int i = 0; i < kits.length; i++) kits[i].setSelected(q != null && q.selected() == i);
        goal.visible = removeLine.visible = setGoal.visible = filled;
        removeLine.active = ready && filled;
        setGoal.active = ready && filled && goalValue() > 0 && goalValue() <= Presets.MAX;
        presetSource.setMessage(label("build.source_" + (q == null ? 0 : q.source())));
        display(g, 189, 142, 120, 17);
        g.text(font, fit(font, label("preset.cost", q == null ? "…" : compact(q.cost())), 112), 193, 147, GOLD, false);
        if (q != displayed) {
            displayed = q;
            prepare.setTooltip(q == null ? null : Tooltip.create(label("preset.pay", q.cost().toString())));
            if (filled) {
                line = Math.min(line, q.rows().size() - 1);
                goal.setValue(Integer.toString(q.rows().get(line).goal()));
            }
        }
        for (int i = 0; i < Presets.LINES; i++) {
            int x = 9 + i * 19;
            g.fill(x - 1, 44, x + 17, 63, filled && i == line ? GOLD : SHADOW);
            g.fill(x, 45, x + 16, 61, INK);
            if (q == null || i >= q.rows().size()) continue;
            var row = q.rows().get(i);
            g.item(row.item().createStack(), x, 45);
            g.fill(x, 61, x + 16, 63, row.external() > 0 ? 0xffb74331 : row.available() > 0 ? GOLD : ACCENT);
        }
        if (filled) {
            var row = q.rows().get(Math.min(line, q.rows().size() - 1));
            g.text(font, fit(font, row.item().createStack().getHoverName().copy().append(" × " + row.goal()), 170), 9, 68, INK, false);
            g.text(font, fit(font, amounts(row), 170), 9, 81, INK, false);
            g.text(font, fit(font, row.external() > 0 ? row.reason() : label("preset.hint"), 170), 9, 94,
                    row.external() > 0 ? 0xff952027 : SHADOW, false);
        } else {
            g.text(font, fit(font, label("preset.hint"), 170), 9, 78, INK, false);
            g.text(font, fit(font, label("preset.help"), 170), 9, 94, SHADOW, false);
        }
    }

    private void send(int action, int index, int dest) {
        if (menu.presetView) menu.notice = null;
        ClientPacketDistributor.sendToServer(new Action(menu.session, ++menu.sequence, action, index, dest));
    }

    private void showTab(int tab) {
        boolean storage = tab != 0, build = tab == 2, presets = tab == 3;
        if (menu.storageView != storage || menu.buildView != (build || presets) || menu.presetView != presets) {
            send(VIEW, tab, 0);
            menu.storageView = storage;
            menu.buildView = build || presets;
            menu.presetView = presets;
            menu.quote = null;
            if (presets) selectKit(0);
            menu.notice = null;
            draggingScroll = isQuickCrafting = false;
            quickCraftSlots.clear();
            setDragging(false);
            hoveredSlot = null;
            hovered = null;
            toGrid = 0;
        }
        exchangeTab.setSelected(!storage);
        storageTab.setSelected(tab == 1);
        if (buildTab != null) {
            buildTab.setSelected(build || presets);
            buildTab.setMessage(label(presets ? "preset.back" : "build.tab"));
            presetsButton.visible = build;
            for (var kit : kits) kit.visible = presets;
            presetSource.visible = refreshQuote.visible = prepare.visible = presets;
            goal.visible = setGoal.visible = removeLine.visible = presets;
            for (var slot : hotbar) slot.visible = build;
            sourceButton.visible = refillCount.visible = budget.visible = applyButton.visible = stopButton.visible = build;
        }
        search.visible = categoryButton.visible = !storage;
        sortButton.visible = modeButton.visible = favoriteButton.visible = autoButton.visible = !storage;
        if (storage) {
            hovered = null;
            setFocused(null);
        }
        revision = -1;
    }

    private void refilter() {
        row = 0;
        revision = -1;
    }

    private Entry entry(Offer o) {
        return cache.computeIfAbsent(o.index(), index -> {
            var stack = o.item().createStack();
            var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
            int cat = stack.getItem() instanceof BlockItem ? 1 : stack.isDamageableItem() ? 2 :
                    stack.has(DataComponents.FOOD) ? 3 : 4;
            String mod = net.neoforged.fml.ModList.get().getModContainerById(id.getNamespace())
                    .map(m -> m.getModInfo().getDisplayName()).orElse(id.getNamespace());
            return new Entry(stack, id, name, (name + " " + id + " @" + id.getNamespace() + " @" + mod
                    + " " + label(CATEGORIES[cat]).getString()).toLowerCase(Locale.ROOT), cat);
        });
    }

    private void refresh() {
        var stars = menu.owner.getData(EnergyBackpack.STARS);
        if (menu.revision == revision && stars.equals(favorites)) return;
        revision = menu.revision;
        favorites = stars;
        categoryButton.setMessage(label(CATEGORIES[category]));
        sortButton.setMessage(label(SORT[sort]));
        modeButton.setMessage(label(showAll ? "show_all" : "available"));
        favoriteButton.setSelected(category == 6);
        autoButton.setSelected(category == 5);
        visible.clear();
        String needle = filter.strip().toLowerCase(Locale.ROOT);
        for (var offer : menu.offers.values()) {
            if (!showAll && offer.count().signum() == 0) continue;
            var e = entry(offer);
            if (!e.search.contains(needle) || category > 0 && category < 5 && e.category != category
                    || category == 5 && !offer.detail().auto() || category == 6 && !stars.contains(e.id)) continue;
            visible.add(offer);
        }
        Comparator<Offer> names = Comparator.comparing(o -> entry(o).name);
        Comparator<Offer> order = switch (sort) {
            case 1 -> Comparator.comparing(Offer::cost);
            case 2 -> Comparator.comparing(Offer::count).reversed();
            case 3 -> Comparator.comparing(o -> entry(o).id);
            default -> names;
        };
        visible.sort(order.thenComparing(names));
        row = Math.min(row, maxRow());
    }

    private int maxRow() { return Math.max(0, (visible.size() + 8) / 9 - 6); }

    public static String compact(BigInteger count) {
        String n = count.toString();
        if (n.length() <= 3) return n;
        int order = (n.length() - 1) / 3;
        if (order > 6) return n.charAt(0) + "e" + (n.length() - 1);
        int digits = n.length() - 3 * order;
        return n.substring(0, digits) + (digits == 1 && n.charAt(1) != '0' ? "." + n.charAt(1) : "")
                + " KMBTPE".charAt(order);
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int x, int y) {}

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float partial) {
        super.extractBackground(g, mx, my, partial);
        refresh();
        hovered = hit(mx, my);
        var progress = TechProgress.count();
        skills.setMessage(Component.literal(progress.learned() + " / " + progress.total()));
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        panel(g, 0, 0, imageWidth, imageHeight);
        g.verticalLine(185, 5, 230, SHADOW);
        g.verticalLine(186, 5, 230, TEXT);
        display(g, 189, 6, 98, 20);
        g.text(font, "EMC", 194, 12, GOLD, false);
        String amount = menu.balance.toString();
        if (font.width(amount) > 64) amount = compact(menu.balance);
        g.text(font, amount, 282 - font.width(amount), 12, ACCENT, false);
        display(g, 289, 6, 20, 20);
        slots(g, menu.slots.stream().filter(s -> s.isActive()).toList());
        if (!menu.getSlot(CHARGER).hasItem()) ghost(g, PEItems.KLEIN_STAR_EIN.asStack(), 291, 8);
        if (menu.lockedSlot() >= 0) {
            var lock = menu.getSlot(menu.lockedSlot());
            g.fill(lock.x, lock.y, lock.x + 16, lock.y + 16, BRASS);
        }
        g.text(font, fit(font, label(menu.storageView ? "craft" : toGrid == 0 ? "grid_help" : "grid_target", toGrid), 119), 190, 72, INK, false);
        g.text(font, "→", 249, 105, INK, false);
        if (!menu.module()) ghost(g, CreateEmc.MODULE.toStack(), 291, 52);
        if (!menu.storageView) ghost(g, new ItemStack(Items.FIRE_CHARGE), 291, 101);
        if (toGrid != 0) {
            var slot = menu.getSlot(toGrid);
            g.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, ACCENT);
        }
        if (menu.notice != null && menu.owner.tickCount < menu.noticeUntil) {
            g.text(font, fit(font, menu.notice, 119), 190, 181, 0xff952027, false);
        } else if (!menu.storageView) {
            g.text(font, fit(font, label(menu.scanning ? "scanning" : "results", visible.size()), 117), 191, 181, INK, false);
        }
        if (!menu.storageView) {
            display(g, 7, 24, 107, 16);
            drawOffers(g);
        } else if (menu.presetView) {
            drawPresets(g);
        } else if (menu.buildView) {
            drawBuilding(g);
        } else {
            g.text(font, label("cargo"), 9, 47, INK, false);
            g.text(font, label("cargo_hint"), 9, 131, SHADOW, false);
            g.text(font, label("move"), 191, 149, INK, false);
            g.text(font, fit(font, label("storage_pickup"), 119), 191, 163, INK, false);
        }
        g.pose().popMatrix();
    }

    private void ghost(GuiGraphicsExtractor g, ItemStack stack, int x, int y) {
        g.item(stack, x, y);
        g.fill(x, y, x + 16, y + 16, 0x998b867e);
    }

    private void drawOffers(GuiGraphicsExtractor g) {
        g.fill(7, 42, 171, 152, INK);
        g.fill(173, 42, 181, 152, SHADOW);
        int thumb = 43 + row * 94 / Math.max(1, maxRow());
        g.fill(174, thumb, 180, thumb + 14, maxRow() == 0 ? SHADE : BRASS);
        g.horizontalLine(174, 179, thumb + 2, GOLD);
        for (int i = 0; i < 54; i++) {
            int x = 9 + i % 9 * 18, y = 44 + i / 9 * 18;
            int index = row * 9 + i;
            var offer = index >= visible.size() ? null : visible.get(index);
            g.fill(x - 1, y - 1, x + 16, y + 16, offer != null && hovered == offer ? HOVER : 0xff514b46);
            if (offer == null) continue;
            var e = entry(offer);
            g.item(e.stack, x, y);
            g.pose().pushMatrix();
            if (offer.count().signum() == 0) g.fill(x, y, x + 16, y + 16, 0x99000000);
            boolean auto = offer.detail().auto();
            g.fill(x, y, x + 4, y + 4, auto ? GOLD : ACCENT);
            if (auto) g.fill(x + 1, y + 1, x + 3, y + 3, INK);
            if (favorites.contains(e.id)) g.text(font, "★", x + 9, y - 1, GOLD);
            String quantity = compact(offer.count());
            float scale = Math.min(.77f, 16f / font.width(quantity));
            g.pose().translate(x + 16 - font.width(quantity) * scale, y + 16 - 8 * scale);
            g.pose().scale(scale, scale);
            g.text(font, quantity, 0, 0, TEXT);
            g.pose().popMatrix();
        }
        if (visible.isEmpty()) g.centeredText(font, label("empty"), 89, 92, TEXT);
    }

    Offer hit(double mx, double my) {
        int x = (int)mx - leftPos - 8, y = (int)my - topPos - 43;
        if (menu.storageView || x < 0 || x >= 162 || y < 0 || y >= 108) return null;
        int i = row * 9 + y / 18 * 9 + x / 18;
        return i < visible.size() ? visible.get(i) : null;
    }

    private void chargerTooltip(GuiGraphicsExtractor g, int mx, int my) {
        var carried = menu.getCarried();
        var starStack = carried.isEmpty() ? menu.getSlot(CHARGER).getItem() : carried;
        var lines = new ArrayList<Component>();
        lines.add(label("charger").withStyle(ChatFormatting.GOLD));
        if (starStack.getItem() instanceof KleinStar star) {
            lines.add(starStack.getHoverName());
            lines.add(label("charge_level", star.getStoredEmc(starStack), star.getMaximumEmc(starStack))
                    .withStyle(ChatFormatting.AQUA));
            if (EnergyStore.wholeChargeRoom(starStack) == 0) lines.add(label("charged").withStyle(ChatFormatting.GREEN));
            else if (menu.balance.signum() <= 0) lines.add(label("charge_empty").withStyle(ChatFormatting.RED));
            else lines.add(label(carried.isEmpty() ? "reinsert" : "charge_cost", chargeAmount(starStack, menu.balance)));
        } else {
            lines.add(label("charge_help").withStyle(carried.isEmpty() ? ChatFormatting.AQUA : ChatFormatting.RED));
        }
        lines.add(label("charge_return").withStyle(ChatFormatting.GRAY));
        g.setTooltipForNextFrame(font, lines, Optional.empty(), mx, my);
    }

    private void starValue(List<Component> lines, ItemStack stack, long price) {
        if (price > 0 && stack.getItem() instanceof KleinStar star && star.getStoredEmc(stack) > 0)
            lines.add(label("star_value", Prices.client.stack(star.getDefaultInstance()), star.getStoredEmc(stack))
                    .withStyle(ChatFormatting.GOLD));
    }

    @Override protected List<Component> getTooltipFromContainerItem(ItemStack stack) {
        var lines = new ArrayList<>(super.getTooltipFromContainerItem(stack));
        if (menu.presetView && hoveredSlot != null && playerSlot(hoveredSlot.index))
            lines.add(label("preset.hint").withStyle(ChatFormatting.AQUA));
        if (hoveredSlot != null && directSlot(hoveredSlot.index)) {
            if (menu.storageView) {
                lines.add(label("move").withStyle(ChatFormatting.AQUA));
                lines.add(label("storage_pickup").withStyle(ChatFormatting.GRAY));
            } else {
                lines.add(label("pickup").withStyle(ChatFormatting.GRAY));
                if (stack.getItem() instanceof TechBook) {
                    lines.add(label("learn").withStyle(ChatFormatting.GOLD));
                    return lines;
                }
                long unit = payout(Prices.client, stack);
                var total = BigInteger.valueOf(unit).multiply(BigInteger.valueOf(stack.getCount()));
                starValue(lines, stack, unit);
                lines.add(unit > 0 ? label("deposit", total.toString(), unit).withStyle(ChatFormatting.AQUA)
                        : label("no_value").withStyle(ChatFormatting.RED));
            }
        }
        return lines;
    }

    @Override protected void extractTooltip(GuiGraphicsExtractor g, int mx, int my) {
        TechProgress.render(g, leftPos + 189, topPos + 191, 120, showSkills ? -1 : mx, my, 7);
        int x = mx - leftPos, y = my - topPos;
        if (showSkills) {
            TechProgress.details(g, font, topPos + 45);
        } else if (menu.presetView && menu.quote != null && presetIndex(x, y) >= 0) {
            var row = menu.quote.rows().get(presetIndex(x, y));
            var lines = new ArrayList<Component>();
            lines.add(row.item().createStack().getHoverName().copy().append(" × " + row.goal()));
            lines.add(amounts(row));
            if (row.external() > 0) lines.add(row.reason().copy().withStyle(ChatFormatting.RED));
            g.setTooltipForNextFrame(font, lines, Optional.empty(), mx, my);
        } else if (menu.presetView && menu.quote != null && x >= 8 && x < 180 && y >= 92 && y < 105
                && line < menu.quote.rows().size()) {
            var row = menu.quote.rows().get(line);
            if (row.external() > 0) g.setTooltipForNextFrame(font, row.reason(), mx, my);
        } else if (hovered != null) {
            var o = hovered;
            var d = o.detail();
            var e = entry(o);
            var lines = new ArrayList<Component>();
            lines.add(e.stack.getHoverName());
            lines.add(label("total", o.count().toString()).withStyle(ChatFormatting.AQUA));
            if (!d.auto() || o.count().signum() > 0 || o.cost().signum() > 0)
                lines.add(label(d.auto() ? "batch" : "unit", o.cost().toString()).withStyle(ChatFormatting.GOLD));
            lines.add(Component.translatable("create_emc.tech." + (d.auto() ? "made" : "direct")));
            if (d.auto() && d.required() == 0 && d.locked() == 0) lines.add(label("craft"));
            for (var tech : Tech.values()) if (((d.required() | d.locked()) & tech.bit()) != 0)
                lines.add(tech.title().copy().withStyle((d.locked() & tech.bit()) != 0 ? ChatFormatting.RED : ChatFormatting.GREEN));
            if (!d.missing().isEmpty()) {
                lines.add(label("missing", d.missing().getHoverName(), d.shortage()).withStyle(ChatFormatting.RED));
                var missing = ItemInfo.fromStack(d.missing());
                var restriction = Shortage.restriction(Prices.client, missing);
                if (restriction != null) lines.add(restriction.text(Prices.client, missing));
            }
            if (o.cost().compareTo(menu.balance) > 0) lines.add(label("lack", o.cost().subtract(menu.balance)).withStyle(ChatFormatting.RED));
            lines.add(Component.literal(e.id.toString()).withStyle(ChatFormatting.DARK_GRAY));
            lines.add(label(menu.getCarried().isEmpty() ? "clicks" : "top_up").withStyle(ChatFormatting.GRAY));
            lines.add(label("shortcuts").withStyle(ChatFormatting.GRAY));
            g.setTooltipForNextFrame(font, lines, Optional.empty(), mx, my);
        } else if (x >= 190 && x < 245 && y >= 28 && y < 44) {
            g.setTooltipForNextFrame(font, label("skills"), mx, my);
        } else if (hoveredSlot != null && hoveredSlot.index == CHARGER) {
            chargerTooltip(g, mx, my);
        } else if (x >= 189 && x < 287 && y >= 6 && y < 26) {
            g.setTooltipForNextFrame(font, Component.literal(menu.balance + " EMC"), mx, my);
        } else if (hoveredSlot != null && hoveredSlot.index == RECYCLE) {
            var stack = menu.getCarried();
            var lines = new ArrayList<Component>();
            long price = payout(Prices.client, stack);
            lines.add(label("recycle"));
            if (stack.getItem() instanceof TechBook) lines.add(label("learn"));
            else if (!stack.isEmpty()) {
                starValue(lines, stack, price);
                lines.add(price > 0 ? label("payout", price) : label("no_value").withStyle(ChatFormatting.RED));
            }
            g.setTooltipForNextFrame(font, lines, Optional.empty(), mx, my);
        } else if (hoveredSlot != null && hoveredSlot.index == UPGRADE && !menu.module()) {
            g.setTooltipForNextFrame(font, label("auto_help"), mx, my);
        } else super.extractTooltip(g, mx, my);
    }

    private void scrollTo(double y) {
        row = Mth.clamp((int)Math.round((y - topPos - 50) * maxRow() / 94.0), 0, maxRow());
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (!menu.storageView && dy != 0) {
            row = Mth.clamp(row - (int)Math.signum(dy), 0, maxRow());
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        int button = event.button();
        double y = event.y();
        if (draggingScroll) { scrollTo(y); return true; }
        if (button == consumed) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        int button = event.button();
        draggingScroll = false;
        if (consumed != -1) {
            if (button == consumed) consumed = -1;
            return true;
        }
        return super.mouseReleased(event);
    }

    private boolean directSlot(int index) {
        return !menu.buildView && index != menu.lockedSlot() && (playerSlot(index) || menu.storageView && cargoSlot(index));
    }

    private void transfer(int index, ItemStack stack, int button) {
        menu.notice = null;
        consumed = button;
        ClientPacketDistributor.sendToServer(new Transfer(menu.session, ++menu.sequence, menu.storageView,
                index, button == MOUSE_BUTTON_RIGHT, stack.copy()));
    }

    private Slot slotAt(double x, double y) {
        for (var slot : menu.slots)
            if (slot.isActive() && isHovering(slot.x, slot.y, 16, 16, x, y)) return slot;
        return null;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int button = event.button();
        double x = event.x(), y = event.y();
        if (minecraft.options.keyInventory.matchesMouse(event)) { onClose(); return true; }
        if (consumed != -1) return true;
        if (showSkills) { showSkills = false; consumed = button; return true; }
        if (menu.presetView && button == MOUSE_BUTTON_LEFT) {
            int hit = presetIndex((int)x - leftPos, (int)y - topPos);
            var sample = slotAt(x, y);
            if (hit >= 0 || sample != null && playerSlot(sample.index) && sample.hasItem() && menu.getCarried().isEmpty()) {
                setFocused(null);
                consumed = button;
                if (hit >= 0) {
                    line = hit;
                    goal.setValue(Integer.toString(menu.quote.rows().get(hit).goal()));
                } else if (ready()) {
                    line = Math.min(Presets.LINES - 1, menu.quote.rows().size());
                    send(Presets.ADD, sample.index, 0);
                }
                return true;
            }
        }
        if (!(menu.presetView && goal.isMouseOver(x, y)) && !search.isMouseOver(x, y) && !(menu.buildView && (budget.isMouseOver(x, y) || refillCount.isMouseOver(x, y)))) setFocused(null);
        var tab = exchangeTab.isMouseOver(x, y) ? exchangeTab : storageTab.isMouseOver(x, y) ? storageTab : buildTab;
        if (tab != null && tab.isMouseOver(x, y)) {
            consumed = button;
            tab.mouseClicked(event, doubleClick);
            return true;
        }
        if (!menu.storageView && x >= leftPos + 173 && x < leftPos + 182 && y >= topPos + 42 && y < topPos + 152) {
            draggingScroll = true;
            consumed = button;
            scrollTo(y);
            return true;
        }
        var slot = slotAt(x, y);
        if (button == MOUSE_BUTTON_LEFT || button == MOUSE_BUTTON_RIGHT) {
            var carried = menu.getCarried();
            if (slot != null && slot.index == RECYCLE && !carried.isEmpty()) {
                transfer(RECYCLE, carried, button);
                return true;
            }
            if (slot != null && directSlot(slot.index) && slot.hasItem() && carried.isEmpty()
                    && (event.hasShiftDown() || menu.storageView && !event.hasControlDown())) {
                transfer(slot.index, slot.getItem(), button);
                return true;
            }
        }
        var o = hit(x, y);
        if (o != null && (button == MOUSE_BUTTON_LEFT || button == MOUSE_BUTTON_RIGHT || button == MOUSE_BUTTON_MIDDLE)) {
            consumed = button;
            int dest = toGrid != 0 ? toGrid : event.hasShiftDown() && button == MOUSE_BUTTON_LEFT ? SHIFT : CURSOR;
            if (button == MOUSE_BUTTON_MIDDLE) send(FAVORITE, o.index(), 0);
            else if (o.count().signum() > 0 && (menu.getCarried().isEmpty() || event.hasControlDown())) {
                send(button == MOUSE_BUTTON_RIGHT ? ONE : TAKE, o.index(), dest);
                toGrid = 0;
            }
            return true;
        }
        if (!menu.storageView && slot != null && slot.index >= 1 && slot.index <= 9 && event.hasAltDown()) {
            consumed = button;
            toGrid = toGrid == slot.index ? 0 : slot.index;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) { onClose(); return true; }
        if (getFocused() instanceof EditBox box && box.visible) {
            if (event.isConfirmation()) setFocused(null);
            else box.keyPressed(event);
            return true;
        }
        if (minecraft.options.keyInventory.matches(event)) { onClose(); return true; }
        if (!menu.storageView && hovered != null) for (int i = 0; i < 9; i++)
            if (minecraft.options.keyHotbarSlots[i].matches(event)) {
                send(TAKE, hovered.index(), HOTBAR + i);
                return true;
            }
        return super.keyPressed(event);
    }
}
