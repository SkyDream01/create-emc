package dev.createemc.tech;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

final class TechIcons {
    private TechIcons() {}

    static void draw(GuiGraphicsExtractor g, Tech tech, boolean learned, int x, int y, int size) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(TechBookModels.emblem(tech)));
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(size / 16f, size / 16f);
        g.item(item.getDefaultInstance(), 0, 0);
        if (!learned) g.fill(0, 0, 16, 16, 0xA02D2B28);
        g.pose().popMatrix();
    }
}
