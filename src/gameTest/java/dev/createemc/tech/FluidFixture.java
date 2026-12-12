package dev.createemc.tech;

import moze_intel.projecte.config.ProjectEConfig;

public final class FluidFixture {
    public static void run(Runnable test) {
        var ratio = ProjectEConfig.server.difficulty.covalenceLoss;
        double oldRatio = ratio.get();
        String oldPrices = Rules.fluids.get();
        try {
            Rules.fluids.set("minecraft:water=0,minecraft:lava=1000");
            ratio.set(0.9);
            test.run();
        } finally {
            Rules.fluids.set(oldPrices);
            ratio.set(oldRatio);
        }
    }
}
