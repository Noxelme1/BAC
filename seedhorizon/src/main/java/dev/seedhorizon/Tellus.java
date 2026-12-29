package dev.seedhorizon;

import java.lang.invoke.MethodHandle;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;

/** The real earth. Tellus loads its maps in any resolution and answers for the distance in public, so it is asked for just as much as a tile shows. */
final class Tellus implements Distant {
	private final Object gen, source;
	private final double scale;
	private final int sea;
	/** Water in the map of what covers the ground, and places it knows nothing about, which is the open sea. */
	private static final int WATER = 80, UNKNOWN = 0, SNOW = 70;
	private final MethodHandle prefetch, cover, visual, water, wet, ocean, floor, level, height, bed, biome, surface, broad, slopes, usual, top;
	private final Object quietly;
	private volatile boolean broken;

	Tellus(ChunkGenerator gen) throws Exception {
		this.gen = gen;
		source = gen.getBiomeSource();
		scale = (double) Distant.call(Distant.call(gen, "settings"), "worldScale");
		sea = gen.getSeaLevel();
		Class<?> g = gen.getClass(), i = int.class, d = double.class, z = boolean.class;
		var loader = g.getClassLoader();
		Class<?> w = loader.loadClass("com.yucareux.tellus.worldgen.WaterSurfaceResolver$WaterColumnData"), s = loader.loadClass("com.yucareux.tellus.worldgen.EarthChunkGenerator$LodSurface");
		prefetch = Distant.handle(Distant.method(g, "prefetchForArea", i, i, i, i, z, z, d));
		cover = Distant.handle(Distant.method(g, "sampleCoverClass", i, i, d));
		visual = Distant.handle(Distant.method(g, "sampleVisualCoverClass", i, i, i, d));
		water = Distant.handle(Distant.method(g, "resolveLodWaterColumn", i, i, i, d));
		wet = Distant.handle(Distant.method(w, "hasWater"));
		ocean = Distant.handle(Distant.method(w, "isOcean"));
		floor = Distant.handle(Distant.method(w, "terrainSurface"));
		level = Distant.handle(Distant.method(w, "waterSurface"));
		height = Distant.handle(Distant.method(g, "sampleSurfaceHeight", i, i, d));
		bed = Distant.handle(Distant.method(g, "resolveLodOceanTerrainSurface", i, i, i, d));
		biome = Distant.handle(Distant.method(source.getClass(), "getLodBiomeAtBlock", i, i, i, i, z, z, d));
		surface = Distant.handle(Distant.method(g, "resolveLodSurface", Holder.class, i, i, i, z, i, i));
		// From afar without the street map: "quietly" takes what is there already.
		Class<?> mode = loader.loadClass("com.yucareux.tellus.world.data.osm.OsmQueryMode");
		quietly = mode.getField("NON_BLOCKING").get(null);
		broad = Distant.handle(Distant.method(g, "resolveUltraFastLodSurface", Holder.class, i, i, i, z, i, i, i, i, z, mode, z));
		slopes = Distant.handle(Distant.method(g, "setLodSlopeResolution", d));
		usual = Distant.handle(Distant.method(g, "clearLodSlopeResolution"));
		top = Distant.handle(Distant.method(s, "top"));
	}

	@Override public boolean near() { return true; }

	// Rivers and shores come from a street map that is always just as fine, so from afar it would have to be loaded by the thousand.
	@Override public Land land(int x0, int z0, int step, int nx, boolean draft) { return grid(x0, z0, step, nx, step < 8); }

	@Override public Land rough(int x0, int z0, int n) {
		int step = 4;
		// One more than the last corner, or the last blocks have nothing to lean towards.
		var known = grid(x0, z0, step, (n - 1) / step + 2, false);
		if (known == null) return null;
		return new Land() {
			private int near(int v, int v0) { return v0 + (v - v0) / step * step; }
			@Override public int rock(int x, int z) {
				int ax = near(x, x0), az = near(z, z0);
				// Otherwise trees on slopes would stand on steps.
				float fx = (x - ax) / (float) step, fz = (z - az) / (float) step;
				float a = net.minecraft.util.Mth.lerp(fx, known.rock(ax, az), known.rock(ax + step, az)), b = net.minecraft.util.Mth.lerp(fx, known.rock(ax, az + step), known.rock(ax + step, az + step));
				return Math.round(net.minecraft.util.Mth.lerp(fz, a, b));
			}
			@Override public int water(int x, int z) {
				int ax = near(x, x0), az = near(z, z0), w = known.water(ax, az);
				return w > known.rock(ax, az) ? w : rock(x, z) - 1;
			}
			@Override public BlockState top(int x, int z, int rock, int water) { return known.top(near(x, x0), near(z, z0), rock, water); }
			@Override public Holder<Biome> biome(int x, int z) { return known.biome(near(x, x0), near(z, z0)); }
		};
	}

