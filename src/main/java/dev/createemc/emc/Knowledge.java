package dev.createemc.emc;

import dev.createemc.CreateEmc;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.api.proxy.ITransmutationProxy;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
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
        Pending pending = Pending.get(player.serverLevel());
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
        private final java.util.Map<UUID, Set<ItemInfo>> players = new java.util.HashMap<>();
        private static final Factory<Pending> FACTORY = new Factory<>(Pending::new, Pending::load);

        static Pending get(ServerLevel level) {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, CreateEmc.ID + "_learning");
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

        static Pending load(CompoundTag tag, HolderLookup.Provider registries) {
            Pending result = new Pending();
            for (Tag entry : tag.getList("Players", Tag.TAG_COMPOUND)) {
                CompoundTag player = (CompoundTag) entry;
                if (!player.hasUUID("Owner")) continue;
                Set<ItemInfo> items = new LinkedHashSet<>();
                for (Tag stack : player.getList("Items", Tag.TAG_COMPOUND)) {
                    ItemStack.parse(registries, stack).ifPresent(value -> items.add(ItemInfo.fromStack(value)));
                }
                if (!items.isEmpty()) result.players.put(player.getUUID("Owner"), items);
            }
            return result;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag entries = new ListTag();
            players.forEach((id, items) -> {
                CompoundTag player = new CompoundTag();
                player.putUUID("Owner", id);
                ListTag itemTags = new ListTag();
                items.forEach(item -> itemTags.add(item.createStack().save(registries)));
                player.put("Items", itemTags);
                entries.add(player);
            });
            tag.put("Players", entries);
            return tag;
        }
    }
}
