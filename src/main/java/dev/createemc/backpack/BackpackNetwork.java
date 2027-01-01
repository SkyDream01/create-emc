package dev.createemc.backpack;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingRecipe;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.CreateEmc;
import java.math.BigInteger;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class BackpackNetwork {
    static final int OPEN = 0, TAKE = 1, ONE = 2, FAVORITE = 3, EQUIP = 4, VIEW = 5, SHOW_ALL = 6;
    private static final StreamCodec<io.netty.buffer.ByteBuf, BigInteger> NUMBER =
            ByteBufCodecs.BYTE_ARRAY.map(BigInteger::new, BigInteger::toByteArray);

    record Action(int session, int sequence, int action, int index, int destination) implements CustomPacketPayload {
        static final Type<Action> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_action"));
        static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Action::session, ByteBufCodecs.VAR_INT, Action::sequence, ByteBufCodecs.VAR_INT, Action::action,
                ByteBufCodecs.VAR_INT, Action::index, ByteBufCodecs.VAR_INT, Action::destination, Action::new);
        @Override public Type<Action> type() { return TYPE; }
    }

    // The snapshot is only a stale-click guard. Always price and move the server's own stack.
    record Transfer(int session, int sequence, boolean storage, int slot, boolean one, ItemStack expected)
            implements CustomPacketPayload {
        static final Type<Transfer> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_transfer"));
        static final StreamCodec<RegistryFriendlyByteBuf, Transfer> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Transfer::session, ByteBufCodecs.VAR_INT, Transfer::sequence,
                ByteBufCodecs.BOOL, Transfer::storage, ByteBufCodecs.VAR_INT, Transfer::slot,
                ByteBufCodecs.BOOL, Transfer::one, ItemStack.STREAM_CODEC, Transfer::expected, Transfer::new);
        @Override public Type<Transfer> type() { return TYPE; }
    }

    record Configure(int session, int sequence, Building.Settings settings) implements CustomPacketPayload {
        static final Type<Configure> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_build"));
        static final StreamCodec<RegistryFriendlyByteBuf, Configure> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Configure::session, ByteBufCodecs.VAR_INT, Configure::sequence,
                Building.Settings.CODEC, Configure::settings, Configure::new);
        @Override public Type<Configure> type() { return TYPE; }
    }

    record Material(ItemInfo item, int goal, int have, int available, Component reason) {
        int external() { return Math.max(0, goal - have - available); }
        static final StreamCodec<RegistryFriendlyByteBuf, Material> CODEC = StreamCodec.composite(
                ItemInfo.STREAM_CODEC, Material::item, ByteBufCodecs.VAR_INT, Material::goal,
                ByteBufCodecs.VAR_INT, Material::have, ByteBufCodecs.VAR_INT, Material::available,
                ComponentSerialization.TRUSTED_STREAM_CODEC, Material::reason, Material::new);
    }

    record Quote(int session, int sequence, int selected, int source, BigInteger cost, List<Material> rows)
            implements CustomPacketPayload {
        static final Type<Quote> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_preset"));
        static final StreamCodec<RegistryFriendlyByteBuf, Quote> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Quote::session, ByteBufCodecs.VAR_INT, Quote::sequence,
                ByteBufCodecs.VAR_INT, Quote::selected, ByteBufCodecs.VAR_INT, Quote::source,
                NUMBER, Quote::cost, Material.CODEC.apply(ByteBufCodecs.list(Presets.LINES)), Quote::rows, Quote::new);
        @Override public Type<Quote> type() { return TYPE; }
    }

    record Notice(int session, int sequence, Component message) implements CustomPacketPayload {
        static final Type<Notice> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_notice"));
        static final StreamCodec<RegistryFriendlyByteBuf, Notice> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Notice::session, ByteBufCodecs.VAR_INT, Notice::sequence,
                ComponentSerialization.TRUSTED_STREAM_CODEC, Notice::message, Notice::new);
        @Override public Type<Notice> type() { return TYPE; }
    }

    record Detail(boolean auto, int required, int locked, ItemStack missing, long shortage) {
        static final StreamCodec<RegistryFriendlyByteBuf, Detail> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Detail::auto, ByteBufCodecs.VAR_INT, Detail::required,
                ByteBufCodecs.VAR_INT, Detail::locked, ItemStack.OPTIONAL_STREAM_CODEC, Detail::missing,
                ByteBufCodecs.VAR_LONG, Detail::shortage, Detail::new);
        static final Detail DIRECT = new Detail(false, 0, 0, ItemStack.EMPTY, 0);
    }

    record Offer(int index, ItemInfo item, BigInteger count, BigInteger cost, Detail detail) {
        static final StreamCodec<RegistryFriendlyByteBuf, Offer> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Offer::index, ItemInfo.STREAM_CODEC, Offer::item,
                NUMBER, Offer::count, NUMBER, Offer::cost, Detail.CODEC, Offer::detail, Offer::new);
    }

    record Page(int session, BigInteger balance, boolean reset, boolean scanning, List<Offer> offers)
            implements CustomPacketPayload {
        static final Type<Page> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_page"));
        static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.composite(
                ByteBufCodecs.INT, Page::session, NUMBER, Page::balance, ByteBufCodecs.BOOL, Page::reset,
                ByteBufCodecs.BOOL, Page::scanning, Offer.CODEC.apply(ByteBufCodecs.list(128)), Page::offers, Page::new);
        @Override public Type<Page> type() { return TYPE; }
    }

    // The client no longer has the server recipe manager. Send only the display stacks for this storyboard.
    private static List<ItemStack> diagram = List.of();
    public static List<ItemStack> diagram() { return diagram; }

    private record Diagram(List<ItemStack> cells) implements CustomPacketPayload {
        static final Type<Diagram> TYPE = new Type<>(Identifier.fromNamespaceAndPath(CreateEmc.ID, "pack_diagram"));
        static final StreamCodec<RegistryFriendlyByteBuf, Diagram> CODEC = ItemStack.OPTIONAL_STREAM_CODEC
                .apply(ByteBufCodecs.list(25)).map(Diagram::new, Diagram::cells);
        @Override public Type<Diagram> type() { return TYPE; }
    }

    public static void syncDiagram(OnDatapackSyncEvent event) {
        var level = event.getPlayerList().getServer().overworld();
        var key = ResourceKey.create(Registries.RECIPE, CreateEmc.BACKPACK.getId());
        var recipe = level.getServer().getRecipeManager().byKey(key).orElse(null);
        var context = SlotDisplayContext.fromLevel(level);
        List<ItemStack> cells = List.of();
        if (recipe != null && recipe.value() instanceof MechanicalCraftingRecipe mechanical
                && mechanical.getPattern().width() == 5 && mechanical.getPattern().height() == 5)
            cells = mechanical.getPattern().ingredients().stream().map(i -> i.flatMap(ingredient ->
                    ingredient.display().resolveForStacks(context).stream().filter(ingredient::test).findFirst())
                    .orElse(ItemStack.EMPTY)).toList();
        var payload = new Diagram(cells);
        event.getRelevantPlayers().forEach(player -> PacketDistributor.sendToPlayer(player, payload));
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Diagram.TYPE, Diagram.CODEC, (payload, context) -> diagram = List.copyOf(payload.cells()));
        registrar.playToServer(Action.TYPE, Action.CODEC, (msg, context) -> {
            if (!(context.player() instanceof ServerPlayer sp)) return;
            if (msg.action == OPEN) {
                if (!sp.isCreative()) EnergyBackpack.open(sp, EnergyBackpack.WORN);
            } else if (sp.containerMenu instanceof BackpackMenu menu) menu.action(sp, msg);
        });
        registrar.playToServer(Configure.TYPE, Configure.CODEC, (msg, context) -> {
            if (context.player() instanceof ServerPlayer sp && sp.containerMenu instanceof BackpackMenu menu)
                menu.configure(sp, msg);
        });
        registrar.playToServer(Transfer.TYPE, Transfer.CODEC, (msg, context) -> {
            if (context.player() instanceof ServerPlayer sp && sp.containerMenu instanceof BackpackMenu menu)
                menu.transfer(sp, msg);
        });
        registrar.playToClient(Quote.TYPE, Quote.CODEC, (msg, context) -> {
            if (context.player().containerMenu instanceof BackpackMenu menu && menu.session == msg.session
                    && menu.presetView && menu.sequence == msg.sequence) menu.quote = msg;
        });
        registrar.playToClient(Notice.TYPE, Notice.CODEC, (msg, context) -> {
            if (context.player().containerMenu instanceof BackpackMenu menu && menu.session == msg.session
                    && menu.sequence == msg.sequence) {
                menu.notice = msg.message;
                menu.noticeUntil = menu.owner.tickCount + 60;
            }
        });
        registrar.playToClient(Page.TYPE, Page.CODEC, (page, context) -> {
            if (!(context.player().containerMenu instanceof BackpackMenu menu) || menu.session != page.session) return;
            if (page.reset) menu.offers.clear();
            else if (!page.balance.equals(menu.balance)) {
                menu.offers.replaceAll((index, o) -> o.detail.auto || o.cost.signum() <= 0 ? o :
                        new Offer(index, o.item, page.balance.divide(o.cost), o.cost, o.detail));
            }
            menu.scanning = page.scanning;
            menu.balance = page.balance;
            for (var entry : page.offers) menu.offers.put(entry.index, entry);
            menu.revision++;
        });
    }
}
