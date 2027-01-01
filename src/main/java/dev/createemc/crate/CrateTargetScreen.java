package dev.createemc.crate;

import static dev.createemc.client.GuiStyle.*;

import dev.createemc.tech.TechProgress;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.searchtree.SearchTree;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

final class CrateTargetScreen extends Screen {
    private EditBox search;
    private final CrateMenu menu;
    private final boolean supply;
    private List<ItemStack> catalog;
    private SearchTree<ItemStack> catalogSearch;
    private String query = "";
    private ItemStack selection = ItemStack.EMPTY;
    private Runnable pendingNavigation;
    private CraftingPreviewPayload shownPreview;
    private Rows rows;
    private double catalogScroll;
    private int panelWidth;
    private int panelHeight;
    private int left;
    private int top;
    private boolean configuring;
    private boolean maintain;
    private String amount = "1";
    private String threshold = "16";
    private int delay;
    private int requestId;
    private EditBox amountBox;
    private BrassButton submit;

    static CrateTargetScreen order(CrateMenu menu) {
        var screen = new CrateTargetScreen(menu, false);
        screen.configuring = true;
        screen.selection = menu.getSlot(CrateEntity.STOCK).getItem().copy();
        screen.maintain = menu.mode() == StockOrder.Mode.MAINTAIN;
        if (screen.maintain) screen.threshold = Integer.toString(menu.minimum());
        if (screen.maintain) screen.amount = Integer.toString(menu.goal());
        screen.changed();
        return screen;
    }

    CrateTargetScreen(CrateMenu menu, boolean supply) {
        super(text(supply ? "supply" : "stock"));
        this.supply = supply;
        this.menu = menu;
    }

