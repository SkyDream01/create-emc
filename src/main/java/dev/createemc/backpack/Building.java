package dev.createemc.backpack;

import static dev.createemc.backpack.EnergyBackpack.*;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;

public final class Building {
    static final int STOCK = 0, EXCHANGE = 1, CRAFT = 2;

    record Settings(int slots, int count, int source, long remaining) {
        static final Settings OFF = new Settings(0, 64, STOCK, 0);
        static final StreamCodec<ByteBuf, Settings> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Settings::slots, ByteBufCodecs.VAR_INT, Settings::count,
                ByteBufCodecs.VAR_INT, Settings::source, ByteBufCodecs.VAR_LONG, Settings::remaining, Settings::new);

        boolean valid() {
            return equals(OFF) || slots > 0 && slots < 512 && count > 0 && count <= 64
                    && source >= STOCK && source <= CRAFT && remaining >= 0 && (source != STOCK || remaining == 0);
        }

        boolean allows(int slot) { return slot >= 0 && slot < 9 && (slots & 1 << slot) != 0; }
    }

    private static boolean active(ServerPlayer player, ItemStack sample) {
        return !player.level().captureBlockSnapshots && !player.level().restoringBlockSnapshots
                && player.hasData(BUILD) && player.getData(BUILD).slots != 0 && player.hasData(BACK)
                && player.gameMode() == GameType.SURVIVAL && !player.hasInfiniteMaterials() && player.isAlive()
                && player.containerMenu == player.inventoryMenu && player.inventoryMenu.getCarried().isEmpty()
                && !sample.isEmpty() && sample.isStackable() && sample.getItem().getClass() == BlockItem.class
                && sample.isItemEnabled(player.level().enabledFeatures());
    }

    public static boolean canRefill(ServerPlayer player, ItemStack held) {
        return active(player, held) && player.getData(BUILD).allows(player.getInventory().getSelectedSlot());
    }

    public static void pick(ServerPlayer player, ItemStack sample) {
        if (!active(player, sample)) return;
        var inv = player.getInventory();
        if (inv.findSlotMatchingItem(sample) != -1) return;
        var settings = player.getData(BUILD);
        for (int i = 0; i < 9; i++) {
            int slot = (inv.getSelectedSlot() + i) % 9;
            if (settings.allows(slot) && inv.getItem(slot).isEmpty()) {
                refill(player, sample, slot);
                return;
            }
        }
        player.sendOverlayMessage(label("build.full"));
    }

    public static void refill(ServerPlayer player, ItemStack sample, int slot) {
        if (!active(player, sample)) return;
        var settings = player.getData(BUILD);
        var inv = player.getInventory();
        var bag = player.getData(BACK);
        if (!settings.allows(slot) || !inv.getItem(slot).isEmpty() || !bag.is(CreateEmc.BACKPACK.get())
                || bag.getCount() != 1) return;
        var contents = bag.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        if (contents.getSlots() > 28) return;
        var cargo = NonNullList.withSize(28, ItemStack.EMPTY);
        contents.copyInto(cargo);
        int count = Math.min(settings.count, sample.getMaxStackSize());

        // A partial physical refill never triggers a purchase. Keep equipped items and the module in place.
        int moved = 0;
        for (int i = 0; i < 27 && moved < count; i++)
            moved += take(cargo.get(i), sample, count - moved);
        if (moved > 0) save(bag, cargo);
        for (int i = 0; i < 36 && moved < count; i++)
            moved += take(inv.getItem((i + 9) % 36), sample, count - moved);
        if (moved > 0) {
            inv.setItem(slot, sample.copyWithCount(moved));
            inv.setChanged();
            return;
        }

        // ItemInfo may normalize variants. Only plain building blocks can enter the planner.
        if (settings.source == STOCK || !sample.getComponentsPatch().isEmpty() || !fits(sample)
                || sample.isDamageableItem() || sample.isEnchanted() || sample.has(DataComponents.CONTAINER)
                || ((BlockItem)sample.getItem()).getBlock().defaultBlockState().hasBlockEntity()) {
            player.sendOverlayMessage(label("build.missing"));
            return;
        }
        var wallet = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (wallet == null) return;
        var target = ItemInfo.fromStack(sample);
        if (!ItemStack.isSameItemSameComponents(target.createStack(), sample)) return;
        var shop = new Fabrication(player, wallet, Prices.of(player), bag, cargo, settings);
        shop.refill(target, slot, count);
    }

    private static int take(ItemStack stack, ItemStack sample, int limit) {
        if (!ItemStack.isSameItemSameComponents(stack, sample)) return 0;
        int amount = Math.min(stack.getCount(), limit);
        stack.shrink(amount);
        return amount;
    }

    static void save(ItemStack bag, NonNullList<ItemStack> cargo) {
        var contents = ItemContainerContents.fromItems(cargo);
        if (contents.getSlots() == 0) bag.remove(DataComponents.CONTAINER);
        else bag.set(DataComponents.CONTAINER, contents);
    }
}
