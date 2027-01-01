package dev.createemc.backpack;

import static dev.createemc.backpack.EnergyBackpack.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction;
import com.yaskulsky.equivox.gameObjs.container.inventory.TransmutationInventory;
import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import dev.createemc.CreateEmc;
import dev.createemc.energy.EnergyStore;
import dev.createemc.tech.Prices;
import dev.createemc.tech.TechBook;
import dev.createemc.tech.TechnologyData;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.neoforged.neoforge.network.PacketDistributor;

public final class BackpackMenu extends AbstractContainerMenu {
    static final int PLAYER = 10, HOTBAR = 37, ARMOR = 46, OFFHAND = 50, STORAGE = 51, UPGRADE = 78, RECYCLE = 79, CHARGER = 80;
    static final int CURSOR = -1, SHIFT = -2;
    final int source, session;
    int sequence;
    final Player owner;
    final ItemStack bag;
    final SimpleContainer cargo = new SimpleContainer(28) {
        @Override public void setChanged() {
            super.setChanged();
            if (catalog != null) saveCargo();
        }
    };
    private final CraftingContainer grid = new TransientCraftingContainer(this, 3, 3);
    private final SimpleContainer charger = new SimpleContainer(1);
    private final ResultContainer result = new ResultContainer();
    private final Catalog catalog;
    private boolean closed;
    boolean storageView, buildView, presetView;
    BackpackNetwork.Quote quote;
    private Presets presets;
    int workingUntil;
    // Client-side view, keyed by a stable server-assigned index.
    final Map<Integer, BackpackNetwork.Offer> offers = new LinkedHashMap<>();
    BigInteger balance = BigInteger.ZERO;
    int revision;
    boolean scanning;
    Component notice;
    int noticeUntil;