    @Override protected void init() {
        panelWidth = Math.min(288, width - 12);
        panelHeight = Math.min(supply && !selection.isEmpty() ? 119 : 258, height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int footer = top + panelHeight - 28;
        int buttonWidth = Math.min(112, (panelWidth - 28) / 2);
        boolean browsing = selection.isEmpty();
        search = browsing ? addRenderableWidget(new EditBox(font, left + 15, top + 32,
                panelWidth - 30, 10, text("search_items"))) : null;
        int listTop = top + (browsing ? 50 : 144);
        rows = supply && !browsing ? null : addRenderableWidget(new Rows(listTop, footer - (browsing ? 30 : 7) - listTop));
        if (search != null) {
            if (catalog == null) {
                var features = minecraft.level.enabledFeatures();
                catalog = BuiltInRegistries.ITEM.stream()
                        .filter(item -> item != Items.AIR && item.isEnabled(features))
                        .map(item -> item.getDefaultInstance())
                        .sorted(Comparator.comparing(item -> item.getHoverName().getString(), String.CASE_INSENSITIVE_ORDER))
                        .toList();
                catalogSearch = SearchTree.plainText(catalog, item -> {
                    var id = BuiltInRegistries.ITEM.getKey(item.getItem());
                    return Stream.of(item.getHoverName().getString(), id.toString(), id.getPath().replace('_', ' '));
                });
            }
            search.setBordered(false);
            search.setTextColor(TEXT);
            search.setHint(text("search_items"));
            search.setMaxLength(256);
            search.setValue(query);
            search.setResponder(value -> {
                if (query.equals(value)) return;
                query = value;
                showCatalog(0);
            });
            showCatalog(catalogScroll);
        } else {
            showPreview(menu.preview());
            if (!supply) controls(footer);
            else addRenderableWidget(new BrassButton(left + 10, footer, buttonWidth, 20,
                    text("back_to_list"), ignored -> pendingNavigation = this::onClose));
        }
        addRenderableWidget(new BrassButton(left + panelWidth - buttonWidth - 10, footer, buttonWidth, 20,
                text("back_to_crate"), ignored -> minecraft.gui.popScreenLayer()));
    }

    private void controls(int footer) {
        for (int i = 0; i < 2; i++) {
            boolean keep = i == 1;
            var tab = addRenderableWidget(new BrassButton(left + 10 + i * 88, top + 41, 85, 18,
                    text(keep ? "keep" : "fixed"), ignored -> {
                if (maintain == keep) return;
                maintain = keep;
                if (keep && number(amount) < number(threshold)) amount = "32";
                changed();
                pendingNavigation = this::rebuildWidgets;
            }));
            tab.setSelected(keep == maintain);
        }
        if (maintain) numberBox(52, threshold, value -> threshold = value);
        amountBox = numberBox(151, amount, value -> amount = value);
        addRenderableWidget(new BrassButton(left + 190, top + 64, 29, 18, Component.literal("1"),
                ignored -> amountBox.setValue("1")));
        addRenderableWidget(new BrassButton(left + 221, top + 64, 56, 18, text("stack"),
                ignored -> amountBox.setValue(Integer.toString(Math.min(64, selection.getMaxStackSize())))));
        submit = addRenderableWidget(new BrassButton(left + 10, footer, 112, 20,
                text(menu.running() ? "replace" : "submit"), ignored -> {
            if (!valid() || menu.preview() == null) return;
            ClientPacketDistributor.sendToServer(payload(true));
            minecraft.gui.popScreenLayer();
        }));
        submit.active = valid() && menu.preview() != null;
    }

    private EditBox numberBox(int x, String initial, java.util.function.Consumer<String> update) {
        var field = addRenderableWidget(new EditBox(font, left + x, top + 64, 36, 18, text(x == 52 ? "below" : "amount")));
        field.setMaxLength(4);
        field.setValue(initial);
        field.setResponder(value -> {
            update.accept(value);
            changed();
        });
        return field;
    }

    private static int number(String s) { return s.matches("[0-9]{1,4}") ? Integer.parseInt(s) : 0; }

    private boolean valid() {
        return (!maintain || number(threshold) > 0)
                && StockOrder.valid(selection, maintain ? number(threshold) : 0, number(amount));
    }

    private StockPayload payload(boolean submit) {
        return new StockPayload(menu.containerId, requestId, maintain ? number(threshold) : 0, number(amount), submit);
    }

    private void changed() {
        requestId = menu.beginPreview();
        delay = 4;
        if (submit != null) submit.active = false;
    }

    @Override protected void repositionElements() {
        if (selection.isEmpty() && rows != null) catalogScroll = rows.scrollAmount();
        super.repositionElements();
    }

    @Override public void tick() {
        if (pendingNavigation != null) {
            Runnable navigation = pendingNavigation;
            pendingNavigation = null;
            navigation.run();
        }
        if (selection.isEmpty()) return;
        if (!supply && delay > 0 && --delay == 0 && valid()) ClientPacketDistributor.sendToServer(payload(false));
        if (shownPreview != menu.preview()) showPreview(menu.preview());
        if (!supply) submit.active = valid() && shownPreview != null;
    }

    private void showCatalog(double scroll) {
        String filter = query.strip().toLowerCase(Locale.ROOT);
        rows.showItems(filter.isEmpty() ? catalog : catalogSearch.search(filter), scroll);
    }

    private void select(ItemStack item) {
        catalogScroll = rows.scrollAmount();
        selection = item;
        amount = "1";
        maintain = false;
        delay = 0;
        requestId = menu.beginPreview();
        ClientPacketDistributor.sendToServer(new SetTargetPayload(menu.containerId, requestId, supply, BuiltInRegistries.ITEM.getKey(item.getItem())));
        rebuildWidgets();
    }

    private void showPreview(CraftingPreviewPayload preview) {
        shownPreview = preview;
        if (supply) return;
        rows.showItems(List.of(), 0);
        if (preview == null) return;
        for (var material : preview.materials()) {
            var name = text("material_count", material.count(), material.item().getHoverName());
            rows.addItem(material.item(), name, material.status());
        }
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (selection.isEmpty() && getFocused() == rows && rows.getSelected() != null
                && event.isSelection()) {
            select(rows.getSelected().item);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public void onClose() {
        if (configuring || selection.isEmpty()) {
            minecraft.gui.popScreenLayer();
        } else {
            selection = ItemStack.EMPTY;
            rebuildWidgets();
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        graphics.fill(0, 0, width, height, 0x99000000);
        panel(graphics, left, top, panelWidth, panelHeight);
        display(graphics, left + 6, top + 6, panelWidth - 12, 18);
        if (search != null) {
            graphics.fill(left + 9, top + 27, left + panelWidth - 9, top + 45, search.isFocused() ? BRASS : SHADOW);
            graphics.fill(left + 10, top + 28, left + panelWidth - 10, top + 44, INK);
        } else {
            if (supply) display(graphics, left + 9, top + 27, panelWidth - 18, 57);
            else display(graphics, left + 9, top + 86, panelWidth - 18, 43);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractRenderState(graphics, mouseX, mouseY, tick);
        var current = menu.getSlot(supply ? CrateEntity.SUPPLY : CrateEntity.STOCK).getItem();
        var heading = text("current", title, current.isEmpty() ? text("unset") : current.getHoverName());
        graphics.centeredText(font, fit(font, heading, panelWidth - 20), width / 2, top + 11, GOLD);
        if (selection.isEmpty()) {
            if (rows.children().isEmpty()) {
                graphics.centeredText(font, text("no_search_results"), width / 2, rows.getY() + 12, MUTED);
            }
            var progress = TechProgress.count();
            graphics.text(font, Component.translatable("create_emc.tech.progress", progress.learned(), progress.total()),
                    left + 11, top + panelHeight - 22, INK, false);
            TechProgress.render(graphics, left + 10, top + panelHeight - 51, panelWidth - 20, mouseX, mouseY);
            return;
        }
        if (!supply) {
            graphics.text(font, fit(font, menu.progress(), panelWidth - 22), left + 11, top + 28, INK, false);
            graphics.text(font, fit(font, text(menu.status().key()), 85), left + 191, top + 46, INK, false);
            if (maintain) graphics.text(font, fit(font, text("below"), 40), left + 10, top + 69, INK, false);
            graphics.text(font, fit(font, text(maintain ? "until" : "amount"), 57), left + 91, top + 69, INK, false);
            var summary = !valid() ? text("invalid", CrateEntity.STORAGE * Math.min(64, selection.getMaxStackSize()))
                    : shownPreview == null ? text("preview.loading") : shownPreview.summary();
            graphics.textWithWordWrap(font, summary, left + 12, top + 92, panelWidth - 24, TEXT);
            boolean linked = maintain && ItemStack.isSameItemSameComponents(selection, menu.getSlot(CrateEntity.SUPPLY).getItem());
            graphics.text(font, fit(font, text(linked ? "linked_help" : "preview.missing"), panelWidth - 22),
                    left + 11, top + 132, INK, false);
            return;
        }
        graphics.item(selection, left + 12, top + 31);
        graphics.text(font, fit(font, selection.getHoverName(), panelWidth - 46), left + 34, top + 35, TEXT);
        var summary = shownPreview == null ? text("setting") : shownPreview.summary();
        graphics.textWithWordWrap(font, summary, left + 12, top + 50, panelWidth - 24, TEXT);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("create_emc.crate." + key, args);
    }

    private final class Rows extends ObjectSelectionList<Row> {
        Rows(int y, int height) {
            super(CrateTargetScreen.this.minecraft, panelWidth - 20, height, y, 25);
            setX(left + 10);
        }

        void addItem(ItemStack item, Component name, Component subtitle) {
            addEntry(new Row(item, name, subtitle));
        }

        void showItems(List<ItemStack> items, double scroll) {
            setFocused(null);
            clearEntries();
            for (ItemStack item : items) {
                var id = BuiltInRegistries.ITEM.getKey(item.getItem());
                addItem(item, item.getHoverName(), Component.literal(id.toString()));
            }
            setScrollAmount(scroll);
        }

        @Override public int getRowWidth() { return getWidth() - 18; }

        @Override protected int scrollBarX() { return getRight() - 6; }

        @Override protected void extractListBackground(GuiGraphicsExtractor graphics) {
            graphics.fill(getX(), getY(), getRight(), getBottom(), INK);
        }
    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final ItemStack item;
        private final Component name;
        private final Component subtitle;

        Row(ItemStack item, Component name, Component subtitle) {
            this.item = item;
            this.name = name;
            this.subtitle = subtitle;
        }

        @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float tick) {
            int x = getX();
            int y = getY();
            int width = getWidth();
            int height = getHeight();
            if (hovered) graphics.fill(x, y, x + width, y + height, HOVER);
            graphics.item(item, x + 3, y + 3);
            graphics.text(font, fit(font, name, width - 28), x + 24, y + 2, TEXT);
            graphics.text(font, fit(font, subtitle, width - 28), x + 24, y + 13, MUTED, false);
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (selection.isEmpty()) pendingNavigation = () -> select(item);
            return super.mouseClicked(event, doubleClick);
        }

        @Override public Component getNarration() { return name.copy().append(". ").append(subtitle); }
    }
}
