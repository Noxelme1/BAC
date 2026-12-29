package dev.seedhorizon.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/** How fast the game makes real chunks. Knows nothing of our mod, so it also runs without it. */
final class GenTest {
	static void run(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(2);
			mc.options.simulationDistance().set(5);
			mc.options.framerateLimit().set(30);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			sp.getServer().runCommand("gamemode spectator @a");
			ctx.waitTicks(Integer.getInteger("lodtest.wait", 600));
			for (int r = 0; r < 6; r++) {
				// 256 chunks far from everything, in other land each time.
				int cx = 2000 + r * 700, cz = -1500 + r * 400;
				long start = System.nanoTime();
				sp.getServer().runCommand("forceload add %d %d %d %d".formatted(cx * 16, cz * 16, cx * 16 + 255, cz * 16 + 255));
				int have = 0;
				while (have < 256 && System.nanoTime() - start < 120e9) {
					ctx.waitTick();
					have = sp.getServer().computeOnServer(s -> {
						int n = 0;
						for (int i = 0; i < 256; i++) if (s.overworld().getChunkSource().getChunkNow(cx + i % 16, cz + i / 16) != null) n++;
						return n;
					});
				}
				double sec = (System.nanoTime() - start) / 1e9;
				System.out.println("LODTEST gen round %d: %d chunks in %.2f s, %.0f a second".formatted(r, have, sec, have / sec));
				sp.getServer().runCommand("forceload remove all");
				ctx.waitTicks(60);
			}
		}
	}
}
