package dev.createemc.cannon;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.equipment.clipboard.ClipboardEntry;
import com.simibubi.create.content.schematics.cannon.MaterialChecklist;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.ItemUseType;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.yaskulsky.equivox.api.ItemInfo;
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
        append(rows, estimate, estimate.crafting() ? "base_materials" : "no_emc", 0);
        append(rows, estimate, estimate.crafting() ? "uncraftable" : "unlearned", 1);
        append(rows, estimate, "exact_variant", 2);
        if (estimate.plan() != null) {
            var plan = estimate.plan();
            plan.blocked().forEach((item, reason) -> rows.add(new Row(
                    item.createStack().getHoverName().copy().append(" · ").append(Component.translatable(reason.translation()))
                            .withStyle(ChatFormatting.DARK_RED))));
            if (plan.fuel().signum() > 0) rows.add(new Row(Component.translatable("create_emc.tech.fuel", plan.fuel().toString())));
            if (estimate.crafting()) for (ItemInfo item : estimate.missing().keySet()) {
                if (plan.blocked().containsKey(item)) continue;
                var tech = estimate.prices().missing(item);
                if (tech != null) rows.add(new Row(item.createStack().getHoverName().copy().append(" · ")
                        .append(Component.translatable("create_emc.tech.missing", tech.title()))));
            }
            sources(rows, plan.bought(), "direct");
            sources(rows, plan.made(), "made");
        }
        return rows;
    }

    private static void sources(List<Row> rows, Map<ItemInfo, Long> items, String key) {
        if (items.isEmpty()) return;
        rows.add(new Row(Component.translatable("create_emc.tech." + key).withStyle(ChatFormatting.DARK_AQUA)));
        items.forEach((item, count) -> rows.add(new Row(item.createStack().getHoverName(), item.createStack(), count)));
    }

    private static void append(List<Row> rows, CannonSupply.Estimate estimate, String heading, int category) {
        boolean first = true;
        for (var entry : estimate.missing().entrySet()) {
            ItemInfo item = entry.getKey();
            if (estimate.plan() != null && estimate.plan().blocked().containsKey(item)) continue;
            int actual = estimate.prices().value(item) == 0 ? 0 : estimate.prices().exchange(item) == 0 ? 2 : 1;
            if (actual != category) continue;
            if (first) {
                rows.add(new Row(Component.translatable("create_emc.checklist." + heading).withStyle(ChatFormatting.DARK_RED)));
                first = false;
            }
            ItemStack stack = item.createStack();
            rows.add(new Row(stack.getHoverName(), stack, entry.getValue()));
        }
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
