package dev.seedhorizon.gen;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.LinearCongruentialGenerator;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * The biomes of single blocks while one chunk gets its surface. The game mixes the eight nearest of the coarse grid for every block;
 * here each cell of the grid is looked at once, and most have the same biome at all corners. After Known Ground by Naka (MIT, LICENSE_knownground).
 */
public final class SurfaceBiomes extends BiomeManager {
	private static final int CELLS = 5;
	private static final boolean CHANGED = changed();
	private final BiomeManager own;
	private final long seed;
	private final int x0, y0, z0, high;
	/** A biome where it is the same everywhere, else a Mixed. */
	private final Object[] cells;
	private final Holder<Biome>[] points;

	@SuppressWarnings("unchecked")
	private SurfaceBiomes(BiomeManager own, ChunkAccess chunk) {
		super(null, own.biomeZoomSeed);
		this.own = own;
		seed = own.biomeZoomSeed;
		x0 = chunk.getPos().getMinBlockX() - 2 >> 2;
		z0 = chunk.getPos().getMinBlockZ() - 2 >> 2;
		y0 = chunk.getMinBuildHeight() - 2 >> 2;
		high = (chunk.getMinBuildHeight() + chunk.getHeight() - 1 >> 2) - y0 + 1;
		cells = new Object[CELLS * CELLS * high];
		points = new Holder[(CELLS + 1) * (CELLS + 1) * (high + 1)];
	}

	public static BiomeManager of(BiomeManager own, ChunkAccess chunk) { return CHANGED || SurfacePlan.off || own.getClass() != BiomeManager.class ? own : new SurfaceBiomes(own, chunk); }

	/** Another mod may have changed how blocks get their biome. */
	private static boolean changed() {
		return Arrays.stream(BiomeManager.class.getDeclaredMethods()).flatMap(m -> Arrays.stream(m.getDeclaredAnnotations())).anyMatch(a -> a.toString().contains("MixinMerged"));
	}

	@Override @SuppressWarnings("unchecked")
	public Holder<Biome> getBiome(BlockPos pos) {
		int x = pos.getX() - 2, y = pos.getY() - 2, z = pos.getZ() - 2, cx = (x >> 2) - x0, cy = (y >> 2) - y0, cz = (z >> 2) - z0;
		if ((cx | cy | cz) < 0 || cx >= CELLS || cz >= CELLS || cy >= high) return own.getBiome(pos);
		int i = (cx * CELLS + cz) * high + cy;
		var cell = cells[i];
		if (cell == null) cells[i] = cell = look(cx, cy, cz);
		return cell instanceof Mixed m ? m.nearest(x & 3, y & 3, z & 3) : (Holder<Biome>) cell;
	}

	private Object look(int cx, int cy, int cz) {
		var first = point(cx, cy, cz);
		for (int i = 1; i < 8; i++) if (point(cx + (i >> 2), cy + (i >> 1 & 1), cz + (i & 1)) != first) return new Mixed(cx, cy, cz);
		return first;
	}

	private Holder<Biome> point(int x, int y, int z) {
		int i = (x * (CELLS + 1) + z) * (high + 1) + y;
		var b = points[i];
		return b != null ? b : (points[i] = own.getNoiseBiomeAtQuart(x0 + x, y0 + y, z0 + z));
	}

	private static double fiddle(long random) { return (Math.floorMod(random >> 24, 1024) / 1024.0 - .5) * .9; }

	/** Between different biomes: how far each corner is moved, the same way as in the game. */
	private final class Mixed {
		private final double[] moved = new double[24];
		@SuppressWarnings("unchecked") private final Holder<Biome>[] biomes = new Holder[8];

		Mixed(int cx, int cy, int cz) {
			for (int i = 0; i < 8; i++) {
				int x = cx + (i >> 2), y = cy + (i >> 1 & 1), z = cz + (i & 1);
				biomes[i] = point(x, y, z);
				long r = seed;
				for (int twice = 0; twice < 2; twice++) for (int v : new int[]{x0 + x, y0 + y, z0 + z}) r = LinearCongruentialGenerator.next(r, v);
				moved[i * 3] = fiddle(r);
				moved[i * 3 + 1] = fiddle(r = LinearCongruentialGenerator.next(r, seed));
				moved[i * 3 + 2] = fiddle(LinearCongruentialGenerator.next(r, seed));
			}
		}

		Holder<Biome> nearest(int x, int y, int z) {
			double px = x / 4.0, py = y / 4.0, pz = z / 4.0, least = Double.POSITIVE_INFINITY;
			int best = 0;
			for (int i = 0; i < 8; i++) {
				double dx = ((i & 4) == 0 ? px : px - 1) + moved[i * 3], dy = ((i & 2) == 0 ? py : py - 1) + moved[i * 3 + 1], dz = ((i & 1) == 0 ? pz : pz - 1) + moved[i * 3 + 2];
				double d = dz * dz + dy * dy + dx * dx;
				if (least > d) {
					best = i;
					least = d;
				}
			}
			return biomes[best];
		}
	}

	@Override public BiomeManager withDifferentSource(NoiseBiomeSource source) { return own.withDifferentSource(source); }

	@Override public Holder<Biome> getNoiseBiomeAtPosition(double x, double y, double z) { return own.getNoiseBiomeAtPosition(x, y, z); }

	@Override public Holder<Biome> getNoiseBiomeAtPosition(BlockPos pos) { return own.getNoiseBiomeAtPosition(pos); }

	@Override public Holder<Biome> getNoiseBiomeAtQuart(int x, int y, int z) { return own.getNoiseBiomeAtQuart(x, y, z); }
}
