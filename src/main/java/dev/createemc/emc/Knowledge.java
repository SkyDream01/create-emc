package dev.createemc.emc;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import com.yaskulsky.equivox.api.proxy.ITransmutationProxy;
import dev.createemc.CreateEmc;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

public final class Knowledge {
    private Knowledge() {}

    public static long value(ItemInfo item) {
        return IEMCProxy.INSTANCE.getValue(item);
    }

    public static ItemInfo persistent(ItemInfo item) {
        return IEMCProxy.INSTANCE.getPersistentInfo(item);
    }

    public static long exchangeValue(ItemInfo item) {
        return item.equals(persistent(item)) ? value(item) : 0;
    }

    public static Predicate<ItemInfo> learned(ServerLevel level, UUID owner) {
        if (owner == null) return item -> false;
        var provider = ITransmutationProxy.INSTANCE.getKnowledgeProviderFor(owner);
        Set<ItemInfo> pending = Pending.get(level).forPlayer(owner);
        return item -> provider.hasKnowledge(item) || pending.contains(persistent(item));
    }

    public static void learn(ServerLevel level, UUID owner, Set<ItemInfo> crafted) {
        if (owner == null || crafted.isEmpty()) return;
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(owner);
        if (player != null) {
            apply(player, crafted);
        } else {
            Pending.get(level).add(owner, crafted);
        }
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Pending pending = Pending.get(player.level());
        if (apply(player, pending.forPlayer(player.getUUID()))) pending.remove(player.getUUID());
    }

    private static boolean apply(ServerPlayer player, Set<ItemInfo> learned) {
        if (learned.isEmpty()) return false;
        var provider = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        if (provider == null) return false;
        for (ItemInfo item : learned) {
            if (provider.addKnowledge(item)) provider.syncKnowledgeChange(player, item, true);
        }
        return true;
    }

    private static final class Pending extends SavedData {
        private static final String FILE = CreateEmc.ID + "_learning";
        private record Entry(UUID owner, List<ItemStack> items) {
            static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                    UUIDUtil.CODEC.fieldOf("Owner").forGetter(Entry::owner),
                    ItemStack.CODEC.listOf().fieldOf("Items").forGetter(Entry::items)
            ).apply(instance, Entry::new));
        }

        private static final Codec<Pending> CODEC = Entry.CODEC.listOf().fieldOf("Players")
                .xmap(Pending::fromEntries, Pending::entries).codec();
        private static final SavedDataType<Pending> TYPE = new SavedDataType<>(
                Identifier.fromNamespaceAndPath(CreateEmc.ID, "learning"), Pending::new, CODEC);
        private final Map<UUID, Set<ItemInfo>> players = new HashMap<>();

        static Pending get(ServerLevel level) {
            var server = level.getServer();
            var storage = server.getDataStorage();
            Pending saved = storage.get(TYPE);
            if (saved != null) return saved;

            // 1.21.1 stored this file directly under data/.
            var previousFile = server.getWorldPath(LevelResource.DATA).resolve(FILE + ".dat");
            if (Files.isRegularFile(previousFile)) {
                try {
                    var tag = storage.readTagFromDisk(previousFile, null, 0).getCompoundOrEmpty("data");
                    var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
                    var migrated = CODEC.parse(ops, tag).resultOrPartial(LogUtils.getLogger()::warn);
                    if (migrated.isPresent()) {
                        saved = migrated.get();
                        saved.setDirty();
                        storage.set(TYPE, saved);
                        return saved;
                    }
                } catch (IOException exception) {
                    LogUtils.getLogger().warn("Could not read legacy Create: EMC knowledge", exception);
                }
            }
            return storage.computeIfAbsent(TYPE);
        }

        Set<ItemInfo> forPlayer(UUID player) {
            return players.getOrDefault(player, Set.of());
        }

        void add(UUID player, Set<ItemInfo> items) {
            if (players.computeIfAbsent(player, ignored -> new LinkedHashSet<>()).addAll(items)) setDirty();
        }

        void remove(UUID player) {
            if (players.remove(player) != null) setDirty();
        }

        private static Pending fromEntries(List<Entry> entries) {
            Pending result = new Pending();
            for (Entry entry : entries) {
                if (entry.items().isEmpty()) continue;
                var items = result.players.computeIfAbsent(entry.owner(), ignored -> new LinkedHashSet<>());
                entry.items().forEach(item -> items.add(ItemInfo.fromStack(item)));
            }
            return result;
        }

        private List<Entry> entries() {
            return players.entrySet().stream().map(entry -> new Entry(entry.getKey(),
                    entry.getValue().stream().map(ItemInfo::createStack).toList())).toList();
        }
    }
}
