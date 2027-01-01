package dev.createemc.crate;

import static dev.createemc.client.GuiStyle.*;

import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import dev.createemc.tech.TechProgress;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

@EventBusSubscriber(modid = CreateEmc.ID, value = Dist.CLIENT)
public final class CrateScreen extends AbstractContainerScreen<CrateMenu> {
    private static final int CONTROLS_Y = 37;
    private Button buyOne;
    private Button buyStack;
    private Button craft;
    private int craftState;

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(CreateEmc.CRATE_ENTITY.get(), CrateRenderer::new);
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(CreateEmc.CRATE_MENU.get(), CrateScreen::new);
    }

    @SubscribeEvent
    public static void tooltip(net.neoforged.neoforge.event.entity.player.ItemTooltipEvent event) {
        var stack = event.getItemStack();
        if (stack.isEmpty() || event.getEntity() == null || !event.getEntity().level().isClientSide()) return;
        var item = com.yaskulsky.equivox.api.ItemInfo.fromStack(stack);
        var prices = Prices.client;
        if (!prices.changed(item)) return;
        long purchase = prices.value(item);
        long sale = prices.sell(stack);
        if (purchase == 0 && sale == 0) return;
        var quote = purchase > 0 ? Component.translatable("create_emc.tech.price", Long.toString(purchase))
                : Component.translatable("create_emc.tech.no_exchange");
        event.getToolTip().add(quote.withStyle(net.minecraft.ChatFormatting.AQUA));
        event.getToolTip().add(Component.translatable("create_emc.tech.sell", Long.toString(sale))
                .withStyle(net.minecraft.ChatFormatting.GOLD));
    }

    @SubscribeEvent
    public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        Prices.disconnect();
    }

    public CrateScreen(CrateMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, CrateMenu.WIDTH, CrateMenu.HEIGHT);
        titleLabelX = CrateMenu.GRID_X - 1;
        titleLabelY = CrateMenu.STORAGE_Y - 12;
        inventoryLabelX = titleLabelX;
        inventoryLabelY = CrateMenu.PLAYER_Y - 10;
    }

    @Override protected void init() {
        super.init();
        button(label("supply"), "mark_help", 12, 13, 74,
                () -> minecraft.gui.pushScreenLayer(new CrateTargetScreen(menu, true)));
        button(label("stock"), "stock_help", 12, CONTROLS_Y, 74,
                () -> minecraft.gui.pushScreenLayer(new CrateTargetScreen(menu, false)));
        buyOne = button(Component.literal("+1"), "buy_one", 191, CONTROLS_Y, 28, () -> click(CrateMenu.BUY_ONE));
        buyStack = button(Component.literal("+\u25A4"), "buy_stack", 221, CONTROLS_Y, 28, () -> click(CrateMenu.BUY_STACK));
        craft = addRenderableWidget(new BrassButton(leftPos + 251, topPos + CONTROLS_Y, 42, 18,
                Component.literal("\u25B6"), ignored -> click(CrateMenu.TOGGLE_CRAFT),
                ignored -> label(menu.running() ? "craft_stop" : "craft_start")));
        craftState = Integer.MIN_VALUE;
        updateControls();
    }

    private Button button(Component text, String name, int x, int y, int width, Runnable action) {
        var button = new BrassButton(leftPos + x, topPos + y, width, 18, text,
                ignored -> action.run(), ignored -> label(name));
        button.setTooltip(Tooltip.create(label(name)));
        return addRenderableWidget(button);
    }

    private void click(int id) { minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id); }

    private void updateControls() {
        buyOne.active = buyStack.active = menu.hasStockTarget();
        craft.active = menu.hasStockTarget() && menu.hasModule();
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

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        updateControls();
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (mouseX >= leftPos + 191 && mouseX <= leftPos + 293 && mouseY >= topPos + 9 && mouseY <= topPos + 35) {
            TechProgress.details(graphics, font, topPos + 37);
        }
    }

    @Override protected void extractTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (hoveredSlot != null && (hoveredSlot.index == CrateEntity.STOCK || hoveredSlot.index == CrateEntity.SUPPLY)) {
            boolean supply = hoveredSlot.index == CrateEntity.SUPPLY;
            var lines = new java.util.ArrayList<Component>();
            lines.add(label(supply ? "supply" : "stock").withStyle(net.minecraft.ChatFormatting.GOLD));
            if (hoveredSlot.hasItem()) lines.add(hoveredSlot.getItem().getHoverName());
            lines.add(label("target_help"));
            lines.add(label(supply ? "mark_help" : "stock_help"));
            graphics.setTooltipForNextFrame(font, lines, java.util.Optional.empty(), mouseX, mouseY);
        } else if (hoveredSlot != null && !hoveredSlot.hasItem()
                && (hoveredSlot.index == CrateEntity.STAR || hoveredSlot.index == CrateEntity.MODULE)) {
            graphics.setTooltipForNextFrame(font, label(hoveredSlot.index == CrateEntity.STAR ? "star" : "module"), mouseX, mouseY);
        } else super.extractTooltip(graphics, mouseX, mouseY);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        graphics.pose().pushMatrix();
        graphics.pose().translate(leftPos, topPos);
        panel(graphics, 0, 0, imageWidth, imageHeight);
        graphics.fill(9, 7, imageWidth - 9, 37, SHADE);
        graphics.fill(CrateMenu.GRID_X - 4, CrateMenu.STORAGE_Y - 3,
                CrateMenu.GRID_X + CrateMenu.GRID_WIDTH + 2, CrateMenu.STORAGE_Y + CrateMenu.STORAGE_HEIGHT + 2, SHADE);

        display(graphics, 191, 9, 102, 26);
        for (int x = 194; x < 292; x += 8) graphics.fill(x, 31, x + 1, 33, BRASS);

        slots(graphics, menu.slots);
        if (!menu.getSlot(CrateEntity.STAR).hasItem()) {
            graphics.centeredText(font, "\u2726", 176, 18, GOLD);
        }
        if (!menu.hasModule()) {
            graphics.centeredText(font, "\u2699", 176, 42, TEXT);
        }
        if (!menu.getSlot(CrateEntity.SUPPLY).hasItem()) graphics.centeredText(font, "\u2295", 100, 18, TEXT);
        if (!menu.hasStockTarget()) {
            graphics.centeredText(font, "\u2295", 100, 42, TEXT);
        }
        graphics.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, INK, false);
        graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, INK, false);
        String stock = !menu.hasStockTarget() ? "unset" : !menu.running() ? "idle" : switch (menu.status()) {
            case 1 -> "waiting";
            case 2 -> "full";
            default -> "active";
        };
        graphics.text(font, fit(font, label(menu.supplyLabel()), 51), 113, 18, INK, false);
        graphics.text(font, fit(font, label(stock), 51), 113, 42, INK, false);
        var progress = TechProgress.count();
        graphics.centeredText(font, "EMC  ·  " + progress.learned() + "/" + progress.total(), 242, 13, GOLD);
        String balance = Long.toString(menu.availableEmc());
        float scale = Math.min(1f, 98f / font.width(balance));
        graphics.pose().pushMatrix();
        graphics.pose().translate(242, 22);
        graphics.pose().scale(scale, scale);
        graphics.centeredText(font, balance, 0, 0, TEXT);
        graphics.pose().popMatrix();
    }

    private static MutableComponent label(String key) {
        return Component.translatable("create_emc.crate." + key);
    }
}
