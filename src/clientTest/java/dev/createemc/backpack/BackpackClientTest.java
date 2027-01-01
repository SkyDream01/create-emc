package dev.createemc.backpack;

import static com.mojang.blaze3d.platform.InputConstants.*;

import com.mojang.logging.LogUtils;
import com.yaskulsky.equivox.api.ItemInfo;
import com.yaskulsky.equivox.api.capabilities.PECapabilities;
import com.yaskulsky.equivox.gameObjs.registries.PEDataComponentTypes;
import com.yaskulsky.equivox.gameObjs.registries.PEItems;
import dev.createemc.CreateEmc;
import dev.createemc.crate.CrateEntity;
import dev.createemc.crate.CrateScreen;
import dev.createemc.tech.Prices;
import dev.createemc.tech.Tech;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import net.createmod.catnip.api.client.gui.ScreenOpener;
import net.createmod.ponder.impl.client.gui.PonderUI;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.fml.i18n.FMLTranslations;
import net.neoforged.neoforge.client.gui.LoadingErrorScreen;

/** Only loaded by runClientTest -PbackpackClientTest=true. */
public final class BackpackClientTest {
    private static int stage;
    private static int exchange;
    private static int crateStep, buildStep;
    private static volatile net.minecraft.core.BlockPos pickPos;
    private static volatile net.minecraft.core.BlockPos cratePos;
    private static int presetStep;
    private static int lastExchange = -1;
    private static final AtomicInteger captures = new AtomicInteger();
    private static volatile Throwable captureFailure;
    private static long next;
    private static volatile ItemInfo two;

    private static void advance() {
        LogUtils.getLogger().info("Backpack client step {} passed", stage++);
        next = System.currentTimeMillis() + 400;
    }

