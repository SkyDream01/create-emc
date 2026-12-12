package dev.createemc.tech;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public enum Tech {
    PRESS(0, "create:pressing create:compacting"),
    CUT(0, "create:cutting"),
    MILL(0, "create:milling"),
    FAN(0, "create:splashing create:haunting minecraft:smoking minecraft:blasting minecraft:smelting"),
    MIX(1, "create:mixing"),
    CRUSH(1, "create:crushing"),
    DEPLOY(1, "create:deploying create:item_application create:sandpaper_polishing"),
    FILL(1, "create:filling"),
    DRAIN(1, "create:emptying"),
    MECHANICAL(2, "create:mechanical_crafting"),
    ASSEMBLY(2, "create:sequenced_assembly"),
    SUPERHEAT(2, ""),
    ALL(3, "");

    public final int tier;
    public final String types;
    public DeferredItem<TechBook> book;

    Tech(int tier, String types) {
        this.tier = tier;
        this.types = types;
    }

    public String id() { return name().toLowerCase(Locale.ROOT); }
    public int bit() { return 1 << ordinal(); }
    public Component title() { return book.get().getDefaultInstance().getHoverName(); }

    public static void register(DeferredRegister.Items items) {
        for (Tech tech : values()) tech.book = items.registerItem(tech.id() + "_book", props -> new TechBook(tech, props));
    }

    public static int enabled() {
        int mask = 0;
        for (Tech tech : values()) if (tech != ALL && Rules.enabled.get(tech).get()) mask |= tech.bit();
        return mask;
    }

    public static Tech first(int mask) {
        for (Tech tech : values()) if ((mask & tech.bit()) != 0) return tech;
        return null;
    }
}
