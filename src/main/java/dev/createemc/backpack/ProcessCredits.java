package dev.createemc.backpack;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import java.math.BigInteger;
import java.util.*;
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
        var ops = registry.createSerializationContext(NbtOps.INSTANCE);
        for (Tag t : data.getListOrEmpty(KEY)) {
            if (!(t instanceof CompoundTag credit)) continue;
            byte[] n = credit.getByteArray("N").orElse(null), d = credit.getByteArray("D").orElse(null);
            if (n == null || d == null || n.length == 0 || d.length == 0 || n.length > 256 || d.length > 256) continue;
            var num = new BigInteger(n);
            var den = new BigInteger(d);
            if (num.signum() > 0 && num.compareTo(den) < 0)
                credit.read("Item", ItemStack.CODEC, ops).ifPresent(s ->
                        credits.put(ItemInfo.fromStack(s), new BigFraction(num, den)));
        }
        return credits;
    }

    static CustomData encode(ItemStack bag, HolderLookup.Provider registry, Map<ItemInfo, BigFraction> credits) {
        var tag = bag.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var list = new ListTag();
        credits.forEach((item, fraction) -> {
            var entry = new CompoundTag();
            entry.store("Item", ItemStack.CODEC, registry.createSerializationContext(NbtOps.INSTANCE), item.createStack());
            entry.putByteArray("N", fraction.getNumerator().toByteArray());
            entry.putByteArray("D", fraction.getDenominator().toByteArray());
            list.add(entry);
        });
        if (list.isEmpty()) tag.remove(KEY); else tag.put(KEY, list);
        return CustomData.of(tag);
    }
}
