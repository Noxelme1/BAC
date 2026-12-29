package dev.seedhorizon;

import net.minecraft.client.Minecraft;

/**
 * Java translates code that runs often into much faster code, but only after it has run for a while. The first seconds in
 * a world would be half as fast because of that. So the land of a world nobody will see is worked out while the main menu
 * is open, on few threads that give way to everything else, and is thrown away.
 */
final class Warmup {
	private Warmup() {}

	/** Computing time to spend, enough to get everything translated. */
	private static final long ENOUGH = 12_000_000_000L;
	private static boolean started;
	private static volatile boolean stop;

	/** Every frame while no world is open. */
	static void frame(Minecraft mc) {
		if (started || !Config.INSTANCE.enabled || mc.gui.overlay() != null) return;
		started = true;
		Looks.ensure();
		int n = Math.clamp(Config.INSTANCE.workers() / 2, 1, 4);
		Rules.usual().thenAcceptAsync(registries -> {
			if (stop || registries == null) return;
			var terrain = new SeedTerrain(Rules.ordinary(registries, 5));
			for (int i = 0; i < n; i++) {
				int id = i;
				var t = new Thread(() -> work(terrain, id, n), "SeedHorizon warm-up");
				t.setDaemon(true);
				t.setPriority(Thread.MIN_PRIORITY);
				t.start();
			}
		}, net.minecraft.util.Util.backgroundExecutor()).exceptionally(e -> {
			SeedHorizon.LOG.warn("Nothing to warm up with", e);
			return null;
		});
	}

	/** A world is being opened, whose own land comes first from now on. */
	static void stop() { stop = true; }

	private static void work(SeedTerrain terrain, int id, int n) {
		try {
			var clock = java.lang.management.ManagementFactory.getThreadMXBean();
			var layout = new Mesher.Layout(Mesher.COMPACT, true, false, 240, SeedHorizon.NO_IDS);
			double planet = Config.INSTANCE.planet();
			// Next to each other as in a real view, but in a new place now and then for other biomes.
			for (int i = id; !stop && clock.getCurrentThreadCpuTime() < ENOUGH / n; i += n) {
				int step = i % 5 == 0 ? 1 : i % 5 == 1 ? 2 : i % 5 == 2 ? 8 : 4, size = TileData.N * step, place = i / 40 * 9000;
				int x = Math.floorDiv(place, size) * size + i % 4 * size, z = Math.floorDiv(-place, size) * size + i / 4 % 4 * size;
				var t = terrain.tile(x, z, step, true, i % 7 == 6, step >= 4 || step == 2 && i % 2 == 0);
				Mesher.mesh(t, step, planet, layout).free();
			}
		} catch (Throwable e) {
			SeedHorizon.LOG.warn("Warm-up ended early", e);
		}
	}
}
