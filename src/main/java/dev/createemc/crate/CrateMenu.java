package dev.createemc.crate;

import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.CreateEmc;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.transfer.item.ResourceHandlerSlot;

public final class CrateMenu extends AbstractContainerMenu {
    public static final int BUY_ONE = 0;
    public static final int BUY_STACK = 1;
    public static final int TOGGLE_CRAFT = 2;
    static final int WIDTH = 306;
    static final int SLOT_PITCH = 18;
    private static final int COLUMNS = 9;
    static final int GRID_X = (WIDTH - COLUMNS * SLOT_PITCH) / 2 + 1;
    static final int GRID_WIDTH = COLUMNS * SLOT_PITCH;
    static final int STORAGE_Y = 69;
    static final int STORAGE_HEIGHT = CrateEntity.STORAGE / COLUMNS * SLOT_PITCH;
    static final int PLAYER_Y = STORAGE_Y + STORAGE_HEIGHT + 13;
    static final int HEIGHT = PLAYER_Y + 78;
    private final CrateEntity crate;
    private final DataSlot supplyState = DataSlot.standalone();
    private final DataSlot running = DataSlot.standalone();
    private final DataSlot status = DataSlot.standalone();
    private long currentEmc;
    private int previewSelection;
    private SetTargetPayload previewRequest;
    private CraftingPreviewPayload preview;

    public CrateMenu(int id, Inventory inventory) { this(id, inventory, null); }

    public CrateMenu(int id, Inventory inventory, CrateEntity crate) {
        super(CreateEmc.CRATE_MENU.get(), id);
        this.crate = crate;
        var slots = crate == null ? new CrateEntity.CrateInventory() : crate.slots();
        for (int i = 0; i < CrateEntity.STORAGE; i++) {
            addSlot(new ResourceHandlerSlot(slots, slots::set, i, GRID_X + i % COLUMNS * SLOT_PITCH, STORAGE_Y + i / COLUMNS * SLOT_PITCH));
        }
        addSlot(new ResourceHandlerSlot(slots, slots::set, CrateEntity.STAR, 168, 14));
        addSlot(new ResourceHandlerSlot(slots, slots::set, CrateEntity.MODULE, 168, 38));
        for (int index : new int[]{CrateEntity.STOCK, CrateEntity.SUPPLY}) {
            addSlot(new ResourceHandlerSlot(slots, slots::set, index, 92, index == CrateEntity.STOCK ? 38 : 14) {
                @Override public boolean mayPlace(ItemStack stack) { return false; }
                @Override public boolean mayPickup(Player player) { return false; }
            });
        }

        for (int i = 0; i < Inventory.INVENTORY_SIZE - COLUMNS; i++) {
            addSlot(new Slot(inventory, i + COLUMNS, GRID_X + i % COLUMNS * SLOT_PITCH, PLAYER_Y + i / COLUMNS * SLOT_PITCH));
        }
        for (int i = 0; i < COLUMNS; i++) addSlot(new Slot(inventory, i, GRID_X + i * SLOT_PITCH, PLAYER_Y + 58));

        for (int i = 0; i < 4; i++) {
            int shift = i * 16;
            addDataSlot(new DataSlot() {
                @Override public int get() { return (int) (currentEmc >>> shift) & 0xFFFF; }
                @Override public void set(int value) {
                    currentEmc = (currentEmc & ~(0xFFFFL << shift)) | ((value & 0xFFFFL) << shift);
                }
            });
        }
        addDataSlot(running);
        addDataSlot(status);
        addDataSlot(supplyState);
    }

    @Override public void broadcastChanges() {
        if (crate != null) {
            currentEmc = crate.availableEmc();
            running.set(crate.running() ? 1 : 0);
            status.set(crate.status());
            supplyState.set(supplyStatus());
        }
        super.broadcastChanges();
    }

    public long availableEmc() { return currentEmc; }
    public boolean running() { return running.get() != 0; }
    public int status() { return status.get(); }
    public boolean hasModule() { return getSlot(CrateEntity.MODULE).hasItem(); }
    private int supplyStatus() {
        if (crate.supplyTarget().isEmpty()) return 0;
        var item = ItemInfo.fromStack(crate.supplyTarget());
        long cost = crate.prices().exchange(item);
        if (cost <= 0) return 1;
        if (!crate.learning().test(item)) return 2;
        return cost > currentEmc ? 3 : 4;
    }

    String supplyLabel() {
        return switch (supplyState.get()) {
            case 1 -> "no_price";
            case 2 -> "unlearned";
            case 3 -> "low_emc";
            case 4 -> "ready";
            default -> "unset";
        };
    }

    public boolean hasStockTarget() { return getSlot(CrateEntity.STOCK).hasItem(); }

    @Override public boolean stillValid(Player player) { return crate == null || crate.canUse(player); }

    int beginPreview() {
        preview = null;
        return ++previewSelection;
    }

    public void receivePreview(CraftingPreviewPayload result) {
        if (result.selection() == previewSelection) preview = result;
    }

    CraftingPreviewPayload preview() { return preview; }

    public void selectTarget(ServerPlayer player, SetTargetPayload request) {
        if (crate == null || !stillValid(player)) return;
        previewRequest = request.supply() ? null : request;
        sendPreview(player, request, true);
    }

    public void refreshPreview(ServerPlayer player) {
        if (previewRequest != null && stillValid(player)) sendPreview(player, previewRequest, false);
    }

