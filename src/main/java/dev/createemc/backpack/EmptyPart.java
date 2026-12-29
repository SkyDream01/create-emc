package dev.createemc.backpack;

import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import com.yaskulsky.equivox.gameObjs.registries.PEDataComponentTypes;
import dev.createemc.CreateEmc;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Compare with the default stack, including its intrinsic components. A drained star may explicitly store zero. */
public record EmptyPart(Holder<Item> item) implements ICustomIngredient {
    public static final DeferredRegister<IngredientType<?>> TYPES =
            DeferredRegister.create(NeoForgeRegistries.INGREDIENT_TYPES, CreateEmc.ID);
    private static final Supplier<IngredientType<EmptyPart>> TYPE = TYPES.register("empty_part", () ->
            new IngredientType<>(BuiltInRegistries.ITEM.holderByNameCodec().fieldOf("item").xmap(EmptyPart::new, EmptyPart::item)));

    @Override public boolean test(ItemStack stack) {
        if (!stack.is(item)) return false;
        var empty = item.value().getDefaultInstance();
        if (ItemStack.isSameItemSameComponents(stack, empty)) return true;
        if (!(item.value() instanceof KleinStar)) return false;
        empty.set(PEDataComponentTypes.STORED_EMC.get(), 0L);
        return ItemStack.isSameItemSameComponents(stack, empty);
    }

    @Override public Stream<Holder<Item>> items() { return Stream.of(item); }
    @Override public boolean isSimple() { return false; }
    @Override public IngredientType<?> getType() { return TYPE.get(); }
}
