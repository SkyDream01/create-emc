package dev.createemc.mixin;

import com.simibubi.create.content.kinetics.crafter.MechanicalCraftingInput;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = MechanicalCraftingInput.class, remap = false)
public interface MechanicalInputAccess {
    @Invoker("<init>")
    static MechanicalCraftingInput createEmc$input(int width, int height, List<ItemStack> items) {
        throw new AssertionError();
    }
}
