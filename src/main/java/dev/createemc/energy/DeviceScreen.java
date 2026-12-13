package dev.createemc.energy;

import dev.createemc.CreateEmc;
import java.text.DecimalFormat;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.fluids.FluidStack;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class DeviceScreen extends AbstractContainerScreen<DeviceMenu> {
    private final DecimalFormat number = new DecimalFormat("#,##0.###");
    private Button mode;
    private final Button[] heat = new Button[4];

    @SubscribeEvent public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.DEVICE_MENU.get(), DeviceScreen::new);
    }

    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(CreateEmc.TANK_ENTITY.get(), context -> new TankRenderer());
        event.registerBlockEntityRenderer(CreateEmc.ROTARY_ENTITY.get(), RotaryRenderer::new);
    }

    public DeviceScreen(DeviceMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 216, 190);
    }

    private Component label(String key) { return Component.translatable("create_emc.device." + key); }

    private void send(int id) {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override protected void init() {
        super.init();
        if (menu.kind == DeviceMenu.Kind.HEATER) {
            for (int i = 0; i < heat.length; i++) {
                int index = i;
                heat[i] = addRenderableWidget(Button.builder(label("heat_" + i), b -> send(index))
                        .bounds(leftPos + 8 + i * 44, topPos + 29, 43, 20).build());
            }
        }
        if (menu.kind == DeviceMenu.Kind.TANK) {
            mode = addRenderableWidget(Button.builder(Component.empty(), b -> send(0))
                    .bounds(leftPos + 10, topPos + 29, 71, 20).build());
        }
    }

    private int dragging;

    private int sliderValue(double x, double y) {
        int magnitude = Math.clamp(Math.round((x - leftPos - 22) * 256 / 88), 1, 256);
        return y < topPos + 39 ? -magnitude : magnitude;
    }

    private boolean overSpeed(double x, double y) {
        return menu.kind == DeviceMenu.Kind.MOTOR && x >= leftPos + 9 && x < leftPos + 114
                && y >= topPos + 26 && y < topPos + 52;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!overSpeed(x, y) || vertical == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        int rpm = dragging == 0 ? menu.setting() : dragging;
        int magnitude = Math.clamp(Math.abs(rpm) + (vertical > 0 ? 1 : -1), 1, 256);
        int next = rpm < 0 ? -magnitude : magnitude;
        if (dragging != 0) dragging = next;
        else if (rpm != next) setSpeed(next);
        return true;
    }

    private void setSpeed(int rpm) {
        send(rpm > 0 ? rpm : 256 - rpm);
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean twice) {
        double x = event.x(), y = event.y();
        int button = event.button();
        if (button == 0 && overSpeed(x, y)) {
            dragging = sliderValue(x, y);
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        double x = event.x(), y = event.y();
        int button = event.button();
        if (button == 0 && dragging != 0) {
            dragging = sliderValue(x, y);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        int button = event.button();
        if (button == 0 && dragging != 0) {
            if (dragging != menu.setting()) setSpeed(dragging);
            dragging = 0;
            return true;
        }
        return super.mouseReleased(event);
    }

    private void drawSpeed(GuiGraphicsExtractor g, int rpm) {
        for (int row = 0; row < 2; row++) {
            int y = 32 + row * 13;
            boolean active = (rpm < 0) == (row == 0);
            g.text(font, row == 0 ? "⟳" : "⟲", 10, y - 4, 0xff423831, false);
            g.fill(19, y - 4, 114, y + 5, 0xff756f66);
            g.fill(20, y - 3, 113, y + 4, 0xff263737);
            int knob = 22 + Math.round(Math.abs(rpm) * 88f / 256);
            if (active) g.fill(22, y - 1, knob, y + 2, 0xff75c7c1);
            for (int i = 0; i <= 8; i++) {
                int x = 22 + 11 * i;
                g.fill(x, y - 2, x + 1, y + 3, 0xffaaa597);
            }
            if (active) {
                g.fill(knob - 3, y - 5, knob + 4, y + 6, 0xff493423);
                g.fill(knob - 2, y - 4, knob + 3, y + 5, 0xffffce69);
                g.fill(knob, y - 2, knob + 1, y + 3, 0xff936432);
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (mode != null) mode.setMessage(label(menu.exporting() ? "recycle" : "condense"));
        if (menu.kind == DeviceMenu.Kind.HEATER) {
            for (int i = 0; i < heat.length; i++) {
                boolean locked = i == 3 && !menu.canSuperheat();
                if (heat[i].active == locked) {
                    heat[i].active = !locked;
                    heat[i].setTooltip(locked ? net.minecraft.client.gui.components.Tooltip.create(label("locked")) : null);
                }
                heat[i].setMessage(label("heat_" + i).copy().withColor(i == menu.setting() ? 0xffd06a : 0xffffff));
            }
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float tick) {
        super.extractBackground(g, x, y, tick);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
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
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int x, int y) {
        g.text(font, title, 10, 11, 0xffffe9bb, false);
        String balance = menu.getSlot(0).hasItem() ? number.format(menu.balance()) + " EMC" : label("no_star").getString();
        g.text(font, balance, 206 - font.width(balance), 11, 0xffffce69, false);
        var star = label(menu.exporting() ? "charge" : "discharge");
        if (menu.kind != DeviceMenu.Kind.HEATER) g.text(font, star, 184 - font.width(star), 35, 0xff312e29, false);
        if (menu.kind == DeviceMenu.Kind.TANK) {
            var fluid = new FluidStack(BuiltInRegistries.FLUID.byId(menu.setting()), (int) menu.work());
            var name = fluid.isEmpty() ? Component.literal("—") : fluid.getHoverName();
            g.text(font, name, 13, 61, 0xffc1ebe9, false);
            g.text(font, number.format(menu.work()) + " mB", 13, 73, 0xffeeeeee, false);
            g.text(font, label(menu.exporting() ? "ignored" : "sample"), 120, 73, 0xffeeeeee, false);
        } else if (menu.kind == DeviceMenu.Kind.HEATER) {
            g.text(font, label("heat_mode").copy().append(label("heat_" + menu.setting())), 13, 61, 0xffc1ebe9, false);
            g.text(font, number.format((double) menu.work() / EnergyStore.UNIT) + " EMC/t", 13, 73, 0xffeeeeee, false);
        } else {
            boolean motor = menu.kind == DeviceMenu.Kind.MOTOR;
            int rpm = dragging == 0 ? menu.setting() : dragging;
            if (motor) drawSpeed(g, rpm);
            String speed = rpm + " RPM";
            if (motor) g.text(font, speed, 205 - font.width(speed), 73, 0xffffce69, false);
            else g.text(font, speed, 58 - font.width(speed) / 2, 35, 0xff312e29, false);
            String load = number.format(menu.work() / 1000d) + " / " + number.format(Math.abs(rpm) * (motor ? 256 : 64)) + " SU";
            g.text(font, load, 13, 61, 0xffc1ebe9, false);
            String rate = (motor ? "−" : "+") + number.format((double) menu.work() / EnergyStore.UNIT);
            g.text(font, rate + " EMC/t", 13, 73, 0xffeeeeee, false);
        }
        g.text(font, label(menu.status().name().toLowerCase(Locale.ROOT)), 13, 85, 0xffffce69, false);
    }
}
