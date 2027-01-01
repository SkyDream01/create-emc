package dev.createemc.backpack;

import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import dev.createemc.CreateEmc;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@EventBusSubscriber(modid = CreateEmc.ID)
public final class EnergyBackpack extends Item {
    public static final int WORN = -1, POWER = 2, MODULE = 4, WORKING = 8;
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, CreateEmc.ID);
    // The actual stack stays server-side. Only the model flags are broadcast to observers.
    static final Supplier<AttachmentType<ItemStack>> BACK = ATTACHMENTS.register("back",
            () -> AttachmentType.builder(() -> ItemStack.EMPTY).serialize(ItemStack.OPTIONAL_CODEC.fieldOf("pack")).copyOnDeath().build());
    static final Supplier<AttachmentType<Integer>> LOOK = ATTACHMENTS.register("back_appearance",
            () -> AttachmentType.builder(() -> 0).sync(ByteBufCodecs.VAR_INT).build());
    static final Supplier<AttachmentType<List<Identifier>>> STARS = ATTACHMENTS.register("favorites",
            () -> AttachmentType.builder(() -> List.<Identifier>of()).serialize(Identifier.CODEC.listOf().fieldOf("items"))
                    .copyOnDeath().sync((holder, viewer) -> holder == viewer,
                            Identifier.STREAM_CODEC.apply(ByteBufCodecs.list())).build());

    static final Supplier<AttachmentType<List<Presets.Kit>>> PRESETS = ATTACHMENTS.register("presets",
            () -> AttachmentType.builder(Presets::empty)
                    .serialize(Presets.CODEC.fieldOf("kits")).copyOnDeath().build());

    // Per wear session. Spending authority must never travel with a dropped pack or survive logout.
    static final Supplier<AttachmentType<Building.Settings>> BUILD = ATTACHMENTS.register("building",
            () -> AttachmentType.builder(() -> Building.Settings.OFF)
                    .sync((holder, viewer) -> holder == viewer, Building.Settings.CODEC).build());

    public EnergyBackpack(Properties properties) {
        super(properties.stacksTo(1).rarity(Rarity.EPIC).fireResistant());
    }

    @Override public boolean canFitInsideContainerItems() { return false; }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                          Consumer<Component> text, TooltipFlag flags) {
        text.accept(label("help").withStyle(ChatFormatting.GOLD));
        text.accept(label("unlock").withStyle(ChatFormatting.GRAY));
        if (stack.has(DataComponents.CONTAINER) || stack.has(DataComponents.CUSTOM_DATA))
            text.accept(label("protected").withStyle(ChatFormatting.AQUA));
    }

    static MutableComponent label(String key, Object... args) {
        return Component.translatable("create_emc.backpack." + key, args);
    }

    static boolean fits(ItemStack stack) {
        return stack.canFitInsideContainerItems() && !(stack.getItem() instanceof EnergyBackpack)
                && !stack.has(DataComponents.BUNDLE_CONTENTS)
                && stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).getSlots() == 0;
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer sp && !player.isSpectator()) {
            int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : 40;
            if (player.isShiftKeyDown()) {
                if (!equip(sp, slot)) sp.sendOverlayMessage(label("occupied"));
            } else open(sp, slot);
        }
        return InteractionResult.SUCCESS;
    }

    static ItemStack at(Player player, int slot) {
        return slot == WORN ? player.getData(BACK) : player.getInventory().getItem(slot);
    }

    static boolean equip(ServerPlayer player, int slot) {
        var inv = player.getInventory();
        var stack = at(player, slot);
        if (!stack.is(CreateEmc.BACKPACK.get()) || stack.getCount() != 1) return false;
        if (slot == WORN) {
            int empty = inv.getFreeSlot();
            if (empty == -1) return false;
            player.removeData(BACK);
            inv.setItem(empty, stack);
        } else {
            if (!player.getData(BACK).isEmpty()) return false;
            inv.setItem(slot, ItemStack.EMPTY);
            player.setData(BACK, stack);
        }
        player.removeData(BUILD);
        updateLook(player);
        return true;
    }

    static void open(ServerPlayer player, int slot) {
        if (player.isSpectator() || !player.isAlive() || player.containerMenu != player.inventoryMenu
                || !at(player, slot).is(CreateEmc.BACKPACK.get())) return;
        int session = player.getRandom().nextInt();
        player.openMenu(new SimpleMenuProvider((id, inv, p) -> new BackpackMenu(id, inv, slot, session),
                at(player, slot).getHoverName()), buf -> {
                    buf.writeInt(slot);
                    buf.writeInt(session);
                });
    }

    @SubscribeEvent public static void onDeath(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || player.level().getGameRules().get(GameRules.KEEP_INVENTORY)) return;
        player.removeData(BUILD);
        var pack = player.removeData(BACK);
        if (pack == null || pack.isEmpty()) return;
        var drop = new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), pack);
        drop.setDefaultPickUpDelay();
        event.getDrops().add(drop);
    }

    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer sp && sp.tickCount % 5 == 0 && sp.hasData(BACK)) updateLook(sp);
    }

    static void updateLook(ServerPlayer player) {
        int flags = 0;
        var pack = player.getExistingData(BACK).orElse(ItemStack.EMPTY);
        if (!pack.isEmpty()) {
            flags = 1;
            var provider = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
            if (provider != null && provider.getEmc().signum() > 0) flags |= POWER;
            if (pack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).getSlots() > 27) flags |= MODULE;
            if (player.containerMenu instanceof BackpackMenu menu && menu.source == WORN
                    && menu.workingUntil > player.tickCount) flags |= WORKING;
        }
        if (flags != player.getData(LOOK)) player.setData(LOOK, flags);
    }
}
