package dev.createemc.backpack;

import static dev.createemc.backpack.EnergyBackpack.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import dev.createemc.CreateEmc;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.item.ItemTintSource;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.renderstate.AvatarRenderStateModifier;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class BackpackClient extends RenderLayer<AvatarRenderState, PlayerModel> {
    private BackpackClient(AvatarRenderer<?> renderer) { super(renderer); }

    @SubscribeEvent public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.BACKPACK_MENU.get(), BackpackScreen::new);
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            var renderer = event.getPlayerRenderer(skin);
            if (renderer != null) renderer.addLayer(new BackpackClient(renderer));
        }
    }

    @SubscribeEvent public static void opening(ScreenEvent.Opening event) {
        var player = Minecraft.getInstance().player;
        if (event.getNewScreen() instanceof InventoryScreen && player != null && !player.isCreative()
                && !player.isSpectator() && player.containerMenu == player.inventoryMenu && player.getData(LOOK) != 0) {
            event.setCanceled(true);
            ClientPacketDistributor.sendToServer(new BackpackNetwork.Action(0, 0, BackpackNetwork.OPEN, 0, 0));
        }
    }

    private record Appearance(ItemStackRenderState model, boolean working) {}
    private static final ContextKey<Appearance> APPEARANCE =
            new ContextKey<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "backpack"));

    @SubscribeEvent public static void extract(RegisterRenderStateModifiersEvent event) {
        event.registerAvatarEntityModifier(new AvatarRenderStateModifier() {
            @Override public <T extends Avatar & ClientAvatarEntity> void accept(T player, AvatarRenderState state) {
                int flags = player.getData(LOOK);
                if (flags == 0 || state.isInvisible || state.isSpectator) return;
                var stack = CreateEmc.BACKPACK.toStack();
                stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of((float)flags), List.of(), List.of(), List.of()));
                var model = new ItemStackRenderState();
                Minecraft.getInstance().getItemModelResolver().updateForLiving(model, stack, ItemDisplayContext.NONE, player);
                state.setRenderData(APPEARANCE, new Appearance(model, (flags & WORKING) != 0));
            }
        });
    }

    @SubscribeEvent public static void colors(RegisterColorHandlersEvent.ItemTintSources event) {
        event.register(Identifier.fromNamespaceAndPath(CreateEmc.ID, "backpack"), Tint.CODEC);
    }

    private record Tint(int index) implements ItemTintSource {
        private static final MapCodec<Tint> CODEC = Codec.intRange(0, 2).fieldOf("index").xmap(Tint::new, Tint::index);
        @Override public MapCodec<Tint> type() { return CODEC; }

        @Override public int calculate(ItemStack stack, ClientLevel level, LivingEntity owner) {
            var state = stack.getOrDefault(DataComponents.CUSTOM_MODEL_DATA, CustomModelData.EMPTY).getFloat(0);
            int flags = state == null ? 0 : state.intValue();
            if (stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).getSlots() > 27) flags |= MODULE;
            return switch (index) {
                case 0 -> (flags & POWER) == 0 ? 0xff776784 : 0xffbbffff;
                case 1 -> (flags & MODULE) == 0 ? 0xff483942 : 0xffffb13b;
                case 2 -> (flags & WORKING) != 0 ? 0xfffff2a7 : (flags & POWER) != 0 ? 0xff6effea : 0xffa7183b;
                default -> -1;
            };
        }
    }

    @Override public void submit(PoseStack pose, SubmitNodeCollector nodes, int light, AvatarRenderState state,
                                 float yaw, float pitch) {
        var pack = state.getRenderData(APPEARANCE);
        if (pack == null) return;
        pose.pushPose();
        getParentModel().body.translateAndRotate(pose);
        pose.translate(0, .38, .40);
        pose.scale(-.84f, -.84f, .84f);
        pack.model().submit(pose, nodes, pack.working() ? 0xf000f0 : light, OverlayTexture.NO_OVERLAY, state.outlineColor);
        pose.popPose();
    }
}