    public BackpackMenu(int id, Inventory inventory, int source, int session) {
        super(CreateEmc.BACKPACK_MENU.get(), id);
        this.source = source;
        this.session = session;
        owner = inventory.player;
        bag = at(owner, source);
        catalog = owner instanceof ServerPlayer sp ? new Catalog(this, sp) : null;
        addSlot(new ResultSlot(owner, grid, result, 0, 263, 101));
        for (int i = 0; i < 9; i++) addSlot(new Slot(grid, i, 191 + i % 3 * 18, 83 + i / 3 * 18));
        for (int i = 0; i < 36; i++) {
            int slot = (i + 9) % 36;
            addSlot(new Slot(inventory, slot, 9 + i % 9 * 18, i < 27 ? 155 + i / 9 * 18 : 213) {
                @Override public boolean mayPickup(Player p) { return slot != source; }
                @Override public boolean mayPlace(ItemStack stack) { return slot != source; }
            });
        }
        var icons = List.of(InventoryMenu.EMPTY_ARMOR_SLOT_HELMET, InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
                InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS, InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS, InventoryMenu.EMPTY_ARMOR_SLOT_SHIELD);
        var equipment = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND);
        for (int i = 0; i < 5; i++) {
            var part = equipment.get(i);
            var icon = icons.get(i);
            int slot = i == 4 ? 40 : 39 - i;
            addSlot(new Slot(inventory, slot, 191 + i * 18, 52) {
                @Override public boolean mayPlace(ItemStack stack) { return slot != source && (slot == 40 || stack.canEquip(part, owner)); }
                @Override public boolean mayPickup(Player p) {
                    return slot != source && (slot == 40 || p.isCreative() || !EnchantmentHelper.has(getItem(), EnchantmentEffectComponents.PREVENT_ARMOR_CHANGE));
                }
                @Override public int getMaxStackSize() { return slot == 40 ? super.getMaxStackSize() : 1; }
                @Override public void setByPlayer(ItemStack next, ItemStack old) {
                    owner.onEquipItem(part, old, next);
                    super.setByPlayer(next, old);
                }
                @Override public Identifier getNoItemIcon() {
                    return icon;
                }
            });
        }
        bag.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyInto(cargo.getItems());
        for (int i = 0; i < 27; i++) {
            addSlot(new Slot(cargo, i, 9 + i % 9 * 18, 69 + i / 9 * 18) {
                @Override public boolean mayPlace(ItemStack stack) { return isActive() && fits(stack); }
                @Override public boolean mayPickup(Player p) { return storageView && !buildView; }
                @Override public boolean isActive() { return storageView && !buildView; }
            });
        }
        addSlot(new Slot(cargo, 27, 291, 52) {
            @Override public boolean mayPlace(ItemStack stack) { return stack.is(CreateEmc.MODULE.get()); }
            @Override public int getMaxStackSize() { return 1; }
        });
        // Only an explicit click on this target may consume a technology book.
        addSlot(new Slot(new SimpleContainer(1), 0, 291, 101) {
            @Override public boolean isActive() { return !storageView; }
            @Override public boolean mayPlace(ItemStack stack) { return false; }
            @Override public boolean mayPickup(Player p) { return false; }
        });
        addSlot(new Slot(charger, 0, 291, 8) {
            @Override public boolean mayPlace(ItemStack stack) { return stack.getItem() instanceof KleinStar; }
            @Override public int getMaxStackSize() { return 1; }
            @Override public void setByPlayer(ItemStack next, ItemStack old) {
                super.setByPlayer(next, old);
                // Only a placement pays. Menu refreshes, page changes and later sales never draw EMC.
                if (owner instanceof ServerPlayer sp && !next.isEmpty()) chargeStar(sp);
            }
        });
    }

    static long chargeAmount(ItemStack stack, BigInteger balance) {
        if (balance.signum() <= 0) return 0;
        return balance.min(BigInteger.valueOf(EnergyStore.wholeChargeRoom(stack))).longValueExact();
    }

    private void chargeStar(ServerPlayer player) {
        if (player.containerMenu != this || !stillValid(player)) return;
        var stack = charger.getItem(0);
        if (stack.getCount() != 1 || !(stack.getItem() instanceof KleinStar star)) return;
        var wallet = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (wallet == null) return;
        var before = wallet.getEmc();
        long amount = chargeAmount(stack, before);
        if (amount == 0) return;
        var charged = stack.copy();
        long accepted = star.insertEmc(charged, amount, EmcAction.EXECUTE);
        if (accepted <= 0 || accepted > amount || star.getStoredEmc(charged) - star.getStoredEmc(stack) != accepted) return;
        var after = before.subtract(BigInteger.valueOf(accepted));
        wallet.setEmc(after);
        if (!after.equals(wallet.getEmc())) {
            wallet.setEmc(before);
            reject(player, "charge_failed");
            return;
        }
        charger.setItem(0, charged);
        wallet.syncEmc(player);
        EnergyBackpack.updateLook(player);
    }

    void saveCargo() {
        if (!stillValid(owner)) return;
        if (cargo.isEmpty()) bag.remove(DataComponents.CONTAINER);
        else bag.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(cargo.getItems()));
        owner.getInventory().setChanged();
    }

    boolean module() { return cargo.getItem(27).is(CreateEmc.MODULE.get()); }

    @Override public boolean stillValid(Player p) {
        return !closed && p == owner && p.isAlive() && !p.isSpectator() && (p.level().isClientSide() ||
                at(p, source) == bag && bag.is(CreateEmc.BACKPACK.get()) && bag.getCount() == 1);
    }

    @Override public void slotsChanged(Container c) {
        if (closed || !(owner instanceof ServerPlayer sp)) return;
        var input = grid.asCraftInput();
        var recipe = sp.level().getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, sp.level());
        var output = ItemStack.EMPTY;
        if (recipe.isPresent() && result.setRecipeUsed(sp, recipe.get())) {
            var item = recipe.get().value().assemble(input);
            if (item.isItemEnabled(sp.level().enabledFeatures())) output = item;
        }
        result.setItem(0, output);
    }

    @Override public void removed(Player player) {
        if (closed) return;
        closed = true;
        super.removed(player);
        if (!player.level().isClientSide()) {
            clearContainer(player, charger);
            clearContainer(player, grid);
        }
    }

    @Override public void broadcastChanges() {
        super.broadcastChanges();
        if (catalog != null && stillValid(owner) && owner.containerMenu == this) catalog.tick();
    }

    @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return slot.isActive() && slot.container != result && slot.index != RECYCLE && slot.index != CHARGER && slot.mayPickup(owner);
    }

    @Override public boolean canDragTo(Slot slot) {
        return slot.isActive() && slot.index != RECYCLE && slot.index != CHARGER && super.canDragTo(slot);
    }

    @Override public void clicked(int index, int button, ContainerInput type, Player p) {
        if (!stillValid(p) || index >= slots.size() || type == ContainerInput.SWAP && button == source
                || type == ContainerInput.CLONE || index == lockedSlot() || index >= 0 && !getSlot(index).isActive()) return;
        if (index == RECYCLE) {
            if (type == ContainerInput.PICKUP && (button == 0 || button == 1) && !getCarried().isEmpty()
                    && p instanceof ServerPlayer sp) sell(sp, RECYCLE, button == 1);
            return;
        }
        super.clicked(index, button, type, p);
        if (catalog != null && (cargoSlot(index) || index == UPGRADE)) saveCargo();
    }

    int lockedSlot() { return source == WORN ? -100 : source == 40 ? OFFHAND : HOTBAR + source; }

    static long payout(Prices prices, ItemStack stack) {
        if (stack.isEmpty() || stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).getSlots() > 0
                || stack.has(DataComponents.BUNDLE_CONTENTS)) return 0;
        return prices.sell(stack);
    }

    static boolean playerSlot(int slot) { return slot >= PLAYER && slot < ARMOR; }
    static boolean cargoSlot(int slot) { return slot >= STORAGE && slot < UPGRADE; }

    private void reject(ServerPlayer player, String reason) {
        PacketDistributor.sendToPlayer(player, new BackpackNetwork.Notice(session, sequence, label(reason)));
    }

    private boolean accept(ServerPlayer player, int token, int next) {
        if (player.containerMenu != this || !stillValid(player) || token != session || next != sequence + 1) return false;
        sequence = next;
        return true;
    }

    void transfer(ServerPlayer player, BackpackNetwork.Transfer msg) {
        if (!accept(player, msg.session(), msg.sequence())) return;
        int slot = msg.slot();
        boolean cursor = slot == RECYCLE;
        if (buildView || storageView != msg.storage() || slot == lockedSlot()
                || !(playerSlot(slot) || (storageView ? cargoSlot(slot) : cursor))
                || !cursor && (!getCarried().isEmpty() || !getSlot(slot).mayPickup(player))
                || msg.expected().isEmpty() || !ItemStack.matches(msg.expected(), cursor ? getCarried() : getSlot(slot).getItem())) {
            reject(player, "changed");
            broadcastFullState();
            return;
        }
        if (storageView) {
            if (!moveCargo(player, slot, msg.one())) reject(player, "cannot_store");
        } else sell(player, slot, msg.one());
        broadcastChanges();
    }

    private void sell(ServerPlayer player, int slot, boolean one) {
        if (storageView || player.containerMenu != this || !stillValid(player)) return;
        var stack = playerSlot(slot) ? getSlot(slot).getItem() : getCarried();
        if (slot == RECYCLE && stack.getItem() instanceof TechBook book) {
            if (TechnologyData.learn(player, book.tech)) stack.shrink(1);
            else reject(player, "cannot_learn");
            return;
        }
        var provider = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (provider == null || stack.isEmpty()) {
            reject(player, "failed");
            return;
        }
        long unit = payout(Prices.of(player), stack);
        if (unit <= 0) {
            reject(player, "no_value");
            return;
        }
        // Commit once on the server thread. Do not split the source until the wallet accepts the full credit.
        int amount = one ? 1 : stack.getCount();
        var before = provider.getEmc();
        var after = before.add(BigInteger.valueOf(unit).multiply(BigInteger.valueOf(amount)));
        provider.setEmc(after);
        if (!after.equals(provider.getEmc())) {
            provider.setEmc(before);
            reject(player, "failed");
            return;
        }
        var offered = stack.split(amount);
        if (playerSlot(slot)) getSlot(slot).setChanged();
        provider.syncEmc(player);
        new TransmutationInventory(player).handleKnowledge(offered);
        EnergyBackpack.updateLook(player);
    }

    private boolean moveCargo(Player player, int index, boolean one) {
        if (!storageView || buildView) return false;
        var sourceSlot = getSlot(index);
        var stack = sourceSlot.getItem();
        boolean intoBag = playerSlot(index);
        if (intoBag && !fits(stack)) return false;
        var moving = one ? stack.copyWithCount(1) : stack.copy();
        int requested = moving.getCount();
        if (!moveItemStackTo(moving, intoBag ? STORAGE : PLAYER, intoBag ? UPGRADE : ARMOR, false)) return false;
        var moved = sourceSlot.remove(requested - moving.getCount());
        sourceSlot.onTake(player, moved);
        return true;
    }

    @Override public ItemStack quickMoveStack(Player p, int index) {
        if (!stillValid(p) || index < 0 || index >= slots.size() || index == RECYCLE || index == lockedSlot()) return ItemStack.EMPTY;
        Slot slot = getSlot(index);
        if (!slot.isActive() || !slot.hasItem() || !slot.mayPickup(p)) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var old = stack.copy();
        if (playerSlot(index) || cargoSlot(index)) {
            if (!getCarried().isEmpty()) return ItemStack.EMPTY;
            // Only a validated Transfer with a matching stack and tab may quick-sell.
            return storageView && moveCargo(p, index, false) ? old : ItemStack.EMPTY;
        }
        if (!moveItemStackTo(stack, PLAYER, ARMOR, index == 0)) return ItemStack.EMPTY;
        if (index == 0) slot.onQuickCraft(stack, old);
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY); else slot.setChanged();
        if (stack.getCount() == old.getCount()) return ItemStack.EMPTY;
        slot.onTake(p, stack);
        if (index == 0 && !stack.isEmpty()) p.drop(stack, false, Prediction.SERVER_ONLY);
        return old;
    }

    void configure(ServerPlayer player, BackpackNetwork.Configure msg) {
        if (!accept(player, msg.session(), msg.sequence())) return;
        if (source != WORN || !buildView || presetView || !msg.settings().valid()) {
            reject(player, "changed");
            return;
        }
        player.setData(BUILD, msg.settings());
    }

    void action(ServerPlayer player, BackpackNetwork.Action msg) {
        if (!accept(player, msg.session(), msg.sequence())) return;
        if (msg.action() == BackpackNetwork.VIEW) {
            if (msg.index() == 0 || msg.index() == 1 || (msg.index() == 2 || msg.index() == 3) && source == WORN) {
                resetQuickCraft();
                storageView = msg.index() != 0;
                presetView = msg.index() == 3;
                buildView = msg.index() >= 2;
                presets = presetView ? new Presets() : null;
                quote = null;
            }
            return;
        }
        if (msg.action() == BackpackNetwork.EQUIP) {
            if (!getCarried().isEmpty()) return;
            if (equip(player, source)) player.closeContainer();
            else player.sendOverlayMessage(label(source == WORN ? "full" : "occupied"));
            return;
        }
        if (presetView) {
            presets.handle(this, player, msg);
            return;
        }
        if (storageView) return;
        if (msg.action() == BackpackNetwork.SHOW_ALL) {
            catalog.expand();
            return;
        }
        ItemInfo item = catalog.lookup(msg.index());
        if (item == null) return;
        if (msg.action() == BackpackNetwork.FAVORITE) {
            var key = BuiltInRegistries.ITEM.getKey(item.getItem().value());
            var list = new ArrayList<>(player.getData(STARS));
            if (!list.remove(key)) list.add(key);
            player.setData(STARS, List.copyOf(list));
            return;
        }
        if (msg.action() != BackpackNetwork.TAKE && msg.action() != BackpackNetwork.ONE) return;
        if (order(player, item, msg.destination(), msg.action() == BackpackNetwork.ONE) == 0)
            player.sendOverlayMessage(label("unavailable"));
        broadcastChanges();
    }

    int order(ServerPlayer sp, ItemInfo item, int destination, boolean one) {
        if (storageView || sp.containerMenu != this || !stillValid(sp) || destination == lockedSlot()
                || !(destination == CURSOR || destination == SHIFT || destination >= 1 && destination <= 9
                || destination >= HOTBAR && destination < ARMOR)) return 0;
        var provider = sp.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (provider == null || !item.createStack().isItemEnabled(sp.level().enabledFeatures())) return 0;
        var shop = new Fabrication(this, sp, provider, Prices.of(sp));
        return shop.deliver(item, destination, one);
    }
}
