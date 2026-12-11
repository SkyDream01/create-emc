package dev.createemc.crate;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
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
    private static final int PANEL = 0xFF282725;
    private static final int GOLD = 0xFFF2CB73;
    private static final int TEXT = 0xFFF4F0E6;
    private static final int MUTED = 0xFFBBBBB4;
    private final CrateMenu menu;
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

    CrateTargetScreen(CrateMenu menu) {
        super(text("standalone"));
        this.menu = menu;
    }

    @Override protected void init() {
        panelWidth = Math.min(288, width - 12);
        panelHeight = Math.min(258, height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int footer = top + panelHeight - 28;
        int buttonWidth = Math.min(112, (panelWidth - 28) / 2);
        boolean browsing = selection.isEmpty();
        EditBox search = browsing ? addRenderableWidget(new EditBox(font, left + 10, top + 24,
                panelWidth - 20, 18, text("search_items"))) : null;
        int listTop = top + (browsing ? 50 : 86);
        rows = addRenderableWidget(new Rows(listTop, footer - 7 - listTop));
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
            addRenderableWidget(Button.builder(text("back_to_list"), ignored -> pendingNavigation = this::onClose)
                    .bounds(left + 10, footer, buttonWidth, 20).build());
        }
        addRenderableWidget(Button.builder(text("back_to_crate"), ignored -> minecraft.gui.popScreenLayer())
                .bounds(left + panelWidth - buttonWidth - 10, footer, buttonWidth, 20).build());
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
        if (!selection.isEmpty() && shownPreview != menu.preview()) showPreview(menu.preview());
    }

    private void showCatalog(double scroll) {
        String filter = query.strip().toLowerCase(Locale.ROOT);
        rows.showItems(filter.isEmpty() ? catalog : catalogSearch.search(filter), scroll);
    }

    private void select(ItemStack item) {
        catalogScroll = rows.scrollAmount();
        selection = item;
        int request = menu.beginPreview();
        ClientPacketDistributor.sendToServer(new SetTargetPayload(menu.containerId, request, BuiltInRegistries.ITEM.getKey(item.getItem())));
        rebuildWidgets();
    }

    private void showPreview(CraftingPreviewPayload preview) {
        shownPreview = preview;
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
        if (selection.isEmpty()) {
            minecraft.gui.popScreenLayer();
        } else {
            selection = ItemStack.EMPTY;
            rebuildWidgets();
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        graphics.fill(0, 0, width, height, 0x99000000);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xFFAA814A);
        graphics.fill(left + 1, top + 1, left + panelWidth - 1, top + panelHeight - 1, PANEL);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractRenderState(graphics, mouseX, mouseY, tick);
        graphics.centeredText(font, selection.isEmpty() ? text("choose_item") : title, width / 2, top + 10, GOLD);
        if (selection.isEmpty()) {
            if (rows.children().isEmpty()) {
                graphics.centeredText(font, text("no_search_results"), width / 2, rows.getY() + 12, MUTED);
            }
            return;
        }
        graphics.item(selection, left + 12, top + 28);
        graphics.text(font, trimmed(selection.getHoverName(), panelWidth - 46), left + 34, top + 32, TEXT);
        var summary = shownPreview == null ? text("preview.loading") : shownPreview.summary();
        graphics.textWithWordWrap(font, summary, left + 12, top + 50, panelWidth - 24, TEXT);
        if (shownPreview != null && !shownPreview.materials().isEmpty()) {
            graphics.text(font, text("preview.missing"), left + 12, top + 73, GOLD);
        }
    }

    private String trimmed(Component component, int maxWidth) {
        String value = component.getString();
        if (font.width(value) <= maxWidth) return value;
        return font.plainSubstrByWidth(value, maxWidth - font.width("…")) + "…";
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
            graphics.fill(getX(), getY(), getRight(), getBottom(), 0xFF1D1C1A);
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
            if (hovered) graphics.fill(x, y, x + width, y + height, 0xFF3D3730);
            graphics.item(item, x + 3, y + 3);
            graphics.text(font, trimmed(name, width - 28), x + 24, y + 2, TEXT);
            graphics.text(font, trimmed(subtitle, width - 28), x + 24, y + 13, MUTED, false);
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (selection.isEmpty()) pendingNavigation = () -> select(item);
            return super.mouseClicked(event, doubleClick);
        }

        @Override public Component getNarration() { return name.copy().append(". ").append(subtitle); }
    }
}
