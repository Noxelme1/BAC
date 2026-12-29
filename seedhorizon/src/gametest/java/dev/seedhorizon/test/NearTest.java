package dev.seedhorizon.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** Real chunks only, without touching any class of the mod, so that it also runs with the mod switched off. */
final class NearTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(10);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("8675309")).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			sp.getServer().runCommand("time set noon");
			sp.getServer().runCommand("tp @a 0 170 3000 0 40");
			ctx.waitTicks(160);
			ctx.takeScreenshot("lod-near");
		}
	}
}
