package dev.createemc.mixin;

import dev.createemc.tech.*;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.gameObjs.container.slots.transmutation.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = moze_intel.projecte.impl.capability.KnowledgeImpl.class, remap = false)
public abstract class PruneMixin {
    @Shadow @Final private Player player;

    @Redirect(method = "pruneStaleKnowledge", at = @At(value = "INVOKE",
            target = "Lmoze_intel/projecte/api/proxy/IEMCProxy;hasValue(Lmoze_intel/projecte/api/ItemInfo;)Z"))
    private boolean keep(IEMCProxy proxy, ItemInfo item) {
        return proxy.hasValue(item) || player instanceof ServerPlayer sp && Prices.of(sp).value(item) > 0;
    }
}
