package dev.createemc.tech;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.shaded.org.apache.commons.math3.fraction.BigFraction;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.function.ToLongFunction;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;

public record Route(int required, ItemInfo output, int count, List<Input> inputs, List<Charge> charges,
                    BigFraction attempts, CraftingRecipe grid, boolean risky, ItemInfo returned, int returnedCount) {
    public record Input(Ingredient ingredient, List<ItemInfo> choices, int units, boolean catalyst, boolean container, boolean held) {
        public BigFraction unitCost(ItemInfo item, ToLongFunction<ItemInfo> prices) {
            var stack = item.createStack();
            if (held && !catalyst && stack.isDamageableItem()) {
                long price = prices.applyAsLong(item.itemOnly());
                return price > 0 ? new BigFraction(price, (long)stack.getMaxDamage()) : null;
            }
            long price = price(item, prices);
            return price < 0 ? null : new BigFraction(price);
        }

        public long price(ItemInfo item, ToLongFunction<ItemInfo> prices) {
            if (catalyst) return 0;
            long value = prices.applyAsLong(item);
            if (value <= 0) return -1;
            if (container) {
                var returned = remainder(item.createStack());
                if (!returned.isEmpty()) {
                    long refund = prices.applyAsLong(ItemInfo.fromStack(returned));
                    if (refund <= 0 || refund > value / returned.getCount()) return -1;
                    value -= refund * returned.getCount();
                }
            }
            return value;
        }
    }

    // A charge consumes a fraction of a fuel item or of a filled bucket.
    public record Source(ItemInfo item, ItemInfo empty, Long fixed) {
        public long value(ToLongFunction<ItemInfo> prices) {
            if (fixed != null) return fixed;
            long full = prices.applyAsLong(item);
            if (full <= 0) return -1;
            if (empty == null) return full;
            long shell = prices.applyAsLong(empty);
            return shell <= 0 || full < shell ? -1 : full - shell;
        }
    }

    public record Charge(List<Source> options, BigFraction amount, boolean heat) {}

    public static net.minecraft.world.item.ItemStack remainder(net.minecraft.world.item.ItemStack stack) {
        var template = stack.getItem().getCraftingRemainder();
        return template == null ? net.minecraft.world.item.ItemStack.EMPTY : template.create();
    }

    public static BigFraction decimal(float number) {
        var value = new BigDecimal(Float.toString(number));
        return new BigFraction(value.unscaledValue().multiply(BigInteger.TEN.pow(Math.max(0, -value.scale()))),
                BigInteger.TEN.pow(Math.max(0, value.scale())));
    }

    public static BigInteger ceil(BigFraction cost) {
        return cost.getNumerator().add(cost.getDenominator()).subtract(BigInteger.ONE).divide(cost.getDenominator());
    }

    public static BigFraction fuel(int duration, int ticks) {
        if (duration <= 0 || ticks <= 0) throw new IllegalArgumentException("Invalid burn time");
        return duration >= ticks ? new BigFraction(1, duration / ticks) : new BigFraction(Math.ceilDiv(ticks, duration));
    }

    public BigFraction cost(ToLongFunction<ItemInfo> prices) {
        return cost(prices, Map.of());
    }

    BigFraction cost(ToLongFunction<ItemInfo> prices, Map<ItemInfo, BigFraction> bulk) {
        BigFraction total = BigFraction.ZERO;
        for (Input input : inputs) {
            BigFraction best = null;
            for (ItemInfo choice : input.choices) {
                var cost = input.unitCost(choice, prices);
                if (cost != null && !input.catalyst && bulk.containsKey(choice)) {
                    // Keep intermediate products fractional until the final sale. Preserve
                    // the same container deduction used by the manufacturing planner.
                    if (input.held && choice.createStack().isDamageableItem())
                        cost = bulk.get(choice).divide(choice.createStack().getMaxDamage());
                    else cost = cost.subtract(prices.applyAsLong(choice)).add(bulk.get(choice));
                    if (cost.compareTo(BigFraction.ZERO) < 0) cost = BigFraction.ZERO;
                }
                if (cost != null && (best == null || cost.compareTo(best) < 0)) best = cost;
            }
            if (best == null) return null;
            total = total.add(best.multiply(input.units));
        }
        for (Charge charge : charges) {
            BigFraction best = null;
            for (Source source : charge.options) {
                long price = source.value(prices);
                if (price < 0) continue;
                var cost = new BigFraction(price);
                if (source.fixed == null && bulk.containsKey(source.item)) {
                    cost = bulk.get(source.item).subtract(prices.applyAsLong(source.item) - price);
                    if (cost.compareTo(BigFraction.ZERO) < 0) cost = BigFraction.ZERO;
                }
                if (best == null || cost.compareTo(best) < 0) best = cost;
            }
            if (best == null) return null;
            total = total.add(charge.amount.multiply(best));
        }
        return total;
    }
}
