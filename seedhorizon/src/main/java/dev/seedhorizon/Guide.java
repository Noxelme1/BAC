package dev.seedhorizon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;

/**
 * A cheap function of the world's own that falls evenly with height and is zero about where the ground is. The game's own
 * worlds name it in their settings. Mods that change the land have one as well, but under any name and sometimes some
 * blocks off, so those are looked for among everything the land is made of and compared with the real ground.
 *
 * slope: how much it falls per block, 0 if there is none. bias: how much higher the ground usually is.
 * spread: how far off it can be in blocks. off: how far it mostly is, to choose the best one. rough: too far off to be shown as the ground of distant land.
 */
record Guide(DensityFunction depth, float slope, float bias, int spread, boolean rough, float off) {
	static final Guide NONE = new Guide(null, 0, 0, 8, true, 0);
	/** So many blocks off are too few to matter for the game's own worlds. */
	private static final int USUAL = 8, PLACES = 48, HOPELESS = 40;

	/** Real ground at a place, TileData.NONE for none. */
	interface Ground { int at(int x, int z); }

	static Guide of(RandomState random, Registry<DensityFunction> all, DensityFunction named, DensityFunction density, Ground land) {
		// Every candidate is compared in the same places, and finding the ground takes the longest.
		var known = new java.util.HashMap<Long, Integer>();
		Ground ground = (x, z) -> known.computeIfAbsent(Shared.key(x, z), k -> land.at(x, z));
		float s = slope(random, named);
		if (s != 0) {
			var g = compare(random, named, s, ground, 12);
			if (g != null && Math.abs(g.bias) < USUAL && g.spread <= 2 * USUAL) return new Guide(named, s, 0, USUAL, false, 0);
		}
		Set<DensityFunction> parts = Collections.newSetFromMap(new IdentityHashMap<>());
		collect(density, parts);
		Guide best = null;
		var tried = new ArrayList<DensityFunction>();
		tried.add(named);
		for (var f : all) if (f != named && parts.contains(f) && f.domainAxes() == DensityFunction.ALL_AXES) tried.add(f);
		for (var f : tried) {
			s = slope(random, f);
			if (s == 0) continue;
			var g = compare(random, f, s, ground, PLACES);
			if (g != null && (best == null || g.off < best.off)) best = g;
		}
		return best == null ? NONE : best;
	}

	/** Everything a function is made of. */
	private static void collect(DensityFunction f, Set<DensityFunction> parts) {
		var in = DfRewriteRule.INLINE_REFERENCE.rewrite(f);
		if (!parts.add(in)) return;
		in.rewriteChildren(c -> {
			collect(c, parts);
			return c;
		});
	}

	/** How much a function falls per block, or 0 if that is not the same everywhere. */
	private static float slope(RandomState random, DensityFunction f) {
		float first = 0;
		for (int i = 0; i < 4; i++) {
			int x = i * 3001, z = i * -7013;
			float s = (random.sampleBlockValueUncached(f, x, 0, z) - random.sampleBlockValueUncached(f, x, 128, z)) / 128;
			if (i == 0) first = s;
			// In very tall worlds it falls just as evenly, but much slower.
			if (s < 1e-4f || Math.abs(s - first) > first * .0128f) return 0;
		}
		return first;
	}

	/** Null if it says nothing about the ground. */
	private static Guide compare(RandomState random, DensityFunction f, float slope, Ground ground, int places) {
		float[] off = new float[places];
		double[] real = new double[places];
		int n = 0;
		for (int k = 0; k < places; k++) {
			int x = (int) (k * 0x9E3779B1L % 40000), z = (int) (k * 0x85EBCA77L % 40000), y = ground.at(x, z);
			if (y == TileData.NONE) continue;
			real[n] = y;
			off[n] = y - random.sampleBlockValueUncached(f, x, 0, z) / slope;
			n++;
		}
		if (n < places / 6) return null;
		float[] sorted = Arrays.copyOf(off, n);
		Arrays.sort(sorted);
		float middle = sorted[n / 2];
		float sum = 0;
		for (int i = 0; i < n; i++) sum += Math.min(HOPELESS * 4, sorted[i] = Math.abs(off[i] - middle));
		Arrays.sort(sorted);
		float usual = sorted[n / 2], most = sorted[Math.min(n - 1, n * 9 / 10)];
		// Flat land agrees with anything. It has to follow the hills.
		if (most > HOPELESS || n > 12 && spread(real, n) > 0 && usual > spread(real, n) * .8) return null;
		return new Guide(f, slope, middle, Math.max(USUAL, (int) most + 2), usual > 5, sum / n);
	}

	/** How far the middle half of some values reaches to either side. */
	private static double spread(double[] v, int n) {
		double[] s = Arrays.copyOf(v, n);
		Arrays.sort(s);
		return (s[n * 3 / 4] - s[n / 4]) / 2;
	}
}
