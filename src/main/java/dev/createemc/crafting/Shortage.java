package dev.createemc.crafting;

import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.tech.Prices;
import java.util.function.Predicate;
import net.minecraft.network.chat.Component;

/** The same unavailable material should have the same explanation at every host. */
public enum Shortage {
    LIMIT, SPACE, CYCLE, TECH, MODULE, MODULE_OR_LEARN, UNLEARNED, VARIANT, EXTERNAL, ENERGY;

    public static Shortage of(ItemInfo item, CraftingPlanner.Problem problem, Prices prices,
                              boolean module, Predicate<ItemInfo> learned) {
        if (problem != null) return switch (problem) {
            case LIMIT -> LIMIT;
            case SPACE -> SPACE;
            case CYCLE -> CYCLE;
        };
        if (item.hasModifiedComponents() && prices.exchange(item) == 0) return VARIANT;
        if (prices.routes(item).isEmpty() && prices.missing(item) != null) return TECH;
        boolean unlearned = prices.exchange(item) > 0 && !learned.test(item);
        if (!module && !prices.routes(item).isEmpty()) return unlearned ? MODULE_OR_LEARN : MODULE;
        if (unlearned) return UNLEARNED;
        return EXTERNAL;
    }

    public Component text(Prices prices, ItemInfo item) {
        return switch (this) {
            case TECH -> Component.translatable("create_emc.tech.missing", prices.missing(item).title());
            case MODULE -> Component.translatable("create_emc.crate.module_missing");
            case MODULE_OR_LEARN -> Component.translatable("create_emc.checklist.unlearned")
                    .append(" · ").append(MODULE.text(prices, item));
            case UNLEARNED -> Component.translatable("create_emc.checklist.unlearned");
            case VARIANT -> Component.translatable("create_emc.checklist.exact_variant");
            case EXTERNAL -> Component.translatable("create_emc.planner.external");
            case ENERGY -> Component.translatable("create_emc.crate.low_emc");
            case LIMIT, SPACE, CYCLE -> Component.translatable("create_emc.planner." + name().toLowerCase(java.util.Locale.ROOT));
        };
    }
}
