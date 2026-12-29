package dev.createemc.backpack;

import static dev.createemc.backpack.EnergyBackpack.*;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.createemc.CreateEmc;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.CustomModelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class BackpackClient extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    private BackpackClient(PlayerRenderer renderer) { super(renderer); }

    @SubscribeEvent public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.BACKPACK_MENU.get(), BackpackScreen::new);
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            PlayerRenderer renderer = event.getSkin(skin);
            if (renderer != null) renderer.addLayer(new BackpackClient(renderer));
        }
    }

    @SubscribeEvent public static void opening(ScreenEvent.Opening event) {
        var player = Minecraft.getInstance().player;
        if (event.getNewScreen() instanceof InventoryScreen && player != null && !player.isCreative()
                && !player.isSpectator() && player.containerMenu == player.inventoryMenu && player.getData(LOOK) != 0) {
            event.setCanceled(true);
            PacketDistributor.sendToServer(new BackpackNetwork.Action(0, 0, BackpackNetwork.OPEN, 0, 0));
        }
    }

    @SubscribeEvent public static void colors(RegisterColorHandlersEvent.Item event) {
        event.register((stack, tint) -> {
            var state = stack.get(DataComponents.CUSTOM_MODEL_DATA);
            int flags = state == null ? 0 : state.value();
            if (stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).getSlots() > 27) flags |= MODULE;
            return switch (tint) {
                case 0 -> (flags & POWER) == 0 ? 0xff776784 : 0xffbbffff;
                case 1 -> (flags & MODULE) == 0 ? 0xff483942 : 0xffffb13b;
                case 2 -> (flags & WORKING) != 0 ? 0xfffff2a7 : (flags & POWER) != 0 ? 0xff6effea : 0xffa7183b;
                default -> -1;
            };
        }, CreateEmc.BACKPACK.get());
    }

    @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
            float walk, float speed, float partialTick, float age, float head, float pitch) {
        int flags = player.getData(LOOK);
        if (flags == 0 || player.isInvisible() || player.isSpectator()) return;
        var stack = CreateEmc.BACKPACK.toStack();
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(flags));
        pose.pushPose();
        getParentModel().body.translateAndRotate(pose);
        pose.translate(0, .38, .40);
        pose.scale(-.84f, -.84f, .84f);
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.NONE,
                (flags & WORKING) != 0 ? 0xf000f0 : light, OverlayTexture.NO_OVERLAY, pose, buffers, player.level(), 0);
        pose.popPose();
    }
}
