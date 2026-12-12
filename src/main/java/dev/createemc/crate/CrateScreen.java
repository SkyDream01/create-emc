package dev.createemc.crate;

import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Tech;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class CrateScreen extends AbstractContainerScreen<CrateMenu> {
    private static final int CONTROLS_Y = 37;
    private static final int INK = 0xFF2D2C2A;
    private static final int PANEL = 0xFFC8C6BF;
    private static final int RIM_LIGHT = 0xFFF4F0E6;
    private static final int RIM_SHADOW = 0xFF64625E;
    private static final int SLOT_FACE = 0xFF8B8983;
    private static final int BRASS = 0xFFBC8B43;
    private static final int GOLD_LIGHT = 0xFFF2CB73;
    private Button buyOne;
    private Button buyStack;
    private Button craft;
    private int craftState;

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.CRATE_MENU.get(), CrateScreen::new);
    }

    @SubscribeEvent
    public static void tooltip(net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) {
        var stack = event.getItemStack();
        if (stack.isEmpty() || event.getEntity() == null || !event.getEntity().level().isClientSide) return;
        var item = moze_intel.projecte.api.ItemInfo.fromStack(stack);
        var prices = Prices.client;
        if (!prices.changed(item) || prices.value(item) == 0) return;
        event.getToolTip().add(Component.translatable("create_emc.tech.price", Long.toString(prices.value(item)))
                .withStyle(net.minecraft.ChatFormatting.AQUA));
        event.getToolTip().add(Component.translatable("create_emc.tech.sell", Long.toString(prices.sell(stack)))
                .withStyle(net.minecraft.ChatFormatting.GOLD));
    }

    @SubscribeEvent
    public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        Prices.disconnect();
    }

    public CrateScreen(CrateMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = CrateMenu.WIDTH;
        imageHeight = CrateMenu.HEIGHT;
        titleLabelX = CrateMenu.GRID_X - 1;
        titleLabelY = CrateMenu.STORAGE_Y - 12;
        inventoryLabelX = titleLabelX;
        inventoryLabelY = CrateMenu.PLAYER_Y - 10;
    }

    @Override protected void init() {
        super.init();
        button(label("standalone"), "choose_item", 13, 139,
                () -> ClientHooks.pushGuiLayer(minecraft, new CrateTargetScreen(menu)));
        buyOne = button(Component.literal("+1"), "buy_one", 157, 18, () -> click(CrateMenu.BUY_ONE));
        buyStack = button(Component.literal("+\u25A4"), "buy_stack", 177, 18, () -> click(CrateMenu.BUY_STACK));
        craft = addRenderableWidget(Button.builder(Component.literal("\u25B6"), ignored -> click(CrateMenu.TOGGLE_CRAFT))
                .bounds(leftPos + 197, topPos + CONTROLS_Y, 18, 18)
                .createNarration(ignored -> label(menu.running() ? "craft_stop" : "craft_start")).build());
        craftState = Integer.MIN_VALUE;
        updateControls();
    }

    private Button button(Component text, String name, int x, int width, Runnable action) {
        return addRenderableWidget(Button.builder(text, ignored -> action.run())
                .bounds(leftPos + x, topPos + CONTROLS_Y, width, 18)
                .tooltip(Tooltip.create(label(name)))
                .createNarration(ignored -> label(name)).build());
    }

    private void click(int id) { minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id); }

    private void updateControls() {
        buyOne.active = buyStack.active = menu.hasTarget();
        craft.active = menu.hasTarget() && menu.hasModule();
        int state = menu.running() ? menu.status() : -1;
        if (state == craftState) return;
        craftState = state;
        craft.setMessage(Component.literal(state == -1 ? "\u25B6" : "\u25A0"));
        var tooltip = label(state == -1 ? "craft_start" : "craft_stop");
        if (state != -1) {
            tooltip.append("\n").append(label(switch (state) {
                case 1 -> "craft_waiting";
                case 2 -> "craft_full";
                default -> "craft_running";
            }));
        }
        craft.setTooltip(Tooltip.create(tooltip));
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        updateControls();
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        if (mouseX >= leftPos + 39 && mouseX <= leftPos + 161 && mouseY >= topPos + 9 && mouseY <= topPos + 35) {
            var lines = new java.util.ArrayList<Component>();
            int mask = Prices.client.mask & ~Tech.ALL.bit();
            lines.add(Component.translatable("create_emc.tech.progress", Integer.bitCount(mask), Tech.values().length - 1));
            for (Tech tech : Tech.values()) {
                if (tech == Tech.ALL) continue;
                boolean known = (mask & tech.bit()) != 0;
                lines.add(Component.literal(known ? "✓ " : "○ ").append(tech.title()).append(" · ")
                        .append(Component.translatable("create_emc.tech." + tech.id()))
                        .withStyle(known ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.GRAY));
            }
            graphics.renderComponentTooltip(font, lines, mouseX, mouseY);
        }
        if (hoveredSlot == null || hoveredSlot.hasItem() || !menu.getCarried().isEmpty()) return;
        Component help = switch (hoveredSlot.index) {
            case CrateEntity.STAR -> label("star");
            case CrateEntity.MODULE -> label("module");
            case CrateEntity.TARGET -> label("target_help");
            default -> null;
        };
        if (help != null) graphics.renderTooltip(font, help, mouseX, mouseY);
    }

    @Override protected void renderBg(GuiGraphics graphics, float tick, int mouseX, int mouseY) {
        graphics.pose().pushPose();
        graphics.pose().translate(leftPos, topPos, 0);
        graphics.fill(0, 0, imageWidth, imageHeight, INK);
        graphics.fill(1, 1, imageWidth - 1, imageHeight - 1, RIM_SHADOW);
        graphics.fill(1, 1, imageWidth - 3, imageHeight - 3, RIM_LIGHT);
        graphics.fill(3, 3, imageWidth - 3, imageHeight - 3, PANEL);
        graphics.fill(9, 7, imageWidth - 9, 37, 0xFFABA8A0);
        graphics.fill(CrateMenu.GRID_X - 4, CrateMenu.STORAGE_Y - 3,
                CrateMenu.GRID_X + CrateMenu.GRID_WIDTH + 2, CrateMenu.STORAGE_Y + CrateMenu.STORAGE_HEIGHT + 2, 0xFFABA8A0);

        graphics.fill(39, 9, 161, 35, BRASS);
        graphics.fill(37, 11, 163, 33, BRASS);
        graphics.fill(40, 11, 160, 33, INK);
        graphics.hLine(41, 158, 11, GOLD_LIGHT);
        for (int x = 42; x < 160; x += 8) graphics.fill(x, 31, x + 1, 33, BRASS);

        for (var slot : menu.slots) {
            int x = slot.x - 1;
            int y = slot.y - 1;
            graphics.fill(x, y, x + 18, y + 18, RIM_SHADOW);
            graphics.fill(x + 1, y + 1, x + 18, y + 18, RIM_LIGHT);
            graphics.fill(x + 1, y + 1, x + 17, y + 17, SLOT_FACE);
        }
        if (!menu.getSlot(CrateEntity.STAR).hasItem()) {
            graphics.drawCenteredString(font, "\u2726", 22, 18, GOLD_LIGHT);
        }
        if (!menu.hasModule()) {
            graphics.drawCenteredString(font, "\u2699", 182, 18, 0xFFE0DED5);
        }
        if (!menu.hasTarget()) {
            graphics.drawCenteredString(font, "\u2295", 209, 18, 0xFFE0DED5);
        }
        graphics.pose().popPose();
    }

    @Override protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(font, title, titleLabelX, titleLabelY, INK, false);
        graphics.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, INK, false);
        graphics.drawCenteredString(font, "EMC  ·  " + Integer.bitCount(Prices.client.mask & ~Tech.ALL.bit())
                + "/" + (Tech.values().length - 1), 100, 13, GOLD_LIGHT);
        graphics.drawCenteredString(font, Long.toString(menu.availableEmc()), 100, 22, RIM_LIGHT);
    }

    private static MutableComponent label(String key) {
        return Component.translatable("create_emc.crate." + key);
    }
}
