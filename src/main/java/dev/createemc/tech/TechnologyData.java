package dev.createemc.tech;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

public final class TechnologyData extends SavedData {
    public static final net.minecraft.world.level.saveddata.SavedDataType<TechnologyData> FACTORY =
            new net.minecraft.world.level.saveddata.SavedDataType<>(
                    net.minecraft.resources.Identifier.parse("create_emc:technologies"), TechnologyData::new,
                    com.mojang.serialization.Codec.unboundedMap(com.mojang.serialization.Codec.STRING,
                            com.mojang.serialization.Codec.STRING.listOf()).xmap(entries -> {
                        var data = new TechnologyData();
                        entries.forEach((key, names) -> {
                            UUID id;
                            try {
                                id = UUID.fromString(key);
                            } catch (IllegalArgumentException ignored) {
                                com.mojang.logging.LogUtils.getLogger().warn("Ignoring invalid technology owner {}", key);
                                return;
                            }
                            var set = EnumSet.noneOf(Tech.class);
                            for (Tech tech : Tech.values()) if (names.contains(tech.id())) set.add(tech);
                            data.players.put(id, set);
                        });
                        return data;
                    }, data -> {
                        Map<String, List<String>> entries = new HashMap<>();
                        data.players.forEach((id, set) -> entries.put(id.toString(), set.stream().map(Tech::id).toList()));
                        return entries;
                    }));
    private final Map<UUID, EnumSet<Tech>> players = new HashMap<>();

    public static TechnologyData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY);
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
        if (!get(player.level()).unlock(player.getUUID(), tech)) return false;
        Prices.learned(player);
        player.sendSystemMessage(tech.title().copy().append(" · ").append(
                net.minecraft.network.chat.Component.translatable("create_emc.tech.known")), true);
        return true;
    }
}
