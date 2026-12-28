package dev.createemc.crate;

import dev.createemc.CreateEmc;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CreateEmc.ID)
@PrefixGameTestTemplate(false)
public final class CrateMenuGameTests {
    @GameTest(template = "crate_test")
    public static void ownerAndReachProtectGhostTarget(GameTestHelper test) {
        var pos = new BlockPos(2, 1, 2);
        test.setBlock(pos, CreateEmc.CRATE.get());
        CrateEntity crate = test.getBlockEntity(pos);
        var owner = test.makeMockPlayer(GameType.SURVIVAL);
        var other = test.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(crate.getBlockPos().getCenter());
        other.setPos(owner.position());
        crate.claim(owner);
        crate.claim(other);
        var menu = new CrateMenu(1, owner.getInventory(), crate);
        test.assertTrue(menu.stillValid(owner) && !menu.stillValid(other), "First claim wins");
        var sample = new ItemStack(Items.DIAMOND, 7);
        menu.setCarried(sample);
        menu.clicked(CrateEntity.TARGET, 0, ClickType.PICKUP, other);
        test.assertTrue(crate.target().isEmpty() && !menu.clickMenuButton(other, CrateMenu.BUY_ONE),
                "Reject other players' edits and purchases");
        menu.clicked(CrateEntity.TARGET, 0, ClickType.PICKUP, owner);
        test.assertTrue(crate.target().getCount() == 1 && menu.getCarried().getCount() == 7, "Copy one ghost sample");
        menu.clicked(CrateEntity.TARGET, 0, ClickType.QUICK_MOVE, owner);
        test.assertTrue(menu.quickMoveStack(owner, CrateEntity.TARGET).isEmpty()
                && owner.getInventory().countItem(Items.DIAMOND) == 0, "Cannot extract ghost items");
        owner.setPos(owner.position().add(100, 0, 0));
        menu.clicked(CrateEntity.TARGET, 1, ClickType.PICKUP, owner);
        test.assertTrue(!menu.stillValid(owner) && crate.target().is(Items.DIAMOND), "Out-of-reach edits rejected");
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void previewProtocolKeepsVariantsAndIgnoresLateReplies(GameTestHelper test) {
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var menu = new CrateMenu(7, player.getInventory());
        int previous = menu.beginPreview();
        int current = menu.beginPreview();
        var request = new SetTargetPayload(7, current, ResourceLocation.parse("minecraft:diamond"));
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

    @GameTest(template = "crate_test")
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
