package dev.createemc.crate;

import dev.createemc.CreateEmc;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

public final class CrateMenuGameTests {
    public static void stockTick(CrateEntity crate) {
        if (crate.running()) crate.order().tick(crate, crate.getLevel().getGameTime());
    }

    public static void stockOrderProtocol(GameTestHelper test) {
        var pos = new BlockPos(2, 1, 2);
        test.setBlock(pos, CreateEmc.CRATE.get());
        var crate = test.getBlockEntity(pos, CrateEntity.class);
        var owner = net.neoforged.neoforge.common.util.FakePlayerFactory.get(test.getLevel(),
                new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "Stock"));
        owner.setPos(net.minecraft.world.phys.Vec3.atCenterOf(crate.getBlockPos()));
        crate.claim(owner);
        crate.setStockTarget(new ItemStack(Items.STONE));
        var menu = new CrateMenu(7, owner.getInventory(), crate);
        var preview = new StockPayload(7, 1, 16, 32, false);
        var submit = new StockPayload(7, 1, 16, 32, true);
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), test.getLevel().registryAccess());
        try {
            StockPayload.CODEC.encode(buf, preview);
            menu.stock(owner, StockPayload.CODEC.decode(buf));
        } finally {
            buf.release();
        }
        menu.stock(owner, new StockPayload(7, 1, 16, 33, true));
        menu.stock(owner, new StockPayload(8, 1, 16, 32, true));
        test.assertFalse(crate.running(), "No mismatched amount or menu");
        menu.stock(owner, submit);
        test.assertTrue(crate.running() && crate.order().minimum == 16 && crate.order().goal == 32, "Accept once");
        menu.clickMenuButton(owner, CrateMenu.CANCEL);
        menu.stock(owner, submit);
        test.assertFalse(crate.running() || crate.startOrder(-1, 10) || crate.startOrder(11, 10)
                || crate.startOrder(0, Integer.MAX_VALUE) || crate.startOrder(0, 0), "Reject replay and malformed orders");
        test.succeed();
    }

    public static void ownerAndReachProtectGhostTarget(GameTestHelper test) {
        var pos = new BlockPos(2, 1, 2);
        test.setBlock(pos, CreateEmc.CRATE.get());
        var crate = test.getBlockEntity(pos, CrateEntity.class);
        var owner = test.makeMockPlayer(GameType.SURVIVAL);
        var other = test.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(net.minecraft.world.phys.Vec3.atCenterOf(crate.getBlockPos()));
        other.setPos(owner.position());
        crate.claim(owner);
        crate.claim(other);
        var menu = new CrateMenu(1, owner.getInventory(), crate);
        test.assertTrue(menu.stillValid(owner) && !menu.stillValid(other), "First claim wins");
        var sample = new ItemStack(Items.DIAMOND, 7);
        menu.setCarried(sample);
        menu.clicked(CrateEntity.SUPPLY, 0, ContainerInput.PICKUP, other);
        test.assertTrue(crate.supplyTarget().isEmpty(), "Only owner can edit supply");
        menu.clicked(CrateEntity.STOCK, 0, ContainerInput.PICKUP, other);
        test.assertTrue(crate.stockTarget().isEmpty() && !menu.clickMenuButton(other, CrateMenu.CANCEL),
                "Reject other players' edits and purchases");
        menu.clicked(CrateEntity.STOCK, 0, ContainerInput.PICKUP, owner);
        test.assertTrue(crate.stockTarget().getCount() == 1 && menu.getCarried().getCount() == 7, "Copy one ghost sample");
        menu.clicked(CrateEntity.STOCK, 0, ContainerInput.QUICK_MOVE, owner);
        test.assertTrue(menu.quickMoveStack(owner, CrateEntity.STOCK).isEmpty()
                && owner.getInventory().countItem(Items.DIAMOND) == 0, "Cannot extract ghost items");
        menu.clicked(CrateEntity.SUPPLY, 0, ContainerInput.PICKUP, owner);
        test.assertTrue(menu.quickMoveStack(owner, CrateEntity.SUPPLY).isEmpty()
                && crate.supplyTarget().getCount() == 1 && menu.getCarried().getCount() == 7, "Supply is a ghost too");
        owner.setPos(owner.position().add(100, 0, 0));
        menu.clicked(CrateEntity.SUPPLY, 1, ContainerInput.PICKUP, owner);
        test.assertTrue(crate.supplyTarget().is(Items.DIAMOND), "Reject remote supply edits");
        menu.clicked(CrateEntity.STOCK, 1, ContainerInput.PICKUP, owner);
        test.assertTrue(!menu.stillValid(owner) && crate.stockTarget().is(Items.DIAMOND), "Out-of-reach edits rejected");
        test.succeed();
    }

    public static void previewProtocolKeepsVariantsAndIgnoresLateReplies(GameTestHelper test) {
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var menu = new CrateMenu(7, player.getInventory());
        int previous = menu.beginPreview();
        int current = menu.beginPreview();
        var request = new SetTargetPayload(7, current, true, Identifier.parse("minecraft:diamond"));
        var material = new ItemStack(Items.DIAMOND);
        material.set(DataComponents.CUSTOM_NAME, Component.literal("样品"));
        var reply = new CraftingPreviewPayload(7, current, Component.literal("材料"),
                List.of(new CraftingPreviewPayload.Material(material, 1L << 40, Component.literal("库存"))));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), test.getLevel().registryAccess());
        try {
            SetTargetPayload.CODEC.encode(buf, request);
            CraftingPreviewPayload.CODEC.encode(buf, reply);
            test.assertValueEqual(SetTargetPayload.CODEC.decode(buf), request, "Request round trip");
            menu.receivePreview(CraftingPreviewPayload.CODEC.decode(buf));
            test.assertFalse(buf.isReadable(), "Consume both payloads completely");
        } finally {
            buf.release();
        }
        menu.receivePreview(new CraftingPreviewPayload(7, previous, Component.empty(), List.of()));
        var result = menu.preview();
        test.assertTrue(result != null && result.selection() == current && result.containerId() == 7, "Ignore late reply");
        var row = result.materials().getFirst();
        test.assertTrue(ItemStack.matches(row.item(), material) && row.count() == 1L << 40, "Preserve components and long counts");
        menu.beginPreview();
        test.assertTrue(menu.preview() == null, "Never display the old preview for a new target");
        test.succeed();
    }

    public static void signedDataSlotsReassembleTheFullBalance(GameTestHelper test) {
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var menu = new CrateMenu(2, player.getInventory());
        for (long value : new long[]{Long.MAX_VALUE, 0x1234_8000_ffff_0001L, 0L}) {
            for (int i = 0; i < 4; i++) menu.setData(i, (short) (value >>> (16 * i)));
            test.assertValueEqual(menu.availableEmc(), value, "Reassemble signed 16-bit words");
        }
        test.succeed();
    }
}
