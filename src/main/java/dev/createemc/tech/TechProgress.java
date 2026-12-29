package dev.createemc.tech;

import static dev.createemc.client.GuiStyle.*;

import dev.createemc.CreateEmc;
import java.util.List;
import com.yaskulsky.equivox.gameObjs.gui.GUITransmutation;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class TechProgress {
    private static final Tech[] BOOKS = Tech.values();

    private TechProgress() {}

    @SubscribeEvent
    public static void renderTable(ScreenEvent.Render.Post event) {
        if (event.getScreen() instanceof GUITransmutation table) {
            render(event.getGuiGraphics(), table.getLeftPos(), Math.max(0, table.getTopPos() - 22),
                    table.getImageWidth(), event.getMouseX(), event.getMouseY());
        }
    }

    private static boolean enabled(Tech tech) {
        return !Rules.SPEC.isLoaded() || Rules.enabled.get(tech).get();
    }

    public record Count(int learned, int total) {}

    public static Count count() {
        int total = 0, learned = 0;
        for (Tech tech : BOOKS) {
            if (tech == Tech.ALL || !enabled(tech)) continue;
            total++;
            if ((Prices.client.mask & tech.bit()) != 0) learned++;
        }
        return new Count(learned, total);
    }

    private static int visibleCount() {
        int visible = 0;
        for (Tech tech : BOOKS) if (enabled(tech)) visible++;
        return visible;
    }

    public static void render(GuiGraphicsExtractor g, int x, int y, int width, int mouseX, int mouseY) {
        render(g, x, y, width, mouseX, mouseY, BOOKS.length);
    }

    public static void render(GuiGraphicsExtractor g, int x, int y, int width, int mouseX, int mouseY, int columns) {
        int visible = visibleCount();
        if (visible == 0) return;
        columns = Math.min(visible, columns);
        int pitch = Math.min(20, (width - 6) / columns);
        int start = x + (width - pitch * columns) / 2;
        display(g, x, y, width, 20 * Math.ceilDiv(visible, columns));
        Tech hovered = null;
        int i = 0;
        for (Tech tech : BOOKS) {
            if (!enabled(tech)) continue;
            int left = start + i % columns * pitch;
            int top = y + i / columns * 20;
            i++;
            boolean learned = (Prices.client.mask & tech.bit()) != 0;
            if (mouseX >= left && mouseX < left + pitch && mouseY >= top && mouseY < top + 20) {
                hovered = tech;
                g.fill(left, top + 2, left + pitch, top + 19, HOVER);
            }
            TechIcons.draw(g, tech, learned, left + (pitch - 16) / 2, top + 2, 16);
        }
        if (hovered != null) {
            boolean learned = (Prices.client.mask & hovered.bit()) != 0;
            Count progress = count();
            g.setTooltipForNextFrame(Minecraft.getInstance().font, List.of(hovered.title(),
                    Component.translatable("create_emc.tech." + hovered.id()),
                    Component.translatable("create_emc.tech." + (learned ? "known" : "new"))
                            .withStyle(learned ? ChatFormatting.GREEN : ChatFormatting.GRAY),
                    Component.translatable("create_emc.tech.progress", progress.learned(), progress.total())
                            .withStyle(ChatFormatting.GOLD)), java.util.Optional.empty(), mouseX, mouseY);
        }
    }

    public static void details(GuiGraphicsExtractor g, Font font, int preferredY) {
        int mask = Prices.client.mask;
        int width = Math.min(420, g.guiWidth() - 8);
        int visible = visibleCount();
        if (visible == 0) return;
        int height = visible * 14 + 12;
        int x = (g.guiWidth() - width) / 2;
        int y = Math.max(2, Math.min(preferredY, g.guiHeight() - height - 2));
        g.pose().pushMatrix();
        g.nextStratum();
        display(g, x, y, width, height);
        int row = y + 7;
        for (Tech tech : BOOKS) {
            if (!enabled(tech)) continue;
            boolean learned = (mask & tech.bit()) != 0;
            int color = learned ? ACCENT : MUTED;
            var status = Component.translatable("create_emc.tech." + (learned ? "known" : "new"));
            var line = tech.title().copy().append(" · ").append(Component.translatable("create_emc.tech." + tech.id()));
            int statusX = x + width - 8 - font.width(status);
            if (tech == Tech.ALL) g.horizontalLine(x + 5, x + width - 6, row - 3, BRASS);
            TechIcons.draw(g, tech, learned, x + 5, row - 2, 12);
            g.text(font, status, statusX, row, color, false);
            float scale = Math.min(1f, (statusX - x - 26f) / font.width(line));
            g.pose().pushMatrix();
            g.pose().translate(x + 20, row + 4 * (1 - scale));
            g.pose().scale(scale, scale);
            g.text(font, line, 0, 0, learned ? TEXT : MUTED, false);
            g.pose().popMatrix();
            row += 14;
        }
        g.pose().popMatrix();
    }
}
