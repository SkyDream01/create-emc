package dev.createemc;

import com.mojang.logging.LogUtils;
import dev.createemc.tech.TechProgress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Resource checks, with an optional end-to-end run in a disposable development world. */
@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class ClientSmokeTest {
    private static boolean ran;

    private static void checkModel(BakedModel model, BlockState state, Object id) {
        var missing = MissingTextureAtlasSprite.getLocation();
        if (model == Minecraft.getInstance().getModelManager().getMissingModel()
                || model.getParticleIcon(ModelData.EMPTY).contents().name().equals(missing))
            throw new AssertionError("Missing model or particle texture for " + id);
        int faces = 0;
        for (int side = -1; side < Direction.values().length; side++) {
            var direction = side == -1 ? null : Direction.values()[side];
            for (var face : model.getQuads(state, direction, RandomSource.create(42), ModelData.EMPTY, null)) {
                if (face.getSprite().contents().name().equals(missing))
                    throw new AssertionError("Unresolved texture for " + id);
                faces++;
            }
        }
        if (faces == 0) throw new AssertionError("Empty model for " + id);
    }

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Post event) throws IOException {
        var client = Minecraft.getInstance();
        if (ran) {
            if (Boolean.getBoolean("create_emc.backpackTest")) dev.createemc.backpack.BackpackClientTest.frame(client);
            return;
        }
        if (client.getOverlay() != null || client.screen == null) return;
        ran = true;
        var gui = new GuiGraphics(client, client.renderBuffers().bufferSource());
        int items = 0, states = 0;
        for (var id : BuiltInRegistries.ITEM.keySet()) {
            if (!CreateEmc.ID.equals(id.getNamespace())) continue;
            var stack = BuiltInRegistries.ITEM.get(id).getDefaultInstance();
            if (!Language.getInstance().has(stack.getDescriptionId())) throw new AssertionError("Missing name for " + id);
            checkModel(client.getItemRenderer().getModel(stack, null, null, 0), null, id);
            gui.renderItem(stack, items % 10 * 18, items / 10 * 18);
            items++;
        }
        for (var id : BuiltInRegistries.BLOCK.keySet()) {
            if (!CreateEmc.ID.equals(id.getNamespace())) continue;
            for (var state : BuiltInRegistries.BLOCK.get(id).getStateDefinition().getPossibleStates()) {
                checkModel(client.getBlockRenderer().getBlockModel(state), state, state);
                states++;
            }
        }
        if (items == 0 || states == 0) throw new AssertionError("Empty mod registry");
        TechProgress.render(gui, 0, 40, 270, -1, -1);
        gui.flush();
        LogUtils.getLogger().info("Client smoke test passed for {} items and {} block states", items, states);
        if (Boolean.getBoolean("create_emc.backpackTest")) return;
        Files.writeString(Path.of("smoke-result.txt"), "passed");
        client.stop();
    }
}
