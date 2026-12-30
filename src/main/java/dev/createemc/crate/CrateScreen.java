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
        button(label("standalone"), "choose_item", 13, 139,
                () -> minecraft.gui.pushScreenLayer(new CrateTargetScreen(menu)));
        buyOne = button(Component.literal("+1"), "buy_one", 157, 18, () -> click(CrateMenu.BUY_ONE));
        buyStack = button(Component.literal("+\u25A4"), "buy_stack", 177, 18, () -> click(CrateMenu.BUY_STACK));
        craft = addRenderableWidget(new BrassButton(leftPos + 197, topPos + CONTROLS_Y, 18, 18,
                Component.literal("\u25B6"), ignored -> click(CrateMenu.TOGGLE_CRAFT),
                ignored -> label(menu.running() ? "craft_stop" : "craft_start")));
        craftState = Integer.MIN_VALUE;
        updateControls();
    }

    private Button button(Component text, String name, int x, int width, Runnable action) {
        var button = new BrassButton(leftPos + x, topPos + CONTROLS_Y, width, 18, text,
                ignored -> action.run(), ignored -> label(name));
        button.setTooltip(Tooltip.create(label(name)));
        return addRenderableWidget(button);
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

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        updateControls();
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (mouseX >= leftPos + 39 && mouseX <= leftPos + 161 && mouseY >= topPos + 9 && mouseY <= topPos + 35) {
            TechProgress.details(graphics, font, topPos + 37);
        }
        if (hoveredSlot == null || hoveredSlot.hasItem() || !menu.getCarried().isEmpty()) return;
        Component help = switch (hoveredSlot.index) {
            case CrateEntity.STAR -> label("star");
            case CrateEntity.MODULE -> label("module");
            case CrateEntity.TARGET -> label("target_help");
            default -> null;
        };
        if (hoveredSlot.index == CrateEntity.TARGET) {
            graphics.setTooltipForNextFrame(font, java.util.List.of(help, label("mark_help")), java.util.Optional.empty(), mouseX, mouseY);
        } else if (help != null) graphics.setTooltipForNextFrame(font, help, mouseX, mouseY);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        graphics.pose().pushMatrix();
        graphics.pose().translate(leftPos, topPos);
        panel(graphics, 0, 0, imageWidth, imageHeight);
        graphics.fill(9, 7, imageWidth - 9, 37, SHADE);
        graphics.fill(CrateMenu.GRID_X - 4, CrateMenu.STORAGE_Y - 3,
                CrateMenu.GRID_X + CrateMenu.GRID_WIDTH + 2, CrateMenu.STORAGE_Y + CrateMenu.STORAGE_HEIGHT + 2, SHADE);

        display(graphics, 39, 9, 122, 26);
        for (int x = 42; x < 160; x += 8) graphics.fill(x, 31, x + 1, 33, BRASS);

        slots(graphics, menu.slots);
        if (!menu.getSlot(CrateEntity.STAR).hasItem()) {
            graphics.centeredText(font, "\u2726", 22, 18, GOLD);
        }
        if (!menu.hasModule()) {
            graphics.centeredText(font, "\u2699", 182, 18, TEXT);
        }
        if (!menu.hasTarget()) {
            graphics.centeredText(font, "\u2295", 209, 18, TEXT);
        }
        graphics.pose().popMatrix();
    }

    @Override protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, INK, false);
        graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, INK, false);
        var progress = TechProgress.count();
        graphics.centeredText(font, "EMC  ·  " + progress.learned() + "/" + progress.total(), 100, 13, GOLD);
        graphics.centeredText(font, Long.toString(menu.availableEmc()), 100, 22, TEXT);
    }

    private static MutableComponent label(String key) {
        return Component.translatable("create_emc.crate." + key);
    }
}
