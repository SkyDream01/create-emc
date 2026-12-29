package dev.createemc.backpack;

import java.math.BigInteger;
import java.util.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.shaded.org.apache.commons.math3.fraction.BigFraction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

final class ProcessCredits {
    private static final String KEY = "create_emc:credits";

    static Map<ItemInfo, BigFraction> read(ItemStack bag, HolderLookup.Provider registry) {
        var credits = new HashMap<ItemInfo, BigFraction>();
        var data = bag.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        for (Tag t : data.getList(KEY, Tag.TAG_COMPOUND)) {
            var credit = (CompoundTag)t;
            byte[] n = credit.getByteArray("N"), d = credit.getByteArray("D");
            if (n.length == 0 || d.length == 0 || n.length > 256 || d.length > 256) continue;
            var num = new BigInteger(n);
            var den = new BigInteger(d);
            if (num.signum() > 0 && num.compareTo(den) < 0 && credit.contains("Item", Tag.TAG_COMPOUND))
                ItemStack.parse(registry, credit.get("Item")).ifPresent(s ->
                        credits.put(ItemInfo.fromStack(s), new BigFraction(num, den)));
        }
        return credits;
    }

    static CustomData encode(ItemStack bag, HolderLookup.Provider registry, Map<ItemInfo, BigFraction> credits) {
        var tag = bag.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var list = new ListTag();
        credits.forEach((item, fraction) -> {
            var entry = new CompoundTag();
            entry.put("Item", item.createStack().save(registry));
            entry.putByteArray("N", fraction.getNumerator().toByteArray());
            entry.putByteArray("D", fraction.getDenominator().toByteArray());
            list.add(entry);
        });
        if (list.isEmpty()) tag.remove(KEY); else tag.put(KEY, list);
        return CustomData.of(tag);
    }
}
