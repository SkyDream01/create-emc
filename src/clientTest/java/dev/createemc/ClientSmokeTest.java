package dev.createemc;

import com.mojang.logging.LogUtils;
import dev.createemc.mixin.ItemLayers;
import dev.createemc.mixin.LayerTransform;
import dev.createemc.tech.TechBook;
import dev.createemc.tech.TechProgress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.commands.Commands;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.WorldDataConfiguration;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Resource checks, with an optional end-to-end run in a disposable development world. */
@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class ClientSmokeTest {
    private static CompletableFuture<Void> loading;
    private static boolean submitted;

    // 26.3 binds item components when loading the data packs for a world.
    // Use the normal registry and tag loader without creating or saving a level.
    private static CompletableFuture<Void> loadComponents(Minecraft client) {
        var packs = new WorldLoader.PackConfig(ServerPacksSource.createVanillaTrustedRepository(),
                WorldDataConfiguration.DEFAULT, false, true);
        var config = new WorldLoader.InitConfig(packs, Commands.CommandSelection.INTEGRATED, LevelBasedPermissionSet.GAMEMASTER);
        return WorldLoader.load(config, context -> new WorldLoader.DataLoadOutput<>(null, context.datapackDimensions()),
                (resources, managers, registries, cookie) -> {
                    resources.close();
                    return null;
                }, Util.backgroundExecutor(), client);
    }

    private static void checkSprite(TextureAtlasSprite sprite, Object id) {
        if (sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()))
            throw new AssertionError("Unresolved texture for " + id);
    }

    private static int checkFaces(List<BakedQuad> faces, Object id) {
        for (var face : faces) checkSprite(face.materialInfo().sprite(), id);
        return faces.size();
    }

    private static void checkEmblem(LayerTransform layer, List<BakedQuad> faces, Object id) {
        var point = new org.joml.Vector3f();
        for (var face : faces) {
            for (int i = 0; i < 4; i++) {
                layer.createEmc$local().transformPosition(face.position(i), point).mul(16);
                if (!point.isFinite() || point.z <= 10.25f || point.z > 11.25f
                        || Math.abs(point.x - 8.5f) > 3.88f || Math.abs(point.y - 8.5f) > 3.88f)
                    throw new AssertionError("Emblem outside the cover panel on " + id);
            }
        }
    }

    @SubscribeEvent
    public static void render(ScreenEvent.Render.Post event) {
        var client = Minecraft.getInstance();
        if (submitted || client.gui.overlay() != null) return;
        if (loading == null) loading = loadComponents(client);
        if (!loading.isDone()) return;
        loading.join();
        var gui = event.getGuiGraphics();
        int items = 0, states = 0;
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!CreateEmc.ID.equals(id.getNamespace())) continue;
            var item = BuiltInRegistries.ITEM.getValue(id);
            var stack = item.getDefaultInstance();
            if (!Language.getInstance().has(item.getDescriptionId())) throw new AssertionError("Missing name for " + id);
            var model = new ItemStackRenderState();
            client.getItemModelResolver().updateForTopItem(model, stack, ItemDisplayContext.GUI, null, null, 0);
            var layers = (ItemLayers) model;
            if (model.isEmpty() || (item instanceof TechBook && layers.createEmc$count() < 2))
                throw new AssertionError("Missing model or book emblem for " + id);
            var particle = model.pickParticleMaterial(RandomSource.create(42));
            if (particle == null) throw new AssertionError("Missing particle for " + id);
            checkSprite(particle.sprite(), id);
            for (int i = 0; i < layers.createEmc$count(); i++) {
                var layer = (LayerTransform) layers.createEmc$layers()[i];
                var faces = layer.createEmc$quads().all();
                if (checkFaces(faces, id) == 0) throw new AssertionError("Empty layer " + i + " for " + id);
                if (item instanceof TechBook && i > 0) checkEmblem(layer, faces, id);
            }
            gui.item(stack, items % 10 * 18, items / 10 * 18);
            items++;
        }
        var models = client.getModelManager().getBlockStateModelSet();
        for (var id : BuiltInRegistries.BLOCK.keySet()) {
            if (!CreateEmc.ID.equals(id.getNamespace())) continue;
            for (var state : BuiltInRegistries.BLOCK.getValue(id).getStateDefinition().getPossibleStates()) {
                var model = models.get(state);
                if (model == models.missingModel()) throw new AssertionError("Missing model for " + state);
                var parts = new ArrayList<BlockStateModelPart>();
                model.collectParts(RandomSource.create(42), parts);
                int faces = 0;
                for (var part : parts) {
                    checkSprite(part.particleMaterial().sprite(), state);
                    faces += checkFaces(part.getQuads(null), state);
                    for (var side : Direction.values()) faces += checkFaces(part.getQuads(side), state);
                }
                if (faces == 0) throw new AssertionError("Empty model for " + state);
                states++;
            }
        }
        if (items != 20 || states != 24)
            throw new AssertionError("Unexpected registry coverage: " + items + " items and " + states + " block states");
        TechProgress.render(gui, 0, 40, 270, -1, -1);
        LogUtils.getLogger().info("Checked {} items and {} block states", items, states);
        submitted = true;
    }

    @SubscribeEvent
    public static void afterFrame(RenderFrameEvent.Post event) throws IOException {
        if (!submitted) return;
        if (Boolean.getBoolean("create_emc.backpackTest")) {
            dev.createemc.backpack.BackpackClientTest.frame(Minecraft.getInstance());
            return;
        }
        Files.writeString(Path.of("smoke-result.txt"), "passed");
        Minecraft.getInstance().stop();
    }
}
