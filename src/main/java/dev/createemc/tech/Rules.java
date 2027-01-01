package dev.createemc.tech;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class Rules {
    private static final ModConfigSpec.Builder B = new ModConfigSpec.Builder();
    public static final ModConfigSpec.IntValue depth = B.defineInRange("maxDepth", 24, 1, 48);
    static final ModConfigSpec.IntValue limit = B.defineInRange("maxEvaluations", 150000, 100, 2000000);
    static final ModConfigSpec.IntValue rpm = B.defineInRange("rpm", 256, 1, 512);
    static final ModConfigSpec.BooleanValue debug = B.define("debug", false);
    static final ModConfigSpec.ConfigValue<String> bases = B.define("baseEmc", "create:zinc_ingot=128");
    static final ModConfigSpec.ConfigValue<String> fluids = B.define("fluidEmc", "minecraft:water=0");
    static final ModConfigSpec.ConfigValue<String> recipes = B.define("recipeBlacklist", "");
    static final ModConfigSpec.ConfigValue<String> items = B.define("itemBlacklist", "");
    static final ModConfigSpec.ConfigValue<String> exchangeBlacklist = B
            .comment("Comma-separated item IDs excluded from direct EMC purchases. Does not ban resale.")
            .define("exchangeBlacklist", "");
    static final ModConfigSpec.ConfigValue<String> craftingBlacklist = B
            .comment("Comma-separated output item IDs excluded from module crafting. List in both to require physical stock.")
            .define("craftingBlacklist", "");
    static final ModConfigSpec.ConfigValue<String> normal = B.define("heatedFuel", "minecraft:charcoal");
    static final ModConfigSpec.ConfigValue<String> special = B.define("superheatedFuel", "create:blaze_cake");
    static final EnumMap<Tech, ModConfigSpec.BooleanValue> enabled = new EnumMap<>(Tech.class);
    static final EnumMap<Tech, ModConfigSpec.IntValue> tiers = new EnumMap<>(Tech.class);
    static final EnumMap<Tech, ModConfigSpec.ConfigValue<String>> types = new EnumMap<>(Tech.class);
    public static final ModConfigSpec SPEC;

    static {
        for (Tech tech : Tech.values()) {
            B.push(tech.id());
            enabled.put(tech, B.define("enabled", true));
            tiers.put(tech, B.defineInRange("tier", tech.tier, 0, 3));
            types.put(tech, B.define("types", tech.types));
            B.pop();
        }
        SPEC = B.build();
    }

    private static String fluidConfig = "";
    private static Map<String, Long> fluidOverrides = Map.of();

    public static long fluidPrice(Fluid fluid) {
        String config = fluids.get();
        if (!config.equals(fluidConfig)) {
            fluidOverrides = prices(config);
            fluidConfig = config;
        }
        Long fixed = fluidOverrides.get(BuiltInRegistries.FLUID.getKey(fluid).toString());
        if (fixed != null) return fixed;
        var bucket = fluid.getBucket();
        if (bucket == null || bucket == Items.AIR) return -1;
        return new Route.Source(ItemInfo.fromItem(bucket), ItemInfo.fromItem(Items.BUCKET), null)
                .value(IEMCProxy.INSTANCE);
    }

    static Map<String, Long> prices(String input) {
        Map<String, Long> result = new HashMap<>();
        for (String entry : input.split(",")) {
            String[] pair = entry.trim().split("=");
            if (pair.length != 2) continue;
            try {
                long price = Long.parseLong(pair[1].trim());
                if (price >= 0) result.put(pair[0].trim(), price);
            } catch (NumberFormatException ignored) {
                com.mojang.logging.LogUtils.getLogger().warn("Invalid EMC setting {}", entry);
            }
        }
        return result;
    }
}
