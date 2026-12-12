package dev.createemc.energy;

import com.simibubi.create.content.kinetics.KineticNetwork;
import java.math.BigInteger;
import java.util.*;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import static dev.createemc.energy.EnergyStore.*;

public final class NetworkSettlement {
    private static final Map<Level, List<RotaryEntity>> pending = new IdentityHashMap<>();

    static void schedule(RotaryEntity entity) {
        pending.computeIfAbsent(entity.getLevel(), key -> new ArrayList<>()).add(entity);
    }

    public static void finish(LevelTickEvent.Post event) {
        if (event.getLevel().isClientSide()) return;
        var devices = pending.remove(event.getLevel());
        if (devices == null) return;
        var networks = new HashSet<KineticNetwork>();
        for (var device : devices)
            if (!device.isRemoved() && device.hasNetwork()) networks.add(device.getOrCreateNetwork());
        networks.forEach(NetworkSettlement::settle);
    }

    // One endpoint may touch several members. Split its available EMC (or space)
    // once, using private connections before shared ones. Only commit actual work.
    private static final class Budget {
        long limit;
        final Map<Port, Long> portions = new LinkedHashMap<>();

        void commit(long amount, boolean deposit) {
            for (var entry : portions.entrySet()) {
                if (amount == 0) return;
                long part = Math.min(amount, entry.getValue());
                entry.getKey().apply(deposit ? part : -part);
                amount -= part;
            }
        }
    }

    private static void allocate(Map<RotaryEntity, Budget> budgets, boolean deposit) {
        var users = new LinkedHashMap<Port, List<RotaryEntity>>();
        for (var device : budgets.keySet()) {
            if (device.exports() != deposit || device.rating() == 0) continue;
            for (var port : device.store().ports(deposit))
                users.computeIfAbsent(port, key -> new ArrayList<>()).add(device);
        }
        var ports = new ArrayList<>(users.keySet());
        ports.sort(Comparator.comparingInt(port -> users.get(port).size()));
        for (var port : ports) {
            var group = users.get(port);
            long demand = 0;
            for (var device : group) demand += device.rating() - budgets.get(device).limit;
            long available = Math.min(demand, port.limit(deposit));
            for (var device : group) {
                if (available == 0) break;
                var budget = budgets.get(device);
                long needed = device.rating() - budget.limit;
                long part = share(available, needed, demand);
                budget.portions.put(port, part);
                budget.limit += part;
                demand -= needed;
                available -= part;
            }
        }
    }

    static void settle(KineticNetwork network) {
        // Create includes unloaded stress in its totals. Exclude the previous collector load
        // and count only live non-motor generators as harvestable capacity.
        double load = network.calculateStress();
        network.calculateCapacity();
        double supply = 0;
        for (var source : network.sources.keySet())
            if (!(source instanceof RotaryEntity)) supply += network.getActualCapacityOf(source);

        List<RotaryEntity> devices = new ArrayList<>();
        var budgets = new LinkedHashMap<RotaryEntity, Budget>();
        for (var member : network.members.keySet()) {
            if (!(member instanceof RotaryEntity device)) continue;
            devices.add(device);
            budgets.put(device, new Budget());
            if (!device.motor) load -= network.getActualStressOf(device);
        }
        allocate(budgets, false);
        allocate(budgets, true);
        long motors = 0, rated = 0, collectors = 0;
        for (var device : devices) {
            long limit = budgets.get(device).limit;
            if (device.motor) {
                if (device.isSource()) {
                    network.sources.put(device, device.capacityFor(limit));
                    motors += limit;
                    rated += device.rating();
                } else network.sources.remove(device);
            } else {
                collectors += limit;
            }
        }

        // 1000 internal units per SU. Allocate from remaining totals so rounding
        // cannot change the network's aggregate debit or credit.
        long gap = Math.round((Math.max(0, load) - supply) * 1000);
        boolean overload = gap > motors;
        long remaining = overload ? 0 : gap > 0 ? gap : Math.min(-gap, collectors);
        // Start with rated motor capacity. Assign the most energy-constrained motors
        // first so any unpaid share is redistributed among the remaining motors.
        long weight = gap > 0 ? rated : collectors;
        if (remaining > 0 && gap > 0 && motors < rated)
            devices.sort(Comparator.comparingDouble(d -> d.rating() == 0 ? 1 : (double) budgets.get(d).limit / d.rating()));
        for (var device : devices) {
            device.work = 0;
            if (remaining > 0 && device.motor == (gap > 0)) {
                long limit = device.motor ? device.rating() : budgets.get(device).limit;
                device.work = Math.min(budgets.get(device).limit, share(remaining, limit, weight));
                remaining -= device.work;
                weight -= limit;
            }
            if (!device.motor) network.members.put(device, device.calculateStressApplied());
        }
        network.updateNetwork();
        if (!devices.isEmpty() && devices.getFirst().isOverStressed()) {
            overload = true;
            for (var device : devices) {
                device.work = 0;
                if (!device.motor) network.members.put(device, device.calculateStressApplied());
            }
            network.updateNetwork();
        }
        for (var device : devices) {
            var energy = device.store();
            budgets.get(device).commit(device.work, device.exports());
            energy.status = overload ? Status.OVERLOAD : device.work > 0 ? Status.RUNNING
                    : energy.available(device.exports()) == 0 ? energy.blocked(device.exports())
                    : device.getTheoreticalSpeed() == 0 ? Status.STOPPED : Status.IDLE;
        }
    }

    private static long share(long amount, long limit, long total) {
        if (limit == total) return amount;
        if (amount <= Long.MAX_VALUE / total) return amount * limit / total;
        return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(limit)).divide(BigInteger.valueOf(total)).longValueExact();
    }
}
