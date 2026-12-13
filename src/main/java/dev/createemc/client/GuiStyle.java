package dev.createemc.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;

public final class GuiStyle {
    public static final int INK = 0xFF2D2B28;
    public static final int PANEL = 0xFFCEC9BE;
    public static final int SHADE = 0xFFAEA99F;
    public static final int SHADOW = 0xFF69645C;
    public static final int BRASS = 0xFFBC8B43;
    public static final int GOLD = 0xFFF2CB73;
    public static final int TEXT = 0xFFF4F0E6;
    public static final int MUTED = 0xFFC3BFB5;
    public static final int HOVER = 0xFF594830;
    public static final int ACCENT = 0xFF9ADCD4;

    private GuiStyle() {}

    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, INK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, SHADOW);
        g.fill(x + 1, y + 1, x + w - 3, y + h - 3, TEXT);
        g.fill(x + 3, y + 3, x + w - 3, y + h - 3, PANEL);
    }

    public static void display(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, BRASS);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, INK);
        g.horizontalLine(x + 2, x + w - 3, y + 1, GOLD);
    }

    public static void slots(GuiGraphicsExtractor g, Iterable<Slot> slots) {
        for (var slot : slots) {
            int x = slot.x;
            int y = slot.y;
            g.fill(x - 1, y - 1, x + 17, y + 17, SHADOW);
            g.fill(x, y, x + 17, y + 17, TEXT);
            g.fill(x, y, x + 16, y + 16, 0xFF8B867E);
        }
    }

    public static String fit(Font font, Component component, int maxWidth) {
        String value = component.getString();
        if (font.width(value) <= maxWidth) return value;
        return font.plainSubstrByWidth(value, maxWidth - font.width("…")) + "…";
    }

    public static final class BrassButton extends Button {
        private boolean selected;

        public BrassButton(int x, int y, int width, int height, Component message, OnPress press) {
            this(x, y, width, height, message, press, DEFAULT_NARRATION);
        }

        public BrassButton(int x, int y, int width, int height, Component message, OnPress press,
                           CreateNarration narration) {
            super(x, y, width, height, message, press, narration);
        }

        public void setSelected(boolean selected) { this.selected = selected; }

        @Override protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
            int x = getX(), y = getY(), right = getRight(), bottom = getBottom();
            boolean highlight = active && isHoveredOrFocused();
            g.fill(x, y, right, bottom, highlight ? GOLD : active ? INK : SHADOW);
            g.fill(x + 1, y + 1, right - 1, bottom - 1, active ? BRASS : MUTED);
            g.fill(x + 1, y + 2, right - 1, bottom - 1, !active ? SHADOW : highlight ? HOVER : INK);
            if (selected) g.fill(x + 2, bottom - 3, right - 2, bottom - 1, GOLD);
            var font = Minecraft.getInstance().font;
            int color = !active ? MUTED : selected || highlight ? GOLD : TEXT;
            g.centeredText(font, fit(font, getMessage(), getWidth() - 4), x + getWidth() / 2,
                    y + (getHeight() - 8) / 2, color);
        }
    }
}
