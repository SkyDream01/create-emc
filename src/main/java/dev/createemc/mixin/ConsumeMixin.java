package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = SlotConsume.class, remap = false)
public abstract class ConsumeMixin {
    @Shadow @Final private TransmutationInventory inv;

    @Redirect(method = "set", at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getSellValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long sale(IEMCProxy proxy, ItemStack stack) { return Prices.of(inv.player).sell(stack); }

    @Inject(method = "mayPlace", at = @At("HEAD"), cancellable = true)
    private void accepts(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (stack.isEmpty()) return;
        var prices = Prices.of(inv.player);
        if (stack.getItem() instanceof TechBook book) cir.setReturnValue(TechnologyData.canLearn(prices.mask, book.tech));
        else if (prices.changed(ItemInfo.fromItem(stack.getItem()))) {
            // The sale cap applies to all variants, including renamed stacks.
            cir.setReturnValue(prices.sell(stack) > 0 || (prices.stack(stack) > 0 && !inv.provider.hasKnowledge(stack)));
        }
    }

    @Inject(method = "set", at = @At("HEAD"), cancellable = true)
    private void read(ItemStack stack, CallbackInfo ci) {
        if (stack.isEmpty()) return;
        if (!(stack.getItem() instanceof TechBook book)) {
            var prices = Prices.of(inv.player);
            if (prices.changed(ItemInfo.fromItem(stack.getItem())) && prices.sell(stack) == 0) {
                ci.cancel();
                if (inv.player instanceof ServerPlayer player) {
                    boolean known = inv.provider.hasKnowledge(stack);
                    if (prices.stack(stack) > 0) inv.handleKnowledge(stack);
                    var rest = stack.copy();
                    if (!known && inv.provider.hasKnowledge(stack)) rest.shrink(1);
                    if (!rest.isEmpty()) player.getInventory().placeItemBackInInventory(rest);
                }
            }
            return;
        }
        ci.cancel();
        if (inv.player instanceof ServerPlayer player) {
            var rest = stack.copy();
            if (TechnologyData.learn(player, book.tech)) rest.shrink(1);
            if (!rest.isEmpty()) player.getInventory().placeItemBackInInventory(rest);
        }
    }
}
