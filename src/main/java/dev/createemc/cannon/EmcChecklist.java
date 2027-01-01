package dev.createemc.cannon;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.equipment.clipboard.ClipboardEntry;
import com.simibubi.create.content.schematics.cannon.MaterialChecklist;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.yaskulsky.equivox.api.ItemInfo;
import dev.createemc.crafting.Shortage;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.WrittenBookContent;

public final class EmcChecklist extends MaterialChecklist {
    private static final int BOOK_LIMIT = 100;
    private final SchematicannonBlockEntity cannon;
    private final Map<Key, CannonSupply.Demand> demands = new LinkedHashMap<>();

    public EmcChecklist(SchematicannonBlockEntity cannon) { this.cannon = cannon; }

    @Override public void require(ItemRequirement requirement) {
        super.require(requirement);
        if (requirement.isInvalid() || requirement.isEmpty()) return;
        for (StackRequirement stack : requirement.getRequiredItems()) {
            if (stack.stack.isEmpty()) continue;
            Key key = new Key(ItemInfo.fromStack(stack.stack), stack.usage, stack.getClass());
            demands.compute(key, (ignored, previous) -> new CannonSupply.Demand(stack,
                    (previous == null ? 0 : previous.count()) + (stack.usage == ItemUseType.DAMAGE ? 1 : stack.stack.getCount())));
        }
    }

    @Override public ItemStack createWrittenBook() {
        ItemStack output = super.createWrittenBook();
        var content = output.get(DataComponents.WRITTEN_BOOK_CONTENT);
        List<Row> rows = rows();
        if (rows.isEmpty()) return output;
        List<Filterable<Component>> pages = new ArrayList<>();
        for (int from = 0; from < rows.size() && pages.size() < BOOK_LIMIT;) {
            int end = Math.min(from + MAX_ENTRIES_PER_PAGE, rows.size());
            // Keep the heading with the first material in its section.
            if (end < rows.size() && rows.get(end - 1).item().isEmpty() && !rows.get(end).item().isEmpty()) end--;
            var page = Component.empty();
            rows.subList(from, end).forEach(row -> page.append(row.bookText()).append("\n"));
            if (pages.size() + 1 < BOOK_LIMIT && end < rows.size()) {
                page.append(Component.literal("\n >>>").withStyle(ChatFormatting.BLUE));
            }
            pages.add(Filterable.passThrough(page));
            from = end;
        }
        output.set(DataComponents.WRITTEN_BOOK_CONTENT,
                new WrittenBookContent(content.title(), content.author(), content.generation(), pages, content.resolved()));
        return output;
    }

    @Override public ItemStack createWrittenClipboard() {
        ItemStack output = super.createWrittenClipboard();
        var content = output.get(AllDataComponents.CLIPBOARD_CONTENT);
        List<Row> rows = rows();
        if (rows.isEmpty()) return output;
        List<List<ClipboardEntry>> pages = new ArrayList<>();
        for (int from = 0; from < rows.size(); from += MAX_ENTRIES_PER_CLIPBOARD_PAGE) {
            List<ClipboardEntry> page = new ArrayList<>();
            for (Row row : rows.subList(from, Math.min(from + MAX_ENTRIES_PER_CLIPBOARD_PAGE, rows.size()))) {
                ClipboardEntry entry = new ClipboardEntry(false, row.clipboardText());
                if (!row.item.isEmpty()) entry.displayItem(row.item, 0);
                page.add(entry);
            }
            pages.add(page);
        }
        output.set(AllDataComponents.CLIPBOARD_CONTENT, content.setPages(pages));
        return output;
    }

