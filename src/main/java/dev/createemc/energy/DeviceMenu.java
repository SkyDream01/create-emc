package dev.createemc.energy;

import com.yaskulsky.equivox.gameObjs.items.KleinStar;
import dev.createemc.CreateEmc;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

public final class DeviceMenu extends AbstractContainerMenu {
    public enum Kind { TANK, MOTOR, COLLECTOR, HEATER }
    final Kind kind;
    private final Device device;
    private final SimpleContainerData data = new SimpleContainerData(12);
    private final Player viewer;
    private final int size;

    static Kind kind(Device device) {
        if (device instanceof HeaterEntity) return Kind.HEATER;
        return device instanceof TankEntity ? Kind.TANK : device.exports() ? Kind.COLLECTOR : Kind.MOTOR;
    }

    public DeviceMenu(int id, Inventory inventory, Kind kind) { this(id, inventory, kind, null); }
    DeviceMenu(int id, Inventory inventory, Device device) { this(id, inventory, kind(device), device); }

    private DeviceMenu(int id, Inventory inventory, Kind kind, Device device) {
        super(CreateEmc.DEVICE_MENU.get(), id);
        this.kind = kind;
        viewer = inventory.player;
        this.device = device;
        size = kind == Kind.TANK ? 2 : 1;
        var items = device == null ? new SimpleContainer(size) : device.store().slots;
        addSlot(new Slot(items, 0, 190, 31) {
            @Override public boolean mayPlace(ItemStack stack) {
                return stack.getItem() instanceof KleinStar;
            }
            @Override public int getMaxStackSize() { return 1; }
        });
        if (kind == Kind.TANK) addSlot(new Slot(items, 1, 89, 31) {
            private boolean allowed() { return device == null || ((TankEntity) device).mayChangeSample(); }
            @Override public boolean mayPlace(ItemStack stack) {
                return !TankEntity.sample(stack).isEmpty() && allowed();
            }
            @Override public boolean mayPickup(Player player) { return allowed(); }
            @Override public int getMaxStackSize() { return 1; }
            // Vanilla also calls setChanged on rejected clicks. Only actual slot
            // mutations may settle the tank, including hotbar swaps and shift-clicks.
            @Override public void set(ItemStack stack) {
                if (device instanceof TankEntity tank && !ItemStack.matches(getItem(), stack)
                        && !tank.settleBuffer()) return;
                super.set(stack);
            }
            @Override public ItemStack remove(int count) {
                if (count > 0 && hasItem() && device instanceof TankEntity tank && !tank.settleBuffer())
                    return ItemStack.EMPTY;
                return super.remove(count);
            }
            @Override public void onTake(Player player, ItemStack stack) {
                // quickMoveStack can mutate the existing stack in place.
                if (device instanceof TankEntity tank) tank.settleBuffer();
                super.onTake(player, stack);
            }
        });
        for (int i = 0; i < 27; i++)
            addSlot(new Slot(inventory, i + 9, 28 + i % 9 * 18, 107 + i / 9 * 18));
        for (int i = 0; i < 9; i++) addSlot(new Slot(inventory, i, 28 + i * 18, 165));
        update();
        addDataSlots(data);
    }

    private void put(int offset, long value) {
        for (int i = 0; i < 4; i++) data.set(offset + i, (int) (value >>> (16 * i)) & 65535);
    }

    private long read(int offset) {
        long value = 0;
        for (int i = 3; i >= 0; i--) value = (value << 16) | (data.get(offset + i) & 65535L);
        return value;
    }

    private void update() {
        if (device == null) return;
        put(0, device.store().starBalance());
        data.set(8, device.store().status.ordinal());
        data.set(9, device.exports() ? 1 : 0);
        if (device instanceof HeaterEntity heater) {
            put(4, heater.rate);
            data.set(10, heater.mode.ordinal());
            data.set(11, heater.unlocked(viewer.getUUID()) ? 1 : 0);
        } else if (device instanceof RotaryEntity rotary) {
            put(4, rotary.work);
            data.set(10, rotary.motor ? rotary.rpm() : Math.round(Math.abs(rotary.getTheoreticalSpeed())));
        } else if (device instanceof TankEntity tank) {
            var fluid = tank.displayFluid();
            put(4, fluid.getAmount());
            data.set(10, BuiltInRegistries.FLUID.getId(fluid.getFluid()));
        }
    }

    boolean canSuperheat() { return data.get(11) != 0; }
    double balance() { return (double) read(0) / EnergyStore.UNIT; }
    long work() { return read(4); }
    EnergyStore.Status status() { return EnergyStore.Status.values()[data.get(8)]; }
    boolean exporting() { return data.get(9) != 0; }
    int setting() { return kind == Kind.MOTOR ? (short) data.get(10) : data.get(10) & 65535; }

    @Override public void broadcastChanges() {
        update();
        super.broadcastChanges();
    }

    @Override public boolean stillValid(Player player) {
        if (device == null) return true;
        var entity = device.store().entity();
        return !entity.isRemoved() && player.level() == entity.getLevel()
                && player.isWithinBlockInteractionRange(entity.getBlockPos(), 4);
    }

    @Override public boolean clickMenuButton(Player player, int button) {
        if (!stillValid(player)) return false;
        if (device instanceof HeaterEntity heater) return heater.select(player.getUUID(), button);
        if (device instanceof TankEntity tank && button == 0) return tank.toggle();
        if (device instanceof RotaryEntity rotary && rotary.motor && button >= 1 && button <= 512) {
            rotary.speedSetting.setValue(button <= 256 ? button : 256 - button);
            return true;
        }
        return false;
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var original = stack.copy();
        if (index < size ? !moveItemStackTo(stack, size, slots.size(), true)
                : !moveItemStackTo(stack, 0, size, false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.set(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return original;
    }
}
