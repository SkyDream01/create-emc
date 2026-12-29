package dev.createemc.backpack;

import com.mojang.logging.LogUtils;
import dev.createemc.CreateEmc;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Tech;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.gameObjs.registries.PEDataComponentTypes;
import moze_intel.projecte.gameObjs.registries.PEItems;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Only loaded by runClientTest -PbackpackClientTest=true. */
public final class BackpackClientTest {
    private static int stage;
    private static int exchange;
    private static long next;
    private static volatile ItemInfo two;

    private static void advance() {
        LogUtils.getLogger().info("Backpack client step {} passed", stage++);
        next = System.currentTimeMillis() + 400;
    }

    private static void capture(Minecraft game, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(game.getMainRenderTarget())) {
            image.writeToFile(Path.of(name + ".png"));
        }
    }

    private static void click(BackpackScreen screen, int x, int y, int button) {
        x += screen.getGuiLeft();
        y += screen.getGuiTop();
        screen.mouseClicked(x, y, button);
        screen.mouseReleased(x, y, button);
    }

    public static void frame(Minecraft game) throws IOException {
        if (game.getOverlay() != null || System.currentTimeMillis() < next) return;
        if (stage >= 2 && System.currentTimeMillis() > next + 30000)
            throw new AssertionError("Stalled at stage " + stage + " exchange step " + exchange);
        if (stage == 0 && game.screen instanceof TitleScreen title) {
            if (!game.getLanguageManager().getSelected().equals("zh_cn")) {
                game.getLanguageManager().setSelected("zh_cn");
                game.reloadResourcePacks();
                return;
            }
            advance();
            game.tell(() -> game.createWorldOpenFlows().createFreshLevel("pack-" + System.currentTimeMillis(),
                    new LevelSettings("Pack Test", GameType.SURVIVAL, false, Difficulty.PEACEFUL,
                            false, new GameRules(), WorldDataConfiguration.DEFAULT), new WorldOptions(42L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value()
                            .createWorldDimensions(), title));
            return;
        }
        var p = game.player;
        if (p == null || game.level == null || game.getSingleplayerServer() == null) return;
        if (stage == 1 && game.screen == null) {
            advance();
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(id);
                sp.getInventory().setItem(0, CreateEmc.BACKPACK.toStack());
                var provider = sp.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
                var prices = Prices.of(sp);
                two = BuiltInRegistries.ITEM.stream().map(ItemInfo::fromItem).filter(i -> prices.exchange(i) == 2)
                        .findFirst().orElseThrow();
                provider.addKnowledge(two);
                provider.addKnowledge(new ItemStack(Items.DIRT));
                provider.addKnowledge(new ItemStack(Items.DIAMOND));
                provider.setEmc(BigInteger.valueOf(64));
                provider.sync(sp);
                EnergyBackpack.equip(sp, 0);
            });
        } else if (stage == 2 && p.getData(EnergyBackpack.LOOK) != 0 && game.screen == null) {
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 3 && game.screen instanceof BackpackScreen screen && screen.getMenu().offers.size() >= 3) {
            var menu = screen.getMenu();
            var dirt = ItemInfo.fromItem(Items.DIRT);
            if (exchange == 0 && (!menu.offers.values().stream().anyMatch(o -> o.item().equals(dirt) && o.count().intValueExact() == 64)
                    || !menu.offers.values().stream().anyMatch(o -> o.item().equals(two) && o.count().intValueExact() == 32)))
                throw new AssertionError("Shared counts");
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            if (exchange == 0) {
                if (screen.hit(screen.getGuiLeft() + 48, screen.getGuiTop() + 48) != null)
                    throw new AssertionError("Unaffordable item is visible");
                capture(game, "backpack-exchange");
                int y = screen.getGuiTop() + 48, x = screen.getGuiLeft() + 12;
                if (!screen.hit(x, y).item().equals(dirt)) x += 18;
                screen.mouseClicked(x, y, 0);
                screen.mouseReleased(x, y, 0);
                exchange++;
                return;
            }
            if (exchange == 1) {
                if (menu.getCarried().getCount() != 64 || menu.balance.signum() != 0) return;
                screen.mouseClicked(screen.getGuiLeft() + 80, screen.getGuiTop() + 80, 1);
                screen.mouseReleased(screen.getGuiLeft() + 80, screen.getGuiTop() + 80, 1);
                exchange++;
                return;
            }
            if (exchange == 2) {
                if (menu.getCarried().getCount() != 63 || menu.balance.intValueExact() != 1) return;
                screen.mouseClicked(screen.getGuiLeft() + 80, screen.getGuiTop() + 80, 0);
                screen.mouseReleased(screen.getGuiLeft() + 80, screen.getGuiTop() + 80, 0);
                exchange++;
                return;
            }
            if (exchange == 3) {
                if (!menu.getCarried().isEmpty() || menu.balance.intValueExact() != 64) return;
                LogUtils.getLogger().info("Exchange withdrawal, single and stack deposits verified");
                server.execute(() -> {
                    var m = (BackpackMenu)server.getPlayerList().getPlayer(id).containerMenu;
                    m.getSlot(BackpackMenu.PLAYER).set(new ItemStack(Items.DIRT, 5));
                    m.getSlot(BackpackMenu.HOTBAR + 1).set(Tech.PRESS.book.toStack());
                });
                exchange++;
                return;
            }
            var first = menu.getSlot(BackpackMenu.PLAYER);
            var book = menu.getSlot(BackpackMenu.HOTBAR + 1);
            if (exchange == 4) {
                if (!first.hasItem() || !book.hasItem()) return;
                click(screen, book.x + 4, book.y + 4, 0);
                exchange++;
                return;
            }
            if (exchange == 5) {
                if (menu.notice == null) return;
                if (!menu.notice.equals(EnergyBackpack.label("no_value")) || !book.getItem().is(Tech.PRESS.book.get())
                        || !menu.cargo.isEmpty() || menu.balance.intValueExact() != 64)
                    throw new AssertionError("Invalid sale must show a notice and keep the item");
                capture(game, "backpack-no-value");
                click(screen, first.x + 4, first.y + 4, 1);
                exchange++;
                return;
            }
            if (exchange == 6) {
                if (first.getItem().getCount() != 4 || menu.balance.intValueExact() != 65) return;
                if (!menu.cargo.isEmpty() || !menu.getCarried().isEmpty()) throw new AssertionError("Right-click sale");
                click(screen, 139, 12, 0);
                click(screen, first.x + 4, first.y + 4, 0);
                exchange++;
                return;
            }
            if (exchange == 7) {
                if (first.hasItem() || menu.cargo.countItem(Items.DIRT) != 4) return;
                if (menu.balance.intValueExact() != 65 || menu.getSlot(BackpackMenu.RECYCLE).isActive())
                    throw new AssertionError("Storage click must never sell");
                var cargo = menu.getSlot(BackpackMenu.STORAGE);
                click(screen, cargo.x + 4, cargo.y + 4, 0);
                exchange++;
                return;
            }
            if (exchange == 8) {
                if (first.getItem().getCount() != 4 || !menu.cargo.isEmpty()) return;
                if (menu.balance.intValueExact() != 65) throw new AssertionError("Storage withdrawal changed EMC");
                click(screen, 50, 12, 0);
                click(screen, first.x + 4, first.y + 4, 0);
                exchange++;
                return;
            }
            if (exchange == 9) {
                if (first.hasItem() || menu.balance.intValueExact() != 69) return;
                if (!menu.cargo.isEmpty() || !menu.getCarried().isEmpty() || !book.hasItem())
                    throw new AssertionError("Exchange click crossed into another slot");
                LogUtils.getLogger().info("Verified rejected sale, single sale, immediate tab switching, storage in/out and stack sale (64 -> 65 -> 65 -> 69)");
                server.execute(() -> {
                    var m = (BackpackMenu)server.getPlayerList().getPlayer(id).containerMenu;
                    var star = PEItems.KLEIN_STAR_EIN.asStack();
                    star.set(PEDataComponentTypes.STORED_EMC.get(), PEItems.KLEIN_STAR_EIN.get().getMaximumEmc(star) - 17);
                    m.setCarried(star);
                });
                exchange++;
                return;
            }
            var charger = menu.getSlot(BackpackMenu.CHARGER);
            var star = PEItems.KLEIN_STAR_EIN.get();
            long capacity = star.getMaximumEmc(star.getDefaultInstance());
            if (exchange == 10) {
                if (!menu.getCarried().is(star)) return;
                click(screen, charger.x + 6, charger.y + 6, 0);
                exchange++;
                return;
            }
            if (exchange == 11) {
                if (!charger.hasItem() || !menu.getCarried().isEmpty() || menu.balance.intValueExact() != 52) return;
                if (star.getStoredEmc(charger.getItem()) != capacity || !menu.cargo.isEmpty()
                        || menu.offers.values().stream().noneMatch(o -> o.item().equals(dirt) && o.count().intValueExact() == 52))
                    throw new AssertionError("Charger must debit only the accepted amount and refresh counts");
                capture(game, "backpack-charged");
                click(screen, 139, 12, 0);
                click(screen, charger.x + 6, charger.y + 6, 0);
                exchange++;
                return;
            }
            if (exchange == 12) {
                if (charger.hasItem() || !menu.getCarried().is(star)) return;
                if (star.getStoredEmc(menu.getCarried()) != capacity || menu.balance.intValueExact() != 52)
                    throw new AssertionError("Storage tab must return the charged star intact");
                click(screen, 50, 12, 0);
                click(screen, 80, 80, 0);
                exchange++;
                return;
            }
            if (exchange == 13) {
                long expected = 52 + Prices.client.sell(star.getDefaultInstance()) + capacity;
                if (!menu.getCarried().isEmpty() || menu.balance.longValueExact() != expected) return;
                LogUtils.getLogger().info("Klein Star charged for 17 EMC, removed in Storage and sold in Exchange for {} EMC", expected - 52);
                capture(game, "backpack-star-sale");
                server.execute(() -> {
                    var sp = server.getPlayerList().getPlayer(id);
                    var m = (BackpackMenu)sp.containerMenu;
                    m.getSlot(BackpackMenu.HOTBAR + 1).set(ItemStack.EMPTY);
                    sp.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY).setEmc(BigInteger.valueOf(64));
                    m.setCarried(new ItemStack(Items.DIRT, 48));
                    m.order(sp, dirt, BackpackMenu.CURSOR, false);
                });
                exchange++;
                return;
            }
            if (exchange == 14) {
                if (menu.getCarried().getCount() != 64 || !menu.balance.equals(BigInteger.valueOf(48))) return;
                if (!menu.offers.values().stream().anyMatch(o -> o.item().equals(dirt) && o.count().intValueExact() == 48)
                        || !menu.offers.values().stream().anyMatch(o -> o.item().equals(two) && o.count().intValueExact() == 24))
                    throw new AssertionError("Stale shared counts");
                capture(game, "backpack-spent");
                LogUtils.getLogger().info("Validated 64/32 -> 48/24 after a 16-item transaction");
                server.execute(() -> {
                    var m = (BackpackMenu)server.getPlayerList().getPlayer(id).containerMenu;
                    m.cargo.setItem(27, CreateEmc.MODULE.toStack());
                    m.cargo.setItem(0, new ItemStack(Items.OAK_LOG));
                    m.cargo.setItem(12, m.getCarried());
                    m.setCarried(dev.createemc.tech.Tech.MECHANICAL.book.toStack());
                    m.clicked(BackpackMenu.RECYCLE, 0, net.minecraft.world.inventory.ClickType.PICKUP, m.owner);
                });
                exchange++;
                return;
            }
            if (menu.scanning || (Prices.client.mask & dev.createemc.tech.Tech.MECHANICAL.bit()) == 0 || menu.offers.values().stream().noneMatch(o -> o.item().equals(ItemInfo.fromItem(Items.OAK_PLANKS))
                    && o.detail().auto() && o.count().intValueExact() >= 4)) return;
            capture(game, "backpack-auto");
            advance();
            click(screen, 139, 12, 0);
        } else if (stage == 4 && game.screen instanceof BackpackScreen screen) {
            if (!screen.getMenu().getSlot(BackpackMenu.STORAGE).isActive()
                    || screen.hit(screen.getGuiLeft() + 12, screen.getGuiTop() + 48) != null)
                throw new AssertionError("Storage tab must disable exchange targets");
            capture(game, "backpack-storage");
            advance();
            click(screen, 50, 12, 0);
        } else if (stage == 5 && game.screen instanceof BackpackScreen screen) {
            if (screen.getMenu().getSlot(BackpackMenu.STORAGE).isActive()
                    || screen.hit(screen.getGuiLeft() + 12, screen.getGuiTop() + 48) == null)
                throw new AssertionError("Exchange tab must restore virtual targets");
            advance();
            var key = game.options.keyInventory.getKey();
            screen.keyPressed(key.getValue(), 0, 0);
        } else if (stage == 6 && game.screen == null && p.containerMenu == p.inventoryMenu) {
            advance();
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            server.execute(() -> EnergyBackpack.equip(server.getPlayerList().getPlayer(id), -1));
        } else if (stage == 7 && p.getData(EnergyBackpack.LOOK) == 0 && game.screen == null) {
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 8 && game.screen instanceof InventoryScreen) {
            advance();
            game.screen.onClose();
        } else if (stage == 9 && game.screen == null && p.getMainHandItem().is(CreateEmc.BACKPACK.get())) {
            advance();
            game.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        } else if (stage == 10 && game.screen instanceof BackpackScreen screen) {
            if (!screen.getMenu().module() || screen.getMenu().cargo.countItem(Items.DIRT) != 64)
                throw new AssertionError("Lost items when opening handheld bag");
            advance();
            screen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE, 0, 0);
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(id);
                sp.setGameMode(GameType.CREATIVE);
                EnergyBackpack.equip(sp, 0);
            });
        } else if (stage == 11 && p.isCreative() && game.screen == null && p.getData(EnergyBackpack.LOOK) != 0) {
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 12 && game.screen instanceof CreativeModeInventoryScreen) {
            advance();
            game.screen.onClose();
            game.setScreen(PonderUI.of(CreateEmc.BACKPACK.toStack()));
        } else if (stage == 13 && game.screen instanceof PonderUI ui) {
            if (ui.getActiveScene().getCurrentTime() < 52) return;
            capture(game, "backpack-ponder");
            if (ui.getActiveScene().getTotalTime() < 800) throw new AssertionError("Incomplete Ponder scene");
            advance();
            ui.seekToTime(820);
        } else if (stage == 14 && game.screen instanceof PonderUI ui) {
            if (ui.getActiveScene().getCurrentTime() < 820) return;
            capture(game, "backpack-lesson");
            advance();
            Files.writeString(Path.of("smoke-result.txt"), "passed");
            game.stop();
        }
    }
}
