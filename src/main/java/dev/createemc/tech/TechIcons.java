package dev.createemc.tech;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.createemc.CreateEmc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class TechIcons {
    private static final int SIZE = 64;
    private static final int WIDTH = SIZE * Tech.values().length;
    private static final ResourceLocation ATLAS = ResourceLocation.fromNamespaceAndPath(CreateEmc.ID, "tech_icons");
    private static boolean dirty = true;

    private TechIcons() {}

    @SubscribeEvent
    public static void reload(ModelEvent.BakingCompleted event) { dirty = true; }

    static void draw(GuiGraphics g, Tech tech, boolean learned, int x, int y, int size) {
        if (dirty) {
            g.flush();
            bake();
            dirty = false;
        }
        RenderSystem.enableBlend();
        g.blit(ATLAS, x, y, size, size, tech.ordinal() * SIZE, learned ? 0 : SIZE, SIZE, SIZE, WIDTH, SIZE * 2);
        RenderSystem.disableBlend();
    }

    // Render the book emblems once per resource reload. Keep transparency when desaturating the second row.
    private static void bake() {
        var mc = Minecraft.getInstance();
        var target = new TextureTarget(WIDTH, SIZE * 2, true, Minecraft.ON_OSX);
        var pixels = new NativeImage(WIDTH, SIZE * 2, false);
        var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting = RenderSystem.getVertexSorting();
        try {
            target.setClearColor(0, 0, 0, 0);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, WIDTH / 4f, 32, 0, -20000, 20000),
                    VertexSorting.ORTHOGRAPHIC_Z);
            var gui = new GuiGraphics(mc, mc.renderBuffers().bufferSource());
            for (Tech tech : Tech.values()) {
                var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(TechBookModels.emblem(tech)));
                gui.renderItem(item.getDefaultInstance(), tech.ordinal() * 16, 0);
            }
            RenderSystem.bindTexture(target.getColorTextureId());
            pixels.downloadTexture(0, false);
        } finally {
            RenderSystem.setProjectionMatrix(projection, sorting);
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
        pixels.flipY();
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int abgr = pixels.getPixelRGBA(x, y);
                int gray = ((abgr & 255) * 30 + (abgr >> 8 & 255) * 59 + (abgr >> 16 & 255) * 11) / 100;
                pixels.setPixelRGBA(x, y + SIZE, (abgr & 0xff000000) | gray * 0x010101);
            }
        }
        mc.getTextureManager().register(ATLAS, new DynamicTexture(pixels));
    }
}
