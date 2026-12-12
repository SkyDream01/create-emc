package dev.createemc.tech;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;

public final class TechBook extends Item {
    private static final ChatFormatting[] COLORS = {ChatFormatting.GREEN, ChatFormatting.AQUA,
            ChatFormatting.BLUE, ChatFormatting.GOLD};
    public final Tech tech;

    TechBook(Tech tech) {
        super(new Properties().stacksTo(1));
        this.tech = tech;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        int tier = Rules.SPEC.isLoaded() ? Rules.tiers.get(tech).get() : tech.tier;
        lines.add(Component.translatable("create_emc.tier." + tier).withStyle(COLORS[tier]));
        lines.add(Component.translatable("create_emc.tech." + tech.id()));
        lines.add(Component.translatable("create_emc.tech.ability").withStyle(ChatFormatting.GRAY));
        boolean learned = (Prices.client.mask & tech.bit()) != 0;
        boolean disabled = Rules.SPEC.isLoaded() && !Rules.enabled.get(tech).get();
        lines.add(Component.translatable("create_emc.tech." + (disabled ? "off" : learned ? "known" : "new"))
                .withStyle(learned ? ChatFormatting.GREEN : ChatFormatting.GRAY));
    }
}
