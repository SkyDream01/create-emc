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

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class TechBookModels {
    private static String emblem(Tech tech) {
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
            models.put(key, (state, stack, resolver, context, level, owner, seed) -> {
                var layers = (ItemLayers) state;
                int start = layers.createEmc$count();
                book.update(state, stack, resolver, context, level, owner, seed);
                int end = layers.createEmc$count();
                if (start == end) return;
                var cover = ((LayerTransform) layers.createEmc$layers()[start]).createEmc$transform();
                machine.update(state, item.getDefaultInstance(), resolver, ItemDisplayContext.GUI, level, owner, seed);
                // Keep the machine's GUI silhouette flat against the book in every display context.
                for (int i = end; i < layers.createEmc$count(); i++) {
                    var layer = layers.createEmc$layers()[i];
                    var transform = (LayerTransform) layer;
                    var pose = new PoseStack();
                    transform.createEmc$transform().apply(false, pose.last());
                    var relief = new Matrix4f().translation(34f / 64, 37f / 64, .557f)
                            .scale(.52f, .52f, .022f).mul(pose.last().pose()).mul(transform.createEmc$local());
                    layer.setItemTransform(cover);
                    layer.setLocalTransform(relief);
                }
            });
        }
    }
}
