package dev.createemc.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BookViewScreen.class)
public abstract class ChecklistBookScreenMixin {
    @Shadow @Final protected static int TEXT_WIDTH;
    @Shadow @Final protected static int TEXT_HEIGHT;
    @Shadow private BookViewScreen.BookAccess bookAccess;

    // Lecterns use the no-arg constructor and keep the server's page numbers.
    @Inject(method = "<init>(Lnet/minecraft/client/gui/screens/inventory/BookViewScreen$BookAccess;)V", at = @At("RETURN"))
    private void createEmc$reflowChecklist(BookViewScreen.BookAccess access, CallbackInfo callback) {
        List<Component> storedPages = access.pages();
        if (storedPages.isEmpty() || storedPages.getFirst().getSiblings().isEmpty()
                || !(storedPages.getFirst().getSiblings().getFirst().getContents() instanceof TranslatableContents title)
                || !title.getKey().equals("create_emc.checklist.title")) return;

        List<Component> rows = new ArrayList<>();
        for (Component page : storedPages) {
            for (Component row : page.getSiblings()) {
                if (row.getSiblings().isEmpty() && row.getContents() instanceof PlainTextContents text
                        && (text.text().equals("\n") || text.text().equals("\n >>>"))) continue;
                rows.add(row);
            }
        }

        var splitter = Minecraft.getInstance().font.getSplitter();
        int pageLines = TEXT_HEIGHT / 9;
        List<Component> pages = new ArrayList<>();
        var page = Component.empty();
        int usedLines = 0;
        for (int i = 0; i < rows.size(); i++) {
            Component row = rows.get(i);
            if (createEmc$isSection(row) && i + 1 < rows.size()) {
                row = Component.empty().append(row).append("\n").append(rows.get(++i));
            }
            var lines = splitter.splitLines(row, TEXT_WIDTH, Style.EMPTY);
            if (usedLines > 0 && usedLines + lines.size() > pageLines) {
                pages.add(page);
                page = Component.empty();
                usedLines = 0;
            }
            for (var line : lines) {
                if (usedLines == pageLines) {
                    pages.add(page);
                    page = Component.empty();
                    usedLines = 0;
                }
                if (usedLines++ > 0) page.append("\n");
                var currentPage = page;
                line.visit((style, text) -> {
                    currentPage.append(Component.literal(text).setStyle(style));
                    return Optional.empty();
                }, Style.EMPTY);
            }
        }
        if (usedLines > 0) pages.add(page);
        bookAccess = new BookViewScreen.BookAccess(pages);
    }

    @Unique
    private static boolean createEmc$isSection(Component row) {
        if (!(row.getContents() instanceof TranslatableContents label)) return false;
        return switch (label.getKey()) {
            case "create_emc.checklist.base_materials", "create_emc.checklist.no_emc",
                    "create_emc.checklist.unlearned", "create_emc.checklist.uncraftable",
                    "create_emc.checklist.exact_variant", "create_emc.checklist.external", "create_emc.checklist.uses",
                    "create_emc.checklist.crate_stock", "create_emc.tech.direct", "create_emc.tech.made",
                    "create_emc.tech.missing", "create_emc.crate.module_missing", "create_emc.planner.external",
                    "create_emc.planner.exchange_blocked", "create_emc.planner.crafting_blocked",
                    "create_emc.planner.physical_only", "create_emc.planner.unsupported",
                    "create_emc.planner.cycle", "create_emc.planner.limit" -> true;
            default -> false;
        };
    }
}