    private static void capture(Minecraft game, String name) throws IOException {
        captures.incrementAndGet();
        Screenshot.takeScreenshot(game.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of(name + (game.getLanguageManager().getSelected().equals("en_us") ? "-en" : "") + ".png"));
            } catch (IOException error) {
                captureFailure = error;
            } finally {
                captures.decrementAndGet();
            }
        });
    }

    private static void click(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen, int x, int y, int button) {
        click(screen, x, y, button, 0);
    }

    private static void click(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen, int x, int y, int button, int modifiers) {
        x += screen.getLeftPos();
        y += screen.getTopPos();
        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(button, modifiers));
        screen.mouseClicked(event, false);
        screen.mouseReleased(event);
    }

    public static void frame(Minecraft game) throws IOException {
        if (captureFailure != null) throw new AssertionError("Screenshot failed", captureFailure);
        if (game.gui.overlay() != null || System.currentTimeMillis() < next) return;
        if (stage == 3 && lastExchange != exchange && game.gui.screen() instanceof BackpackScreen screen) {
            lastExchange = exchange;
            var menu = screen.getMenu();
            LogUtils.getLogger().info("Exchange step {} storage={} EMC={} first={} cargo={} cursor={} sequence={}",
                    exchange, menu.storageView, menu.balance, menu.getSlot(BackpackMenu.PLAYER).getItem(),
                    menu.cargo.getItem(0), menu.getCarried(), menu.sequence);
        }
        if (stage >= 2 && System.currentTimeMillis() > next + 30000)
            throw new AssertionError("Stalled at stage " + stage + " exchange step " + exchange + " crate step " + crateStep + " build step " + buildStep + " preset step " + presetStep);
        if (stage == 0 && game.gui.screen() instanceof LoadingErrorScreen warnings) {
            // Only the warnings-only screen offers this button. Never dismiss a loading failure.
            String proceed = FMLTranslations.parseMessage("fml.button.continue.launch");
            for (var child : warnings.children()) {
                if (child instanceof Button button && button.getMessage().getString().equals(proceed)) {
                    button.onPress(new MouseButtonInfo(MOUSE_BUTTON_LEFT, 0));
                    return;
                }
            }
            throw new AssertionError("Mod loading failed before the title screen");
        }
        if (stage == 0 && game.gui.screen() instanceof TitleScreen title) {
            String language = System.getProperty("create_emc.testLanguage", "zh_cn");
            if (!game.getLanguageManager().getSelected().equals(language)) {
                game.getLanguageManager().setSelected(language);
                game.reloadResourcePacks();
                return;
            }
            game.options.pauseOnLostFocus = false;
            game.options.tutorialStep = TutorialSteps.NONE;
            advance();
            game.execute(() -> game.createWorldOpenFlows().createFreshLevel("pack-" + System.currentTimeMillis(),
                    new LevelSettings("Pack Test", GameType.SURVIVAL, new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                            false, WorldDataConfiguration.DEFAULT), new WorldOptions(42L, false, false),
                    r -> r.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value()
                            .createWorldDimensions(), title));
            return;
        }
        var p = game.player;
        if (p == null || game.level == null || game.getSingleplayerServer() == null) return;
        if (stage == 1 && game.gui.screen() == null) {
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
        } else if (stage == 2 && p.getData(EnergyBackpack.LOOK) != 0 && game.gui.screen() == null) {
            if (game.options.getCameraType() != CameraType.THIRD_PERSON_BACK) {
                game.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                next = System.currentTimeMillis() + 500;
                return;
            }
            capture(game, "backpack-worn");
            game.options.setCameraType(CameraType.FIRST_PERSON);
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 3 && game.gui.screen() instanceof BackpackScreen screen && screen.getMenu().offers.size() >= 3) {
            var menu = screen.getMenu();
            var recycle = menu.getSlot(BackpackMenu.RECYCLE);
            var dirt = ItemInfo.fromItem(Items.DIRT);
            if (exchange == 0 && (!menu.offers.values().stream().anyMatch(o -> o.item().equals(dirt) && o.count().intValueExact() == 64)
                    || !menu.offers.values().stream().anyMatch(o -> o.item().equals(two) && o.count().intValueExact() == 32)))
                throw new AssertionError("Shared counts");
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            if (exchange == 0) {
                if (screen.hit(screen.getLeftPos() + 48, screen.getTopPos() + 48) != null)
                    throw new AssertionError("Unaffordable item is visible");
                capture(game, "backpack-exchange");
                int y = screen.getTopPos() + 48, x = screen.getLeftPos() + 12;
                if (!screen.hit(x, y).item().equals(dirt)) x += 18;
                click(screen, x - screen.getLeftPos(), y - screen.getTopPos(), MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 1) {
                if (menu.getCarried().getCount() != 64 || menu.balance.signum() != 0) return;
                click(screen, 80, 80, MOUSE_BUTTON_RIGHT);
                click(screen, recycle.x + 4, recycle.y + 4, MOUSE_BUTTON_RIGHT);
                exchange++;
                return;
            }
            if (exchange == 2) {
                if (menu.getCarried().getCount() != 63 || menu.balance.intValueExact() != 1) return;
                click(screen, recycle.x + 4, recycle.y + 4, MOUSE_BUTTON_LEFT);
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
                click(screen, book.x + 4, book.y + 4, MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 5) {
                if (!menu.getCarried().is(Tech.PRESS.book.get()) || book.hasItem() || menu.balance.intValueExact() != 64)
                    throw new AssertionError("Ordinary click must pick up the book");
                capture(game, "backpack-pickup");
                click(screen, book.x + 4, book.y + 4, MOUSE_BUTTON_LEFT);
                click(screen, first.x + 4, first.y + 4, MOUSE_BUTTON_RIGHT);
                if (menu.getCarried().getCount() != 3 || first.getItem().getCount() != 2)
                    throw new AssertionError("Ordinary right click must split the stack");
                click(screen, first.x + 4, first.y + 4, MOUSE_BUTTON_LEFT);
                click(screen, first.x + 4, first.y + 4, MOUSE_BUTTON_RIGHT, MOD_SHIFT);
                exchange++;
                return;
            }
            if (exchange == 6) {
                if (first.getItem().getCount() != 4 || menu.balance.intValueExact() != 65) return;
                if (!menu.cargo.isEmpty() || !menu.getCarried().isEmpty()) throw new AssertionError("Right-click sale");
                click(screen, 95, 12, MOUSE_BUTTON_LEFT);
                click(screen, first.x + 4, first.y + 4, MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 7) {
                if (first.hasItem() || menu.cargo.countItem(Items.DIRT) != 4) return;
                if (menu.balance.intValueExact() != 65 || menu.getSlot(BackpackMenu.RECYCLE).isActive())
                    throw new AssertionError("Storage click must never sell");
                var cargo = menu.getSlot(BackpackMenu.STORAGE);
                click(screen, cargo.x + 4, cargo.y + 4, MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 8) {
                if (first.getItem().getCount() != 4 || !menu.cargo.isEmpty()) return;
                if (menu.balance.intValueExact() != 65) throw new AssertionError("Storage withdrawal changed EMC");
                click(screen, 50, 12, MOUSE_BUTTON_LEFT);
                click(screen, first.x + 4, first.y + 4, MOUSE_BUTTON_LEFT, MOD_SHIFT);
                exchange++;
                return;
            }
            if (exchange == 9) {
                if (first.hasItem() || menu.balance.intValueExact() != 69) return;
                if (!menu.cargo.isEmpty() || !menu.getCarried().isEmpty() || !book.hasItem())
                    throw new AssertionError("Exchange click crossed into another slot");
                LogUtils.getLogger().info("Verified normal pickup, single sale, immediate tab switching, storage in/out and stack sale (64 -> 65 -> 65 -> 69)");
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
                click(screen, charger.x + 6, charger.y + 6, MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 11) {
                if (!charger.hasItem() || !menu.getCarried().isEmpty() || menu.balance.intValueExact() != 52) return;
                if (star.getStoredEmc(charger.getItem()) != capacity || !menu.cargo.isEmpty()
                        || menu.offers.values().stream().noneMatch(o -> o.item().equals(dirt) && o.count().intValueExact() == 52))
                    throw new AssertionError("Charger must debit only the accepted amount and refresh counts");
                capture(game, "backpack-charged");
                click(screen, 95, 12, MOUSE_BUTTON_LEFT);
                click(screen, charger.x + 6, charger.y + 6, MOUSE_BUTTON_LEFT);
                exchange++;
                return;
            }
            if (exchange == 12) {
                if (charger.hasItem() || !menu.getCarried().is(star)) return;
                if (star.getStoredEmc(menu.getCarried()) != capacity || menu.balance.intValueExact() != 52)
                    throw new AssertionError("Storage tab must return the charged star intact");
                click(screen, 50, 12, MOUSE_BUTTON_LEFT);
                click(screen, recycle.x + 4, recycle.y + 4, MOUSE_BUTTON_LEFT);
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
                    m.clicked(BackpackMenu.RECYCLE, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, m.owner);
                });
                exchange++;
                return;
            }
            if (menu.scanning || (Prices.client.mask & dev.createemc.tech.Tech.MECHANICAL.bit()) == 0 || menu.offers.values().stream().noneMatch(o -> o.item().equals(ItemInfo.fromItem(Items.OAK_PLANKS))
                    && o.detail().auto() && o.count().intValueExact() >= 4)) return;
            capture(game, "backpack-auto");
            advance();
            click(screen, 95, 12, MOUSE_BUTTON_LEFT);
        } else if (stage == 4 && game.gui.screen() instanceof BackpackScreen screen) {
            if (!screen.getMenu().getSlot(BackpackMenu.STORAGE).isActive()
                    || screen.hit(screen.getLeftPos() + 12, screen.getTopPos() + 48) != null)
                throw new AssertionError("Storage tab must disable exchange targets");
            capture(game, "backpack-storage");
            advance();
            click(screen, 150, 12, MOUSE_BUTTON_LEFT);
        } else if (stage == 5 && game.gui.screen() instanceof BackpackScreen screen) {
            if (buildStep == 0) {
                if (!screen.getMenu().buildView || screen.getMenu().getSlot(BackpackMenu.STORAGE).isActive()
                        || !p.getData(EnergyBackpack.BUILD).equals(Building.Settings.OFF))
                    throw new AssertionError("Building should start disabled with no storage slots");
                click(screen, 15, 49, MOUSE_BUTTON_LEFT);
                click(screen, 55, 49, MOUSE_BUTTON_LEFT);
                click(screen, 45, 69, MOUSE_BUTTON_LEFT);
                for (var child : screen.children())
                    if (child instanceof net.minecraft.client.gui.components.EditBox box && box.visible)
                        box.setValue(box.getX() - screen.getLeftPos() == 9 ? "1" : "32");
                buildStep++;
                next = System.currentTimeMillis() + 400;
                return;
            }
            if (buildStep == 1) {
                click(screen, 50, 125, MOUSE_BUTTON_LEFT);
                buildStep++;
                next = System.currentTimeMillis() + 400;
                return;
            }
            if (buildStep == 2) {
                if (!p.getData(EnergyBackpack.BUILD).equals(new Building.Settings(5, 1, Building.EXCHANGE, 32))) return;
                var menu = screen.getMenu();
                var server = game.getSingleplayerServer();
                var id = p.getUUID();
                if (presetStep == 0) {
                    capture(game, "backpack-build");
                    server.execute(() -> {
                        var m = (BackpackMenu)server.getPlayerList().getPlayer(id).containerMenu;
                        m.getSlot(BackpackMenu.PLAYER).set(m.cargo.removeItem(12, 1));
                    });
                    click(screen, 245, 177, MOUSE_BUTTON_LEFT);
                } else {
                    var q = menu.quote;
                    if (q == null || q.sequence() != menu.sequence) return;
                    if (presetStep == 1) {
                        if (!menu.getSlot(BackpackMenu.PLAYER).getItem().is(Items.DIRT)) return;
                        click(screen, 15, 162, MOUSE_BUTTON_LEFT);
                    } else if (presetStep == 2) {
                        if (q.rows().size() != 1 || q.rows().getFirst().have() != 64)
                            throw new AssertionError("Sample must include both inventory and pack");
                        for (var child : screen.children())
                            if (child instanceof net.minecraft.client.gui.components.EditBox box && box.visible) box.setValue("65");
                    } else if (presetStep == 3) {
                        click(screen, 80, 114, MOUSE_BUTTON_LEFT);
                    } else if (presetStep == 4) {
                        if (q.rows().getFirst().external() != 1) throw new AssertionError("Missing stock-only gap");
                        click(screen, 70, 136, MOUSE_BUTTON_LEFT);
                    } else if (presetStep == 5) {
                        if (q.rows().getFirst().available() != 1 || !q.cost().equals(BigInteger.ONE))
                            throw new AssertionError("Expected one dirt for one EMC");
                        capture(game, "backpack-presets");
                        click(screen, 240, 169, MOUSE_BUTTON_LEFT);
                    } else {
                        if (q.rows().getFirst().have() != 65 || q.cost().signum() != 0 || menu.balance.intValueExact() != 47) return;
                        LogUtils.getLogger().info("Verified preset 64 -> 65 with one personal EMC and unchanged refill budget");
                        click(screen, 50, 12, MOUSE_BUTTON_LEFT);
                    }
                }
                next = System.currentTimeMillis() + 450;
                if (presetStep++ < 6) return;
                buildStep++;
                next = System.currentTimeMillis() + 400;
                return;
            }
            if (screen.getMenu().getSlot(BackpackMenu.STORAGE).isActive()
                    || screen.hit(screen.getLeftPos() + 12, screen.getTopPos() + 48) == null)
                throw new AssertionError("Exchange tab must restore virtual targets");
            advance();
            var key = game.options.keyInventory.getKey();
            screen.keyPressed(new KeyEvent(key.getValue(), 0, 0));
        } else if (stage == 6 && game.gui.screen() == null && p.containerMenu == p.inventoryMenu) {
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            if (buildStep == 3) {
                server.execute(() -> {
                    var sp = server.getPlayerList().getPlayer(id);
                    pickPos = sp.blockPosition().west(2);
                    sp.level().setBlockAndUpdate(pickPos, net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
                });
                buildStep++;
                return;
            }
            if (buildStep == 4) {
                if (pickPos == null || !game.level.getBlockState(pickPos).is(net.minecraft.world.level.block.Blocks.DIRT)) return;
                p.connection.send(new net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket(pickPos, false));
                buildStep++;
                return;
            }
            if (buildStep == 5) {
                if (!p.getMainHandItem().is(Items.DIRT) || p.getMainHandItem().getCount() != 1) return;
                var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pickPos).add(0, .5, 0),
                        net.minecraft.core.Direction.UP, pickPos, false);
                game.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
                buildStep++;
                next = System.currentTimeMillis() + 500;
                return;
            }
            if (!p.getMainHandItem().is(Items.DIRT) || p.getMainHandItem().getCount() != 1
                    || !game.level.getBlockState(pickPos.above()).is(net.minecraft.world.level.block.Blocks.DIRT)
                    || p.getData(EnergyBackpack.BUILD).remaining() != 32) return;
            LogUtils.getLogger().info("Verified build settings, pick block and one-for-one refill");
            advance();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(id);
                var inv = sp.getInventory();
                inv.setItem(9, inv.removeItem(0, 1));
                EnergyBackpack.equip(sp, -1);
            });
        } else if (stage == 7 && p.getData(EnergyBackpack.LOOK) == 0 && game.gui.screen() == null) {
            if (!p.getData(EnergyBackpack.BUILD).equals(Building.Settings.OFF)) return;
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 8 && game.gui.screen() instanceof InventoryScreen) {
            advance();
            game.gui.screen().onClose();
        } else if (stage == 9 && crateStep == 0 && game.gui.screen() == null) {
            crateStep++;
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(id);
                cratePos = sp.blockPosition().east(2);
                sp.level().setBlockAndUpdate(cratePos, CreateEmc.CRATE.get().defaultBlockState());
                var box = (CrateEntity)sp.level().getBlockEntity(cratePos);
                box.claim(sp);
                box.setSupplyTarget(new ItemStack(Items.DIAMOND));
                box.setStockTarget(new ItemStack(Items.DIRT));
                dev.createemc.emc.Knowledge.learn(sp.level(), id, java.util.Set.of(ItemInfo.fromItem(Items.CRAFTING_TABLE)));
                box.insertEmc(100000, com.yaskulsky.equivox.api.capabilities.block_entity.IEmcStorage.EmcAction.EXECUTE);
                sp.openMenu(box);
            });
        } else if (stage == 9 && game.gui.screen() instanceof CrateScreen screen) {
            var menu = screen.getMenu();
            var supply = menu.getSlot(CrateEntity.SUPPLY);
            if (!(game.level.getBlockEntity(cratePos) instanceof CrateEntity box)) return;
            var stock = menu.getSlot(CrateEntity.STOCK).getItem();
            if (crateStep <= 5 && !stock.is(Items.DIRT)) return;
            if (crateStep == 1 && supply.getItem().is(Items.DIAMOND) && box.supplyTarget().is(Items.DIAMOND)) {
                capture(game, "crate-targets");
                click(screen, supply.x + 4, supply.y + 4, MOUSE_BUTTON_RIGHT);
                crateStep++;
            } else if (crateStep == 2 && !supply.hasItem() && box.supplyTarget().isEmpty()) {
                capture(game, "crate-cleared");
                click(screen, 32, 19, MOUSE_BUTTON_LEFT);
                crateStep++;
            } else if (crateStep == 5 && supply.getItem().is(Items.ENDER_PEARL) && box.supplyTarget().is(Items.ENDER_PEARL)) {
                click(screen, 32, 45, MOUSE_BUTTON_LEFT);
                crateStep++;
            } else if (crateStep == 8 && stock.is(Items.CRAFTING_TABLE) && supply.getItem().is(Items.ENDER_PEARL)
                    && box.supplyTarget().is(Items.ENDER_PEARL) && menu.getSlot(0).getItem().getCount() == 1) {
                capture(game, "crate-added");
                click(screen, 213, 45, MOUSE_BUTTON_LEFT);
                crateStep++;
            } else if (crateStep == 11 && menu.getSlot(0).getItem().getCount() == 32
                    && menu.status() == dev.createemc.crate.StockOrder.Status.SLEEPING) {
                capture(game, "crate-filled");
                click(screen, 274, 45, MOUSE_BUTTON_LEFT);
                crateStep++;
            } else if (crateStep == 12 && !menu.running()) {
                screen.onClose();
                crateStep++;
            }
        } else if (stage == 9 && (crateStep == 3 || crateStep == 6) && game.gui.screen() != null) {
            var screen = game.gui.screen();
            for (var child : screen.children()) {
                if (child instanceof net.minecraft.client.gui.components.EditBox search) {
                    search.setValue(crateStep == 3 ? "minecraft:ender_pearl" : "minecraft:crafting_table");
                    var event = new MouseButtonEvent(search.getX() + 24, search.getY() + 32, new MouseButtonInfo(MOUSE_BUTTON_LEFT, 0));
                    screen.mouseClicked(event, false);
                    screen.mouseReleased(event);
                    crateStep++;
                    next = System.currentTimeMillis() + 600;
                    break;
                }
            }
        } else if (stage == 9 && crateStep == 4 && game.gui.screen() != null) {
            capture(game, "crate-catalog");
            game.gui.popScreenLayer();
            crateStep++;
        } else if (stage == 9 && (crateStep == 7 || crateStep == 9 || crateStep == 10) && game.gui.screen() != null) {
            String key = crateStep == 9 ? "keep" : "submit";
            String label = net.minecraft.network.chat.Component.translatable("create_emc.crate." + key).getString();
            for (var child : game.gui.screen().children()) {
                if (child instanceof Button button && button.active && button.getMessage().getString().equals(label)) {
                    if (crateStep != 9) capture(game, crateStep == 7 ? "crate-stock" : "crate-maintain");
                    button.onPress(new MouseButtonInfo(MOUSE_BUTTON_LEFT, 0));
                    crateStep++;
                    next = System.currentTimeMillis() + 600;
                    break;
                }
            }
        } else if (stage == 9 && crateStep == 13 && game.gui.screen() == null && p.getMainHandItem().is(CreateEmc.BACKPACK.get())) {
            advance();
            game.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        } else if (stage == 10 && game.gui.screen() instanceof BackpackScreen screen) {
            if (!screen.getMenu().module() || screen.getMenu().cargo.countItem(Items.DIRT) != 63 || !p.getInventory().getItem(9).is(Items.DIRT))
                throw new AssertionError("Lost items when opening handheld bag");
            advance();
            screen.keyPressed(new KeyEvent(KEY_ESCAPE, 0, 0));
            var server = game.getSingleplayerServer();
            var id = p.getUUID();
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(id);
                sp.setGameMode(GameType.CREATIVE);
                EnergyBackpack.equip(sp, 0);
            });
        } else if (stage == 11 && p.isCreative() && game.gui.screen() == null && p.getData(EnergyBackpack.LOOK) != 0) {
            advance();
            KeyMapping.click(game.options.keyInventory.getKey());
        } else if (stage == 12 && game.gui.screen() instanceof CreativeModeInventoryScreen) {
            advance();
            game.gui.screen().onClose();
            var cells = BackpackNetwork.diagram();
            if (cells.size() != 25 || cells.stream().filter(stack -> !stack.isEmpty()).count() != 21
                    || !cells.get(12).is(PEItems.TRANSMUTATION_TABLET.get()) || !cells.get(17).is(CreateEmc.CRATE_ITEM.get()))
                throw new AssertionError("Missing or incorrect Ponder recipe sync");
            ScreenOpener.transitionTo(PonderUI.of(CreateEmc.BACKPACK.toStack()));
        } else if (stage == 13 && game.gui.screen() instanceof PonderUI ui) {
            if (ui.getActiveScene().getCurrentTime() < 52) return;
            capture(game, "backpack-ponder");
            if (ui.getActiveScene().getTotalTime() < 1300) throw new AssertionError("Incomplete Ponder scene");
            advance();
            ui.seekToTime(ui.getActiveScene().getTotalTime() - 90);
        } else if (stage == 14 && game.gui.screen() instanceof PonderUI ui) {
            if (ui.getActiveScene().getCurrentTime() < ui.getActiveScene().getTotalTime() - 90) return;
            capture(game, "backpack-lesson");
            advance();
        } else if (stage == 15 && captures.get() == 0) {
            Files.writeString(Path.of("smoke-result.txt"), "passed");
            game.stop();
        }
    }
}
