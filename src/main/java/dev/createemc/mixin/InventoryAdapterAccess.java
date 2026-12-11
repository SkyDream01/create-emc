package dev.createemc.mixin;

import com.simibubi.create.foundation.item.ResourceHandlerItemAdapter;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ResourceHandlerItemAdapter.class, remap = false)
public interface InventoryAdapterAccess {
    @Accessor("handler")
    ResourceHandler<ItemResource> createEmc$getHandler();
}
