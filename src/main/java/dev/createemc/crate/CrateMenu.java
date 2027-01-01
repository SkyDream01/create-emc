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
    public static final int CANCEL = 3;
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
    private final DataSlot mode = DataSlot.standalone();
    private final DataSlot minimum = DataSlot.standalone();
    private final DataSlot goal = DataSlot.standalone();
    private final DataSlot delivered = DataSlot.standalone();
    private final DataSlot have = DataSlot.standalone();
    private final DataSlot source = DataSlot.standalone();
    private final DataSlot lastPause = DataSlot.standalone();
    private StockPayload previewRequest;
    private ItemStack previewTarget = ItemStack.EMPTY;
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
        addDataSlot(mode);
        addDataSlot(minimum);
        addDataSlot(goal);
        addDataSlot(delivered);
        addDataSlot(have);
        addDataSlot(source);
        addDataSlot(lastPause);
    }

    @Override public void broadcastChanges() {
        if (crate != null) {
            currentEmc = crate.availableEmc();
            running.set(crate.running() ? 1 : 0);
            var order = crate.order();
            status.set(order.status().ordinal());
            mode.set(order.mode.ordinal());
            minimum.set(order.minimum);
            goal.set(order.goal);
            delivered.set(order.delivered());
            have.set(crate.stockCount());
            source.set(order.lastSource().ordinal());
            lastPause.set(order.lastPause().ordinal());
            supplyState.set(supplyStatus());
        }
        super.broadcastChanges();
    }

    public long availableEmc() { return currentEmc; }
    public boolean running() { return running.get() != 0; }
    public StockOrder.Status status() { return StockOrder.Status.values()[status.get()]; }
    StockOrder.Mode mode() { return StockOrder.Mode.values()[mode.get()]; }
    int minimum() { return minimum.get(); }
    int goal() { return goal.get(); }
    int delivered() { return delivered.get(); }
    int have() { return have.get(); }
    void addHistory(List<Component> lines) {
        var last = StockOrder.Source.values()[source.get()];
        if (last != StockOrder.Source.NONE)
            lines.add(Component.translatable("create_emc.crate.last_source", Component.translatable(
                    "create_emc." + (last == StockOrder.Source.MIXED ? "crate.mixed" : last == StockOrder.Source.DIRECT ? "tech.direct" : "tech.made"))));
        var pause = StockOrder.Status.values()[lastPause.get()];
        if (pause != StockOrder.Status.IDLE && pause != status())
            lines.add(Component.translatable("create_emc.crate.last_pause", Component.translatable("create_emc.crate." + pause.key())));
    }

    Component progress() {
        return switch (mode()) {
            case FIXED -> Component.translatable("create_emc.crate.fixed_progress", delivered(), goal(), goal() - delivered(), have());
            case MAINTAIN -> Component.translatable("create_emc.crate.keep_progress", have(), minimum(), goal());
            case LEGACY -> Component.translatable("create_emc.crate.legacy");
            case IDLE -> Component.translatable("create_emc.crate.have", have());
        };
    }
    public boolean hasModule() { return getSlot(CrateEntity.MODULE).hasItem(); }
    private int supplyStatus() {
        if (crate.supplyTarget().isEmpty()) return 0;
        if (crate.linked()) return 5;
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
            case 5 -> "linked";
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
        previewRequest = null;
        var item = BuiltInRegistries.ITEM.getValue(request.itemId());
        Component summary;
        if (item == Items.AIR || !item.isEnabled(player.level().enabledFeatures())) {
            summary = previewText("unknown_item");
        } else if (request.supply()) {
            summary = CrateBlock.setSupply(crate, item.getDefaultInstance());
        } else {
            if (crate.running()) return;
            crate.setStockTarget(item.getDefaultInstance());
            stock(player, new StockPayload(containerId, request.selection(), 0, 1, false));
            return;
        }
        PacketDistributor.sendToPlayer(player, new CraftingPreviewPayload(containerId, request.selection(), summary, List.of()));
    }

    public void stock(ServerPlayer player, StockPayload request) {
        if (crate == null || request.containerId() != containerId || !stillValid(player)
                || !StockOrder.valid(crate.stockTarget(), request.minimum(), request.goal())) return;
        if (request.submit()) {
            if (previewRequest == null || !ItemStack.matches(previewTarget, crate.stockTarget())
                    || request.selection() != previewRequest.selection() || request.minimum() != previewRequest.minimum()
                    || request.goal() != previewRequest.goal()) return;
            previewRequest = null;
            crate.startOrder(request.minimum(), request.goal());
            return;
        }
        previewRequest = request;
        previewTarget = crate.stockTarget().copy();
        refreshPreview(player);
    }

    public void refreshPreview(ServerPlayer player) {
        var request = previewRequest;
        if (request == null || !stillValid(player) || !ItemStack.matches(previewTarget, crate.stockTarget())) return;
        var target = crate.stockTarget();
        int have = crate.stockCount();
        int needed = request.minimum() == 0 ? request.goal() : have >= request.minimum() ? 0 : request.goal() - have;
        int count = Math.min(64, needed);
        var materials = List.<CraftingPreviewPayload.Material>of();
        Component summary;
        if (count == 0) summary = previewText("sleeping", request.minimum());
        else {
            var plan = crate.previewStock(count);
            if (plan == null) summary = previewText("no_recipe");
            else {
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
                var info = ItemInfo.fromStack(target);
                long bought = plan.bought().getOrDefault(info, 0L);
                if (bought > 0) details.addFirst(new CraftingPreviewPayload.Material(target, bought,
                        Component.translatable("create_emc.tech.direct")));
                if (plan.fuel().signum() > 0) details.add(new CraftingPreviewPayload.Material(target, count,
                        Component.translatable("create_emc.tech.fuel", plan.fuel().toString())));
                materials = details.stream().limit(4096).toList();
                var reason = StockOrder.diagnose(crate, plan);
                var cost = previewText("batch_cost", count, plan.cost().toString());
                long surplus = Math.max(0, plan.stock().getOrDefault(info, 0L) - have - count);
                if (plan.targetBatches() > 0 && plan.missing().isEmpty())
                    cost.append("\n").append(previewText("batches", plan.targetBatches(), surplus));
                if (reason != StockOrder.Status.ACTIVE)
                    cost.append("\n").append(Component.translatable("create_emc.crate." + reason.key()));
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
        if (id != CANCEL) return false;
        previewRequest = null;
        crate.cancelOrder();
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
                if (!sample.isEmpty() && crate.running()) {
                    player.sendOverlayMessage(Component.translatable("create_emc.crate.stock_help"));
                    return;
                }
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
