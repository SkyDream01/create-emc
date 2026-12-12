package dev.createemc.mixin;

import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.proxy.IEMCProxy;
import dev.createemc.tech.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = com.yaskulsky.equivox.impl.capability.KnowledgeImpl.class, remap = false)
public abstract class PruneMixin {
    @Shadow @Final private Player player;

    @Redirect(method = "pruneStaleKnowledge", at = @At(value = "INVOKE",
            target = "Lcom/yaskulsky/equivox/api/proxy/IEMCProxy;hasValue(Lcom/yaskulsky/equivox/api/ItemInfo;)Z"))
    private boolean keep(IEMCProxy proxy, ItemInfo item) {
        return proxy.hasValue(item) || player instanceof ServerPlayer sp && Prices.of(sp).value(item) > 0;
    }
}
