package dev.createemc.energy;

import static com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
import static dev.createemc.client.GuiStyle.*;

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
    private final BrassButton[] heat = new BrassButton[4];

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
                heat[i] = addRenderableWidget(new BrassButton(leftPos + 8 + i * 44, topPos + 29,
                        43, 20, label("heat_" + i), b -> send(index)));
            }
        }
        if (menu.kind == DeviceMenu.Kind.TANK) {
            mode = addRenderableWidget(new BrassButton(leftPos + 10, topPos + 29,
                    71, 20, Component.empty(), b -> send(0)));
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
        if (button == MOUSE_BUTTON_LEFT && overSpeed(x, y)) {
            dragging = sliderValue(x, y);
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        double x = event.x(), y = event.y();
        int button = event.button();
        if (button == MOUSE_BUTTON_LEFT && dragging != 0) {
            dragging = sliderValue(x, y);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
        int button = event.button();
        if (button == MOUSE_BUTTON_LEFT && dragging != 0) {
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
            g.text(font, row == 0 ? "⟳" : "⟲", 10, y - 4, INK, false);
            g.fill(19, y - 4, 114, y + 5, SHADOW);
            g.fill(20, y - 3, 113, y + 4, INK);
            int knob = 22 + Math.round(Math.abs(rpm) * 88f / 256);
            if (active) g.fill(22, y - 1, knob, y + 2, ACCENT);
            for (int i = 0; i <= 8; i++) {
                int x = 22 + 11 * i;
                g.fill(x, y - 2, x + 1, y + 3, SHADE);
            }
            if (active) {
                g.fill(knob - 3, y - 5, knob + 4, y + 6, INK);
                g.fill(knob - 2, y - 4, knob + 3, y + 5, GOLD);
                g.fill(knob, y - 2, knob + 1, y + 3, BRASS);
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
                heat[i].setSelected(i == menu.setting());
            }
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float tick) {
        super.extractBackground(g, x, y, tick);
        g.pose().pushMatrix();
        g.pose().translate(leftPos, topPos);
        panel(g, 0, 0, imageWidth, imageHeight);
        display(g, 6, 6, imageWidth - 12, 18);
        display(g, 7, 54, imageWidth - 14, 44);
        slots(g, menu.slots);
        if (!menu.getSlot(0).hasItem()) g.centeredText(font, "\u2726", 198, 35, GOLD);
        g.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor g, int x, int y) {
        String balance = menu.getSlot(0).hasItem() ? number.format(menu.balance()) + " EMC" : label("no_star").getString();
        int balanceX = 206 - font.width(balance);
        g.text(font, fit(font, title, balanceX - 16), 10, 11, TEXT, false);
        g.text(font, balance, balanceX, 11, GOLD, false);
        var star = label(menu.exporting() ? "charge" : "discharge");
        if (menu.kind != DeviceMenu.Kind.HEATER) g.text(font, star, 184 - font.width(star), 35, INK, false);
        if (menu.kind == DeviceMenu.Kind.TANK) {
            var fluid = new FluidStack(BuiltInRegistries.FLUID.byId(menu.setting()), (int) menu.work());
            var name = fluid.isEmpty() ? Component.literal("—") : fluid.getHoverName();
            g.text(font, fit(font, name, 190), 13, 61, ACCENT, false);
            g.text(font, number.format(menu.work()) + " mB", 13, 73, TEXT, false);
            g.text(font, label(menu.exporting() ? "ignored" : "sample"), 120, 73, TEXT, false);
        } else if (menu.kind == DeviceMenu.Kind.HEATER) {
            g.text(font, label("heat_mode").copy().append(label("heat_" + menu.setting())), 13, 61, ACCENT, false);
            g.text(font, number.format((double) menu.work() / EnergyStore.UNIT) + " EMC/t", 13, 73, TEXT, false);
        } else {
            boolean motor = menu.kind == DeviceMenu.Kind.MOTOR;
            int rpm = dragging == 0 ? menu.setting() : dragging;
            if (motor) drawSpeed(g, rpm);
            String speed = rpm + " RPM";
            if (motor) g.text(font, speed, 205 - font.width(speed), 73, GOLD, false);
            else g.text(font, speed, 58 - font.width(speed) / 2, 35, INK, false);
            String load = number.format((double) menu.work() / RotaryEntity.UNITS_PER_SU)
                    + " / " + number.format(RotaryEntity.capacitySu(motor, rpm)) + " SU";
            g.text(font, load, 13, 61, ACCENT, false);
            double perSecond = (double) menu.work() * RotaryEntity.TICKS_PER_SECOND / EnergyStore.UNIT;
            String rate = (motor ? "−" : "+") + number.format(perSecond);
            g.text(font, rate + " EMC/s", 13, 73, TEXT, false);
        }
        g.text(font, label(menu.status().name().toLowerCase(Locale.ROOT)), 13, 85, GOLD, false);
    }
}
