package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

/** What the distant land costs from 10,000 blocks up with columns of different sizes, up to one for a whole biome, and without any. */
final class HighTest {
	private static final LongArrayList FRAMES = new LongArrayList();

	static void run(ClientGameTestContext ctx) {
		LevelExtractionEvents.END_EXTRACTION.register(c -> FRAMES.add(System.nanoTime()));
		ctx.runOnClient(mc -> {
			Mine.use(mc);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			Config.INSTANCE.refine = false;
			Config.INSTANCE.auto = false;
			mc.options.renderDistance().set(8);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(260);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		ctx.getInput().resizeWindow(2560, 1440);
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set 3000", "tp @a 0 10000 0 30 50"}) sp.getServer().runCommand(c);
			ctx.waitTicks(100);
			float[] sizes = {6, 12, 200, 0, 3};
			for (int round = 0; round < 3; round++) {
				for (float size : sizes) {
					ctx.runOnClient(mc -> {
						Config.INSTANCE.enabled = size > 0;
						if (size > 0) Config.INSTANCE.pixels = size;
					});
					ctx.waitTicks(40);
					for (int i = 0; size > 0 && i < 300 && ctx.computeOnClient(mc -> SeedHorizon.lods() == null || SeedHorizon.lods().queued() > 0); i++) ctx.waitTicks(4);
					ctx.runOnClient(mc -> FRAMES.clear());
					ctx.waitTicks(100);
					String s = ctx.computeOnClient(mc -> {
						int n = FRAMES.size() - 1;
						var d = new double[n];
						for (int i = 0; i < n; i++) d[i] = (FRAMES.getLong(i + 1) - FRAMES.getLong(i)) / 1e6;
						java.util.Arrays.sort(d);
						return "median %.2f ms, 1%% worst %.2f ms, %,d quads, %d tiles".formatted(d[n / 2], d[(int) (n * .99)], size > 0 ? LodRenderer.quads : 0, size > 0 ? LodRenderer.drawn : 0);
					});
					System.out.println("LODTEST high round " + round + " columns of " + (size > 0 ? size + " pixels" : "none at all") + ": " + s);
					if (round == 0) ctx.takeScreenshot("lod-high-" + (int) size);
				}
			}
		}
	}
}
