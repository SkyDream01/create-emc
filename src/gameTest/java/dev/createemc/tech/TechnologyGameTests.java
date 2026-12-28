package dev.createemc.tech;

import dev.createemc.CreateEmc;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(CreateEmc.ID)
@PrefixGameTestTemplate(false)
public final class TechnologyGameTests {
    @GameTest(template = "crate_test")
    public static void everyIndividualSkillCombinationSurvivesReload(GameTestHelper test) {
        var registry = test.getLevel().registryAccess();
        var data = TechnologyData.load(new CompoundTag(), registry);
        var skills = java.util.Arrays.stream(Tech.values()).filter(skill -> skill != Tech.ALL).toList();
        int combinations = 1 << skills.size();
        for (int mask = 0; mask < combinations; mask++) {
            var owner = new UUID(0, mask);
            for (var skill : skills) if ((mask & skill.bit()) != 0) data.unlock(owner, skill);
        }
        var copy = TechnologyData.load(data.save(new CompoundTag(), registry), registry);
        for (int mask = 0; mask < combinations; mask++) {
            test.assertValueEqual(copy.mask(new UUID(0, mask)), mask, "Restored technology mask " + mask);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void disabledProcessesAreNotSuggestedAsUnlocks(GameTestHelper test) {
        var level = test.getLevel();
        var owner = UUID.randomUUID();
        var sheet = moze_intel.projecte.api.ItemInfo.fromItem(com.simibubi.create.AllItems.IRON_SHEET.get());
        test.assertTrue(Prices.get(level, owner).missing(sheet) == Tech.PRESS, "Press unlocks a sheet");
        var enabled = Rules.enabled.get(Tech.PRESS);
        boolean previous = enabled.get();
        try {
            enabled.set(false);
            var data = TechnologyData.get(level);
            test.assertFalse(data.unlock(owner, Tech.PRESS), "Cannot learn a disabled skill");
            data.unlock(owner, Tech.ALL);
            var prices = Prices.get(level, owner);
            test.assertTrue((prices.mask & Tech.PRESS.bit()) == 0, "All book respects disabled processes");
            test.assertTrue(prices.missing(sheet) == null, "Do not suggest a disabled book in previews");
        } finally {
            enabled.set(previous);
        }
        test.succeed();
    }

    @GameTest(template = "crate_test")
    public static void disablingAllBookPreservesOnlySeparatelyLearnedSkills(GameTestHelper test) {
        var registries = test.getLevel().registryAccess();
        var data = TechnologyData.load(new CompoundTag(), registries);
        var owner = UUID.randomUUID();
        test.assertTrue(data.unlock(owner, Tech.CUT) && data.unlock(owner, Tech.ALL), "Learn cutting, then all");
        var enabled = Rules.enabled.get(Tech.ALL);
        boolean previous = enabled.get();
        try {
            enabled.set(false);
            test.assertValueEqual(data.mask(owner), Tech.CUT.bit(), "A disabled book must stop granting skills");
            test.assertTrue(data.unlock(owner, Tech.PRESS), "Learn a separate skill while all is disabled");
            var copy = TechnologyData.load(data.save(new CompoundTag(), registries), registries);
            test.assertValueEqual(copy.mask(owner), Tech.CUT.bit() | Tech.PRESS.bit(), "Persist independent progress");
            enabled.set(true);
            test.assertValueEqual(copy.mask(owner), Tech.enabled() | Tech.ALL.bit(), "Restore saved all-book progress");
        } finally {
            enabled.set(previous);
        }
        test.succeed();
    }
}
