package dev.createemc.tech;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.createemc.CreateEmc;
import dev.createemc.mixin.ItemLayers;
import dev.createemc.mixin.LayerTransform;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class TechBookModels {
    static String emblem(Tech tech) {
        return switch (tech) {
            case PRESS -> "create:mechanical_press";
            case CUT -> "create:mechanical_saw";
            case MILL -> "create:millstone";
            case FAN -> "create:encased_fan";
            case MIX -> "create:mechanical_mixer";
            case CRUSH -> "create:crushing_wheel";
            case DEPLOY -> "create:deployer";
            case FILL -> "create:spout";
            case DRAIN -> "create:item_drain";
            case MECHANICAL -> "create:mechanical_crafter";
            case ASSEMBLY -> "create:precision_mechanism";
            case SUPERHEAT -> "create:blaze_cake";
            case ALL -> "create:wrench";
        };
    }

    @SubscribeEvent
    public static void bake(ModelEvent.ModifyBakingResult event) {
        var models = event.getBakingResult().itemStackModels();
        for (Tech tech : Tech.values()) {
            var key = tech.book.getId();
            var book = models.get(key);
            var id = Identifier.parse(emblem(tech));
            var machine = models.get(id);
            if (book == null || machine == null) continue;
            var item = BuiltInRegistries.ITEM.getValue(id);
            var emblem = new Emblem();
            models.put(key, (state, stack, resolver, context, level, owner, seed) -> {
                var layers = (ItemLayers) state;
                int start = layers.createEmc$count();
                book.update(state, stack, resolver, context, level, owner, seed);
                int end = layers.createEmc$count();
                if (start == end) return;
                var cover = ((LayerTransform) layers.createEmc$layers()[start]).createEmc$transform();
                machine.update(state, item.getDefaultInstance(), resolver, ItemDisplayContext.GUI, level, owner, seed);
                var fit = emblem.fit(layers, end);
                for (int i = end; i < layers.createEmc$count(); i++) {
                    var layer = layers.createEmc$layers()[i];
                    var relief = new Matrix4f(fit).mul(guiTransform((LayerTransform) layer));
                    layer.setItemTransform(cover);
                    layer.setLocalTransform(relief);
                }
            });
        }
    }

    private static Matrix4f guiTransform(LayerTransform layer) {
        var pose = new PoseStack.Pose();
        layer.createEmc$transform().apply(false, pose);
        return pose.pose().mul(layer.createEmc$local());
    }

    // Measure the static machine's GUI silhouette once per model bake, across all layers.
    private static final class Emblem {
        private Matrix4f fit;

        Matrix4f fit(ItemLayers layers, int start) {
            if (fit != null) return fit;
            var min = new Vector3f(Float.POSITIVE_INFINITY);
            var max = new Vector3f(Float.NEGATIVE_INFINITY);
            var point = new Vector3f();
            for (int i = start; i < layers.createEmc$count(); i++) {
                var layer = (LayerTransform) layers.createEmc$layers()[i];
                var transform = guiTransform(layer);
                for (var quad : layer.createEmc$quads().all()) {
                    for (int v = 0; v < 4; v++) {
                        transform.transformPosition(quad.position(v), point);
                        min.min(point);
                        max.max(point);
                    }
                }
            }
            // The leather panel ends at Z = 10.25. Keep even the back of the relief above it.
            var placement = new Matrix4f().translation(8.5f / 16, 8.5f / 16, 10.95f / 16);
            float size = Math.max(max.x - min.x, max.y - min.y);
            if (size <= 0) return placement.scale(.48f, .48f, .03f);
            float scale = 7.75f / 16 / size;
            fit = placement.scale(scale, scale, .03f / Math.max(.1f, max.z - min.z))
                    .translate(min.add(max).mul(-.5f));
            return fit;
        }
    }
}
