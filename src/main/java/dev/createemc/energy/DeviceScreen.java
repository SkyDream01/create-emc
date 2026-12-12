package dev.createemc.energy;

import dev.createemc.CreateEmc;
import java.text.DecimalFormat;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.fluids.FluidStack;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class DeviceScreen extends AbstractContainerScreen<DeviceMenu> {
    private final DecimalFormat number = new DecimalFormat("#,##0.###");
    private Button mode;

    @SubscribeEvent public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.DEVICE_MENU.get(), DeviceScreen::new);
    }

    public DeviceScreen(DeviceMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 216;
        imageHeight = 190;
    }

    private Component label(String key) { return Component.translatable("create_emc.device." + key); }

    private void send(int id) {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override protected void init() {
        super.init();
        if (menu.kind == DeviceMenu.Kind.TANK) {
            mode = addRenderableWidget(Button.builder(Component.empty(), b -> send(0))
                    .bounds(leftPos + 10, topPos + 29, 71, 20).build());
        } else if (menu.kind == DeviceMenu.Kind.MOTOR) {
            for (int i = 1; i <= 2; i++) {
                int id = i;
                addRenderableWidget(Button.builder(Component.literal(i == 1 ? "−" : "+"),
                        b -> send(hasShiftDown() ? id + 2 : id))
                        .bounds(leftPos + (i == 1 ? 10 : 86), topPos + 29, 20, 20).build());
            }
        }
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (mode != null) mode.setMessage(label(menu.exporting() ? "recycle" : "condense"));
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }

    @Override protected void renderBg(GuiGraphics g, float tick, int x, int y) {
        g.pose().pushPose();
        g.pose().translate(leftPos, topPos, 0);
        g.fill(0, 0, imageWidth, imageHeight, 0xff272627);
        g.fill(2, 2, 214, 188, 0xff756f66);
        g.fill(2, 2, 212, 186, 0xffd3cdc1);
        g.fill(6, 6, 210, 23, 0xff423831);
        g.fill(7, 54, 209, 97, 0xff263737);
        g.fill(7, 54, 209, 56, 0xffc99647);
        for (var slot : menu.slots) {
            g.fill(slot.x - 1, slot.y - 1, slot.x + 17, slot.y + 17, 0xfff5efdf);
            g.fill(slot.x - 1, slot.y - 1, slot.x + 16, slot.y + 16, 0xff736e68);
            g.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, 0xff928c83);
        }
        g.pose().popPose();
    }

    @Override protected void renderLabels(GuiGraphics g, int x, int y) {
        g.drawString(font, title, 10, 11, 0xffffe9bb, false);
        String balance = menu.getSlot(0).hasItem() ? number.format(menu.balance()) + " EMC" : label("no_star").getString();
        g.drawString(font, balance, 206 - font.width(balance), 11, 0xffffce69, false);
        var star = label(menu.exporting() ? "charge" : "discharge");
        g.drawString(font, star, 184 - font.width(star), 35, 0xff312e29, false);
        if (menu.kind == DeviceMenu.Kind.TANK) {
            var fluid = new FluidStack(BuiltInRegistries.FLUID.byId(menu.setting()), (int) menu.work());
            var name = fluid.isEmpty() ? Component.literal("—") : fluid.getHoverName();
            g.drawString(font, name, 13, 61, 0xffc1ebe9, false);
            g.drawString(font, number.format(menu.work()) + " mB", 13, 73, 0xffeeeeee, false);
            g.drawString(font, label(menu.exporting() ? "ignored" : "sample"), 120, 73, 0xffeeeeee, false);
        } else {
            boolean motor = menu.kind == DeviceMenu.Kind.MOTOR;
            String speed = menu.setting() + " RPM";
            g.drawString(font, speed, 58 - font.width(speed) / 2, 35, 0xff312e29, false);
            String load = number.format(menu.work() / 1000d) + " / " + number.format(menu.setting() * (motor ? 256 : 64)) + " SU";
            g.drawString(font, load, 13, 61, 0xffc1ebe9, false);
            String rate = (motor ? "−" : "+") + number.format((double) menu.work() / EnergyStore.UNIT);
            g.drawString(font, rate + " EMC/t", 13, 73, 0xffeeeeee, false);
        }
        g.drawString(font, label(menu.status().name().toLowerCase(Locale.ROOT)), 13, 85, 0xffffce69, false);
    }
}
