package dev.createemc.mixin;

import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.cannon.MaterialChecklist;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import dev.createemc.cannon.CannonSupply;
import dev.createemc.cannon.EmcChecklist;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SchematicannonBlockEntity.class, remap = false)
public abstract class SchematicannonMixin {
    @Shadow public boolean hasCreativeCrate;
    @Shadow public MaterialChecklist checklist;
    @Shadow public SchematicannonBlockEntity.State state;
    @Shadow public String statusMsg;
    @Shadow public ItemStack missingItem;
    @Shadow public boolean sendUpdate;
    @Shadow protected abstract boolean grabItemsFromAttachedInventories(StackRequirement requirement, boolean simulate);

    @Unique private static final String GRAB = "Lcom/simibubi/create/content/schematics/cannon/SchematicannonBlockEntity;grabItemsFromAttachedInventories(Lcom/simibubi/create/content/schematics/requirement/ItemRequirement$StackRequirement;Z)Z";
    @Unique private ItemRequirement createEmc$requirement;
    @Unique private CannonSupply.Shot createEmc$shot;
    @Unique private boolean createEmc$planned;

    @Inject(method = "refillFuelIfPossible", at = @At("RETURN"))
    private void createEmc$refillFromCrate(CallbackInfo callback) {
        var cannon = (SchematicannonBlockEntity) (Object) this;
        // Let Create consume physical fuel first. Its refill also runs on idle cannons.
        if (hasCreativeCrate || cannon.remainingFuel > 0 || state == SchematicannonBlockEntity.State.STOPPED
                || !cannon.printer.isLoaded()) return;
        int shots = cannon.getShotsPerGunpowder();
        if (shots <= 0) return;
        for (var crate : CannonSupply.connected(cannon)) {
            if (!crate.exchangeGunpowder()) continue;
            cannon.remainingFuel += shots;
            if ("noGunpowder".equals(statusMsg)) {
                if (cannon.blocksPlaced > 0) state = SchematicannonBlockEntity.State.RUNNING;
                statusMsg = "ready";
            }
            sendUpdate = true;
            cannon.setChanged();
            return;
        }
    }

    @Inject(method = "tickPrinter", at = @At("HEAD"))
    private void createEmc$resetShot(CallbackInfo callback) {
        createEmc$shot = null;
        createEmc$planned = false;
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/schematics/SchematicPrinter;getCurrentRequirement()Lcom/simibubi/create/content/schematics/requirement/ItemRequirement;"))
    private ItemRequirement createEmc$captureRequirement(SchematicPrinter printer) {
        createEmc$requirement = printer.getCurrentRequirement();
        return createEmc$requirement;
    }

    @Redirect(method = "tickPrinter", at = @At(value = "INVOKE", target = GRAB), require = 2)
    private boolean createEmc$checkSupply(SchematicannonBlockEntity cannon, StackRequirement requirement, boolean simulate) {
        if (!createEmc$planned && !hasCreativeCrate) {
            createEmc$planned = true;
            var crates = CannonSupply.connected(cannon);
            if (!crates.isEmpty()) {
                createEmc$shot = CannonSupply.planShot(cannon, crates, createEmc$requirement.getRequiredItems());
            }
        }
        return createEmc$shot == null ? grabItemsFromAttachedInventories(requirement, simulate) : createEmc$shot.permits(requirement);
    }

    @Inject(method = "tickPrinter", at = @At(value = "INVOKE", target = GRAB, ordinal = 1), cancellable = true)
    private void createEmc$commitSupply(CallbackInfo callback) {
        if (createEmc$shot == null || createEmc$shot.commit()) return;
        state = SchematicannonBlockEntity.State.PAUSED;
        statusMsg = "missingBlock";
        missingItem = createEmc$requirement.getRequiredItems().getFirst().stack;
        sendUpdate = true;
        callback.cancel();
    }

    @Inject(method = "updateChecklist", at = @At("HEAD"))
    private void createEmc$captureChecklist(CallbackInfo callback) {
        checklist = new EmcChecklist((SchematicannonBlockEntity) (Object) this);
    }
}
