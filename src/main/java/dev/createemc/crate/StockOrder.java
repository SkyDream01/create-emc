package dev.createemc.crate;

import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.crafting.CraftingPlanner;
import dev.createemc.crafting.Shortage;
import dev.createemc.crafting.CraftingPlanner.State;
import java.util.Locale;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

public final class StockOrder {
    public enum Mode { IDLE, FIXED, MAINTAIN, LEGACY }
    enum Source { NONE, DIRECT, MADE, MIXED }
    public enum Status {
        IDLE, ACTIVE, SLEEPING, DONE, FULL, LOW_EMC, MODULE_MISSING, UNLEARNED, TECH_MISSING,
        NO_RECIPE, EXACT_VARIANT, WAITING, LIMIT, CYCLE,
        EXCHANGE_BLOCKED, CRAFTING_BLOCKED, PHYSICAL_ONLY, UNSUPPORTED;

        String key() { return name().toLowerCase(Locale.ROOT); }
    }
    final Mode mode;
    final int minimum;
    final int goal;
    private boolean requiresModule;
    private boolean filling;
    private int delivered;
    private Status status;
    private Status lastPause = Status.IDLE;
    private Source lastSource = Source.NONE;
    private long retryAt;
    private long diagnoseAt;
    private long waitingBalance;

    StockOrder() { this(Mode.IDLE, 0, 0, false); }

    StockOrder(Mode mode, int minimum, int goal, boolean requiresModule) {
        this.mode = mode;
        this.minimum = minimum;
        this.goal = goal;
        this.requiresModule = requiresModule;
        status = mode == Mode.IDLE ? Status.IDLE : Status.ACTIVE;
    }

    static boolean valid(ItemStack target, int minimum, int goal) {
        return !target.isEmpty() && minimum >= 0 && minimum <= goal && goal > 0
                && goal <= CrateEntity.STORAGE * Math.min(64, target.getMaxStackSize());
    }

    public int delivered() { return delivered; }
    public Status status() { return status; }
    Status lastPause() { return lastPause; }
    Source lastSource() { return lastSource; }
    boolean running() { return mode != Mode.IDLE && status != Status.DONE; }
    void wake() {
        retryAt = 0;
        diagnoseAt = 0;
    }

    void save(ValueOutput out) {
        out.putBoolean("Running", running());
        out.putString("StockMode", mode.name());
        if (mode == Mode.IDLE) return;
        out.putString("StockSource", lastSource.name());
        out.putString("StockPause", lastPause.name());
        out.putInt("StockMinimum", minimum);
        out.putInt("StockGoal", goal);
        out.putInt("StockDelivered", delivered);
        out.putBoolean("StockFilling", filling);
        out.putBoolean("StockModule", requiresModule);
    }

    static StockOrder load(ValueInput in, CrateEntity crate) {
        if (crate.stockTarget().isEmpty()) return new StockOrder();
        boolean running = in.getBooleanOr("Running", false);
        String mode = in.getStringOr("StockMode", "");
        if (mode.isEmpty() || mode.equals("LEGACY")) {
            // Only a valid pre-1.2 continuous job can enter legacy mode.
            return running && (crate.hasModule() || mode.equals("LEGACY"))
                    ? new StockOrder(Mode.LEGACY, 0, 0, true).history(in) : new StockOrder();
        }
        int minimum = in.getIntOr("StockMinimum", 0);
        int goal = in.getIntOr("StockGoal", 0);
        int delivered = in.getIntOr("StockDelivered", 0);
        Mode type = minimum == 0 ? Mode.FIXED : Mode.MAINTAIN;
        if (!type.name().equals(mode) || !valid(crate.stockTarget(), minimum, goal)
                || delivered < 0 || delivered > goal || running != (type == Mode.MAINTAIN || delivered < goal))
            return new StockOrder();
        var order = new StockOrder(type, minimum, goal, in.getBooleanOr("StockModule", true));
        order.delivered = delivered;
        order.filling = in.getBooleanOr("StockFilling", false);
        if (!running) order.status = Status.DONE;
        return order.history(in);
    }

    private StockOrder history(ValueInput in) {
        String source = in.getStringOr("StockSource", "");
        String pause = in.getStringOr("StockPause", "");
        for (var option : Source.values()) if (option.name().equals(source)) lastSource = option;
        for (var reason : Status.values()) if (reason.name().equals(pause)) lastPause = reason;
        return this;
    }