	private Land grid(int x0, int z0, int step, int nx, boolean fine) {
		if (broken) return null;
		double meters = scale * step;
		int n = nx * nx;
		var rocks = new int[n];
		var waters = new int[n];
		var tops = new BlockState[n];
		int[] covers = new int[n], looks = new int[n];
		@SuppressWarnings("unchecked") Holder<Biome>[] biomes = new Holder[n];
		try {
			// All maps at once; otherwise every column would wait for its own.
			var maps = !fine ? null : (java.util.concurrent.CompletableFuture<?>) (Object) prefetch.invoke(gen, x0, z0, x0 + (nx - 1) * step, z0 + (nx - 1) * step, false, false, meters);
			if (maps != null) maps.exceptionally(e -> null).join();
			for (int k = 0; k < n; k++) {
				if (k % nx == 0 && LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
				int x = x0 + k % nx * step, z = z0 + k / nx * step, c = (int) cover.invokeExact((Object) gen, x, z, meters), v = (int) visual.invokeExact((Object) gen, x, z, c, meters);
				boolean under, salt;
				if (fine) {
					Object w = (Object) water.invokeExact((Object) gen, x, z, c, meters);
					under = (boolean) wet.invokeExact(w);
					salt = (boolean) ocean.invokeExact(w);
					rocks[k] = (int) floor.invokeExact(w);
					waters[k] = (int) level.invokeExact(w);
				} else {
					int y = (int) height.invokeExact((Object) gen, x, z, meters);
					salt = y <= sea && (c == WATER || c == UNKNOWN);
					under = salt || c == WATER;
					waters[k] = salt ? sea : y;
					rocks[k] = salt ? Math.min(sea - 1, (int) bed.invokeExact((Object) gen, x, z, sea, meters)) : under ? y - 3 : y;
				}
				if (!under) waters[k] = rocks[k] - 1;
				var b = (Holder<?>) biome.invoke(source, x, z, c, v, under, salt, meters);
				@SuppressWarnings("unchecked") var known = (Holder<Biome>) b;
				biomes[k] = known;
				if (fine) tops[k] = (BlockState) top.invoke(surface.invoke(gen, known, x, z, rocks[k], under, c, v));
				covers[k] = c;
				looks[k] = v;
			}
			if (!fine) {
				slopes.invoke(gen, meters);
				try {
					for (int k = 0; k < n; k++) {
						// The mod thinks of slopes as blocks up on four blocks ahead.
						int x = k % nx, z = k / nx, y = rocks[k], up = 0;
						if (x > 0) up = Math.max(up, Math.abs(rocks[k - 1] - y));
						if (x < nx - 1) up = Math.max(up, Math.abs(rocks[k + 1] - y));
						if (z > 0) up = Math.max(up, Math.abs(rocks[k - nx] - y));
						if (z < nx - 1) up = Math.max(up, Math.abs(rocks[k + nx] - y));
						tops[k] = (BlockState) top.invoke(broad.invoke(gen, biomes[k], x0 + x * step, z0 + z * step, y, waters[k] > y, covers[k], looks[k], up * 4 / step, 0, covers[k] == SNOW, quietly, false));
					}
				} finally {
					usual.invoke(gen);
				}
			}
		} catch (java.util.concurrent.CancellationException e) {
			throw e;
		} catch (Throwable e) {
			if (!broken) SeedHorizon.LOG.warn("The quick way to the land of Tellus does not work", e);
			broken = true;
			throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
		}
		return new Land() {
			private int at(int x, int z) { return (z - z0) / step * nx + (x - x0) / step; }
			@Override public int rock(int x, int z) { return rocks[at(x, z)]; }
			@Override public int water(int x, int z) { return waters[at(x, z)]; }
			@Override public BlockState top(int x, int z, int rock, int water) { return tops[at(x, z)]; }
			@Override public Holder<Biome> biome(int x, int z) { return biomes[at(x, z)]; }
		};
	}
}
