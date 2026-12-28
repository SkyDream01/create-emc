package dev.createemc.tech;

import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

public final class TechnologyData extends SavedData {
    private static final Factory<TechnologyData> FACTORY = new Factory<>(TechnologyData::new, TechnologyData::load);
    private final Map<UUID, EnumSet<Tech>> players = new HashMap<>();

    public static TechnologyData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, "create_emc_technologies");
    }

    public int mask(UUID id) {
        var set = players.get(id);
        if (set == null) return 0;
        int enabled = Tech.enabled();
        if (set.contains(Tech.ALL) && Rules.enabled.get(Tech.ALL).get()) return enabled | Tech.ALL.bit();
        int mask = 0;
        for (Tech tech : set) mask |= tech.bit();
        return mask & enabled;
    }

    public static boolean canLearn(int mask, Tech tech) {
        return Rules.enabled.get(tech).get() && (mask & tech.bit()) == 0;
    }

    public boolean unlock(UUID id, Tech tech) {
        if (id == null || !Rules.enabled.get(tech).get() || (mask(id) & tech.bit()) != 0) return false;
        if (!players.computeIfAbsent(id, ignored -> EnumSet.noneOf(Tech.class)).add(tech)) return false;
        setDirty();
        return true;
    }

    public static boolean learn(ServerPlayer player, Tech tech) {
        if (!get(player.serverLevel()).unlock(player.getUUID(), tech)) return false;
        Prices.learned(player);
        player.displayClientMessage(tech.title().copy().append(" · ").append(
                net.minecraft.network.chat.Component.translatable("create_emc.tech.known")), true);
        return true;
    }

    public static TechnologyData load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new TechnologyData();
        for (String key : tag.getAllKeys()) {
            UUID id;
            try {
                id = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                com.mojang.logging.LogUtils.getLogger().warn("Ignoring invalid technology owner {}", key);
                continue;
            }
            var set = EnumSet.noneOf(Tech.class);
            for (Tech tech : Tech.values()) if (tag.getCompound(key).getBoolean(tech.id())) set.add(tech);
            data.players.put(id, set);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        players.forEach((id, set) -> {
            CompoundTag entry = new CompoundTag();
            set.forEach(tech -> entry.putBoolean(tech.id(), true));
            tag.put(id.toString(), entry);
        });
        return tag;
    }
}