    void tick(CrateEntity crate, long now) {
        if (now < retryAt && (status != Status.LOW_EMC || crate.availableEmc() == waitingBalance)) return;
        int have = crate.stockCount();
        if (mode == Mode.MAINTAIN) {
            if (have >= goal || !filling && have >= minimum) {
                if (filling) crate.setChanged();
                filling = false;
                status = Status.SLEEPING;
                retryAt = now + 100;
                return;
            }
            if (!filling) {
                filling = true;
                crate.setChanged();
            }
        }
        if (crate.hasModule() && !requiresModule) {
            requiresModule = true;
            crate.setChanged();
        }
        int remaining = mode == Mode.MAINTAIN ? goal - have : goal - delivered;
        int request = mode == Mode.LEGACY ? 1 : Math.min(64, remaining);
        if (requiresModule && !crate.hasModule()) status = Status.MODULE_MISSING;
        else {
            var target = ItemInfo.fromStack(crate.stockTarget());
            var initial = crate.snapshot();
            var planner = crate.planner();
            planner.beginDelivery();
            State plan;
            if (mode == Mode.LEGACY) {
                plan = planner.craftOnce(initial, crate.stockTarget(), false, crate::canFit);
            } else {
                if (!crate.hasModule()) request = Math.min(request, crate.directCapacity(target));
                plan = planner.stock(initial, target, request, false, crate::canFit);
                // A partial batch may still be possible with the current ingredients.
                if (plan == null && request > 1 && crate.hasModule())
                    plan = planner.stock(initial, target, 1, false, crate::canFit);
            }
            if (plan != null && crate.commit(plan)) {
                lastSource = !plan.made().containsKey(target) ? Source.DIRECT
                        : plan.bought().containsKey(target) ? Source.MIXED : Source.MADE;
                int after = crate.stockCount();
                status = Status.ACTIVE;
                if (mode == Mode.FIXED) {
                    delivered = Math.min(goal, delivered + after - have);
                    if (delivered == goal) status = Status.DONE;
                } else if (mode == Mode.MAINTAIN && after >= goal) {
                    filling = false;
                    status = Status.SLEEPING;
                }
                retryAt = status == Status.SLEEPING ? now + 100 : 0;
                crate.setChanged();
                return;
            }
            // A detailed shortage forecast can explore far more branches than a real
            // attempt. Keep retrying delivery, but reuse the explanation on unchanged inputs.
            if (planner.noSpace()) status = Status.FULL;
            else if (now >= diagnoseAt || status == Status.LOW_EMC && crate.availableEmc() != waitingBalance) {
                status = diagnose(crate, crate.previewStock(1));
                diagnoseAt = now + 1200;
            }
        }
        if (status != lastPause) {
            lastPause = status;
            crate.setChanged();
        }
        if (status == Status.LOW_EMC) waitingBalance = crate.availableEmc();
        retryAt = now + 100;
    }

    static Status diagnose(CrateEntity crate, State plan) {
        if (plan == null) return Status.LIMIT;
        if (plan.blocked().containsValue(CraftingPlanner.Problem.LIMIT)) return Status.LIMIT;
        if (plan.blocked().containsValue(CraftingPlanner.Problem.SPACE)) return Status.FULL;
        if (plan.blocked().containsValue(CraftingPlanner.Problem.CYCLE)) return Status.CYCLE;
        if (!plan.missing().isEmpty()) {
            var item = plan.missing().keySet().iterator().next();
            return switch (Shortage.of(item, null, crate.prices(), crate.hasModule(), crate.learning())) {
                case TECH -> Status.TECH_MISSING;
                case MODULE, MODULE_OR_LEARN -> Status.MODULE_MISSING;
                case UNLEARNED -> Status.UNLEARNED;
                case VARIANT -> Status.EXACT_VARIANT;
                case EXCHANGE_BLOCKED -> Status.EXCHANGE_BLOCKED;
                case CRAFTING_BLOCKED -> Status.CRAFTING_BLOCKED;
                case PHYSICAL_ONLY -> Status.PHYSICAL_ONLY;
                case UNSUPPORTED -> Status.UNSUPPORTED;
                default -> item.equals(ItemInfo.fromStack(crate.stockTarget())) ? Status.NO_RECIPE : Status.WAITING;
            };
        }
        return plan.cost().compareTo(java.math.BigInteger.valueOf(crate.availableEmc())) > 0
                ? Status.LOW_EMC : Status.ACTIVE;
    }
}