    private List<Row> rows() {
        var crates = CannonSupply.connected(cannon);
        if (crates.isEmpty()) return List.of();
        cannon.findInventories();
        var estimate = CannonSupply.estimate(cannon, crates, List.copyOf(demands.values()));
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Component.translatable("create_emc.checklist.title").withStyle(ChatFormatting.DARK_AQUA)));
        rows.add(new Row(Component.translatable("create_emc.checklist.total", estimate.emc().toString())));
        if (blocksNotLoaded) rows.add(new Row(Component.translatable("create_emc.checklist.partial").withStyle(ChatFormatting.RED)));
        if (cannon.hasCreativeCrate) return rows;
        var plan = estimate.plan();
        var supplier = estimate.supplier();
        if (plan == null) {
            sources(rows, estimate.missing(), "planner.limit");
        } else {
            var groups = new LinkedHashMap<Component, Map<ItemInfo, Long>>();
            estimate.missing().forEach((item, count) -> {
                var reason = Shortage.of(item, plan.blocked().get(item), estimate.prices(), estimate.crafting(), supplier.learning());
                var heading = reason.text(estimate.prices(), item);
                groups.computeIfAbsent(heading, ignored -> new LinkedHashMap<>()).put(item, count);
            });
            groups.forEach((reason, items) -> sources(rows, items, reason.copy().withStyle(ChatFormatting.DARK_RED)));
            plan.blocked().forEach((item, problem) -> {
                if (!estimate.missing().containsKey(item)) rows.add(new Row(item.createStack().getHoverName().copy()
                        .append(" · ").append(Component.translatable(problem.translation())).withStyle(ChatFormatting.DARK_RED)));
            });
            if (estimate.emc().compareTo(BigInteger.valueOf(supplier.availableEmc())) > 0)
                rows.add(new Row(Component.translatable("create_emc.crate.low_emc").withStyle(ChatFormatting.DARK_RED)));
            if (plan.fuel().signum() > 0) rows.add(new Row(Component.translatable("create_emc.tech.fuel", plan.fuel().toString())));
            sources(rows, plan.bought(), "tech.direct");
            sources(rows, plan.made(), "tech.made");
        }
        sources(rows, estimate.physical().external(), "checklist.external");
        sources(rows, estimate.physical().stored(), "checklist.crate_stock");
        sources(rows, estimate.physical().uses(), "checklist.uses");
        rows.add(new Row(Component.translatable("create_emc.checklist.shots")));
        int shots = cannon.getShotsPerGunpowder();
        if (shots > 0) {
            rows.add(new Row(Component.translatable("create_emc.checklist.powder", shots)));
            var powder = ItemInfo.fromItem(Items.GUNPOWDER);
            for (var crate : crates) {
                long price = crate.prices().exchange(powder);
                if (price <= 0 || !crate.learning().test(powder)) continue;
                rows.add(new Row(Component.translatable("create_emc.checklist.powder_cost", price)));
                break;
            }
        }
        return rows;
    }

    private static void sources(List<Row> rows, Map<ItemInfo, Long> items, String key) {
        sources(rows, items, Component.translatable("create_emc." + key).withStyle(ChatFormatting.DARK_AQUA));
    }

    private static void sources(List<Row> rows, Map<ItemInfo, Long> items, Component heading) {
        if (items.isEmpty()) return;
        rows.add(new Row(heading));
        items.forEach((item, count) -> rows.add(new Row(item.createStack().getHoverName(), item.createStack(), count)));
    }

    private record Key(ItemInfo item, ItemUseType use, Class<?> matcher) {}
    private record Row(Component label, ItemStack item, long count) {
        Row(Component label) { this(label, ItemStack.EMPTY, 0); }

        Component bookText() {
            if (item.isEmpty()) return label;
            int stackSize = item.getMaxStackSize();
            return Component.empty()
                    .append(label.copy().withStyle(ChatFormatting.BLUE).withStyle(style -> style.withHoverEvent(hover())))
                    .append(Component.literal("\n x" + count).withStyle(ChatFormatting.BLACK))
                    .append(Component.literal(" | " + count / stackSize + "\u25A4 +" + count % stackSize)
                            .withStyle(ChatFormatting.GRAY));
        }

        MutableComponent clipboardText() {
            if (item.isEmpty()) return label.copy();
            return Component.translatable("create_emc.checklist.item", label, Long.toString(count))
                    .withStyle(style -> style.withHoverEvent(hover()));
        }

        private HoverEvent hover() {
            return new HoverEvent.ShowItem(ItemStackTemplate.fromNonEmptyStack(item));
        }
    }
}
