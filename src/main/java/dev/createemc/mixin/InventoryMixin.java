package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.inventory.TransmutationInventory;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = TransmutationInventory.class, remap = false)
public abstract class InventoryMixin {
    @Shadow @Final public Player player;

    @Redirect(method = "updateClientTargets(J)V", at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/capabilities/IKnowledgeProvider;getKnowledge()Ljava/util/Set;"))
    private java.util.Set<ItemInfo> allItems(moze_intel.projecte.api.capabilities.IKnowledgeProvider provider) {
        if (!provider.hasFullKnowledge()) return provider.getKnowledge();
        var all = new java.util.LinkedHashSet<>(provider.getKnowledge());
        all.addAll(Prices.client.extensions());
        return all;
    }

    @Redirect(method = {"writeIntoOutputSlot", "itemLearned", "getMaxDisplayedEmc"}, at = @At(value = "INVOKE", target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getValue(Lnet/minecraft/world/item/ItemStack;)J"))
    private long quote(IEMCProxy proxy, ItemStack stack) { return Prices.of(player).stack(stack); }

    @Redirect(method = "lambda$updateClientTargets$4", at = @At(value = "INVOKE", target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getValue(Lmoze_intel/projecte/api/ItemInfo;)J"))
    private static long display(IEMCProxy proxy, ItemInfo item) { return Prices.client.value(item); }

    @Redirect(method = {"itemLearned", "itemUnlearned", "updateClientTargets(J)V", "maybeUpdateClientTargets"},
            at = @At(value = "INVOKE", target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;getValue(Lmoze_intel/projecte/api/ItemInfo;)J"))
    private long clientQuote(IEMCProxy proxy, ItemInfo item) { return Prices.of(player).value(item); }
}