    private void sendPreview(ServerPlayer player, SetTargetPayload request, boolean select) {
        var item = BuiltInRegistries.ITEM.getValue(request.itemId());
        var materials = List.<CraftingPreviewPayload.Material>of();
        Component summary;
        if (item == Items.AIR || !item.isEnabled(player.level().enabledFeatures())) {
            summary = previewText("unknown_item");
        } else if (request.supply()) {
            summary = CrateBlock.setSupply(crate, item.getDefaultInstance());
        } else {
            var target = item.getDefaultInstance();
            if (select) crate.setStockTarget(target);
            var plan = crate.previewCraft(target);
            if (plan == null) {
                var info = ItemInfo.fromStack(target);
                long exchange = crate.prices().exchange(info);
                var locked = crate.prices().missing(info);
                summary = locked != null && exchange == 0 ? Component.translatable("create_emc.tech.missing", locked.title())
                        : exchange == 0 ? previewText("no_recipe") : previewText(
                        crate.learning().test(info) ? "exchange_cost" : "exchange_unlearned", Long.toString(exchange));
            } else {
                var details = new java.util.ArrayList<CraftingPreviewPayload.Material>();
                plan.missing().forEach((ingredient, amount) -> {
                    var blocked = plan.blocked().get(ingredient);
                    if (blocked != null) {
                        details.add(new CraftingPreviewPayload.Material(ingredient.createStack(), amount,
                                Component.translatable(blocked.translation())));
                        return;
                    }
                    String status = crate.prices().value(ingredient) == 0 ? "no_emc"
                            : crate.prices().exchange(ingredient) == 0 ? "exact_variant" : "unlearned";
                    var locked = crate.prices().missing(ingredient);
                    details.add(new CraftingPreviewPayload.Material(ingredient.createStack(), amount,
                            locked == null
                            ? previewText(status) : Component.translatable("create_emc.tech.missing", locked.title())));
                });
                plan.materials().forEach((itemInfo, amount) -> {
                    if (plan.missing().containsKey(itemInfo)) return;
                    String kind = plan.bought().containsKey(itemInfo) ? "direct" : plan.made().containsKey(itemInfo) ? "made" : "stock";
                    details.add(new CraftingPreviewPayload.Material(itemInfo.createStack(), amount, Component.translatable("create_emc.tech." + kind)));
                });
                if (plan.made().isEmpty() && plan.bought().containsKey(ItemInfo.fromStack(target)))
                    details.add(new CraftingPreviewPayload.Material(target, 1, Component.translatable("create_emc.tech.direct")));
                materials = details.stream().limit(4096).toList();
                var cost = previewText("batch_cost", plan.cost().toString());
                if (!plan.blocked().isEmpty()) cost.append("\n").append(
                        Component.translatable(plan.blocked().values().iterator().next().translation()));
                else if (plan.fuel().signum() > 0) cost.append("\n").append(Component.translatable("create_emc.tech.fuel", plan.fuel().toString()));
                else if (plan.missing().isEmpty()) cost.append("\n").append(previewText("materials_ready"));
                summary = cost;
            }
        }
        PacketDistributor.sendToPlayer(player, new CraftingPreviewPayload(containerId, request.selection(), summary, materials));
    }

    private static MutableComponent previewText(String key, Object... args) {
        return Component.translatable("create_emc.crate.preview." + key, args);
    }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (crate == null || !stillValid(player)) return false;
        switch (id) {
            case BUY_ONE, BUY_STACK -> {
                if (!crate.exchangeToStorage(id == BUY_STACK)) {
                    player.sendOverlayMessage(Component.translatable("create_emc.crate.exchange_failed"));
                }
            }
            case TOGGLE_CRAFT -> crate.toggleRunning();
            default -> { return false; }
        }
        return true;
    }

    @Override public void clicked(int slot, int button, ContainerInput type, Player player) {
        if (!stillValid(player)) return;
        if (slot == CrateEntity.STOCK || slot == CrateEntity.SUPPLY) {
            if (crate == null || type != ContainerInput.PICKUP) return;
            if (button != 1 && (button != 0 || getCarried().isEmpty())) return;
            var sample = button == 1 ? ItemStack.EMPTY : getCarried();
            if (slot == CrateEntity.SUPPLY) player.sendOverlayMessage(CrateBlock.setSupply(crate, sample));
            else {
                previewRequest = null;
                crate.setStockTarget(sample);
            }
            return;
        }
        super.clicked(slot, button, type, player);
    }

    @Override public ItemStack quickMoveStack(Player player, int slotIndex) {
        if (!stillValid(player) || slotIndex == CrateEntity.STOCK || slotIndex == CrateEntity.SUPPLY) return ItemStack.EMPTY;
        Slot slot = getSlot(slotIndex);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack original = stack.copy();
        if (slotIndex < CrateEntity.SLOTS) {
            if (!moveItemStackTo(stack, CrateEntity.SLOTS, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            for (int special : new int[]{CrateEntity.STAR, CrateEntity.MODULE}) {
                if (getSlot(special).mayPlace(stack)) moveItemStackTo(stack, special, special + 1, false);
            }
            if (!stack.isEmpty() && !moveItemStackTo(stack, 0, CrateEntity.STORAGE, false)
                    && stack.getCount() == original.getCount()) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return original;
    }
}
