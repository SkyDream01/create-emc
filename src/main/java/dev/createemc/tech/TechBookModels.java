package dev.createemc.tech;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Transformation;
import dev.createemc.CreateEmc;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.neoforged.neoforge.client.RenderTypeGroup;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.QuadTransformers;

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
        var models = event.getModels();
        for (Tech tech : Tech.values()) {
            var key = ModelResourceLocation.inventory(tech.book.getId());
            var book = models.get(key);
            var machine = models.get(ModelResourceLocation.inventory(ResourceLocation.parse(emblem(tech))));
            if (book == null || machine == null) continue;
            var builder = new SimpleBakedModel.Builder(book.useAmbientOcclusion(), book.usesBlockLight(),
                    book.isGui3d(), book.getTransforms(), book.getOverrides())
                    .particle(book.getParticleIcon());
            quads(book).forEach(builder::addUnculledFace);
            emboss(builder, machine);
            models.put(key, builder.build(RenderTypeGroup.EMPTY));
        }
    }

    private static List<BakedQuad> quads(BakedModel model) {
        var random = RandomSource.create(42);
        var result = new ArrayList<>(model.getQuads(null, null, random, ModelData.EMPTY, null));
        for (Direction face : Direction.values()) {
            result.addAll(model.getQuads(null, face, random, ModelData.EMPTY, null));
        }
        return result;
    }

    // Fit the inventory silhouette inside the leather panel of item/tech_book (front Z = 10.25).
    // Flatten along Z only after applying Create's GUI rotation to preserve its outline.
    private static void emboss(SimpleBakedModel.Builder builder, BakedModel source) {
        var pose = new PoseStack();
        source.getTransforms().getTransform(ItemDisplayContext.GUI).apply(false, pose);
        pose.translate(-.5f, -.5f, -.5f);
        var emblem = QuadTransformers.applying(new Transformation(pose.last().pose())).process(quads(source));
        if (emblem.isEmpty()) return;
        var min = new Vector3f(Float.POSITIVE_INFINITY);
        var max = new Vector3f(Float.NEGATIVE_INFINITY);
        var point = new Vector3f();
        for (var quad : emblem) {
            int[] data = quad.getVertices();
            for (int i = 0; i < 4; i++) {
                int offset = i * IQuadTransformer.STRIDE + IQuadTransformer.POSITION;
                point.set(Float.intBitsToFloat(data[offset]), Float.intBitsToFloat(data[offset + 1]),
                        Float.intBitsToFloat(data[offset + 2]));
                min.min(point);
                max.max(point);
            }
        }
        float scale = 7.75f / 16 / Math.max(max.x - min.x, max.y - min.y);
        if (!Float.isFinite(scale)) return;
        var center = new Vector3f(min).add(max).mul(.5f);
        var fit = new Matrix4f().translation(8.5f / 16, 8.5f / 16, 10.95f / 16)
                .scale(scale, scale, .03f / Math.max(.1f, max.z - min.z)).translate(center.negate());
        var relief = QuadTransformers.applying(new Transformation(fit));
        var shade = QuadTransformers.applying(new Transformation(
                new Matrix4f().translation(.012f, -.021f, -.021f).mul(fit)))
                .andThen(QuadTransformers.applyingColor(0xff462109));
        var brass = QuadTransformers.applyingColor(0xffffdf96);
        for (var quad : emblem) {
            builder.addUnculledFace(shade.process(quad));
            var face = relief.process(quad);
            if (source.isGui3d()) brass.processInPlace(face);
            builder.addUnculledFace(face);
        }
    }
}
