package dev.seedhorizon;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;

/**
 * Finds the biome of a climate, always the same one as the game. The game walks a search tree with thousands of entries for
 * every question. But biomes claim ranges of climates, and between the ends of all those ranges the answer cannot change.
 * So the game is asked once for each such cell, and the answer is kept. Thread safe.
 */
final class Climates {
	/** Climate values the tables cover, in the game's units of 1/10000. */
	private static final int REACH = 20_000;
	private static final int DIMENSIONS = 5;
	private static final int MOST_CELLS = 8_000_000;

	private final MultiNoiseBiomeSource source;
	private final Map<Holder<Biome>, List<Climate.ParameterPoint>> ranges = new IdentityHashMap<>();
	/** All depth ranges in use. At the surface no biome fits depth completely, so the nearest range counts. */
	private final Climate.Parameter[] depths;
	/** For each dimension and value: which cell it lies in, already multiplied for the index. Null if there are too many cells. */
	private final int[][] cell;
	private final Holder<Biome>[][] known;

	@SuppressWarnings("unchecked")
	Climates(MultiNoiseBiomeSource source) {
		this.source = source;
		var depth = new java.util.LinkedHashSet<Climate.Parameter>();
		List<TreeSet<Long>> ends = new ArrayList<>();
		for (int d = 0; d < DIMENSIONS; d++) ends.add(new TreeSet<>());
		for (var e : source.parameters().values()) {
			var p = e.getFirst();
			depth.add(p.depth());
			for (int d = 0; d < DIMENSIONS; d++) {
				// The ends belong to a range, so a new cell begins at its first value and after its last.
				ends.get(d).add(range(p, d).min());
				ends.get(d).add(range(p, d).max() + 1);
			}
			if (p.offset() == 0) ranges.computeIfAbsent(e.getSecond(), b -> new ArrayList<>()).add(p);
		}
		depths = depth.toArray(Climate.Parameter[]::new);
		long cells = 1;
		for (var s : ends) cells = Math.min(Integer.MAX_VALUE, cells * (s.size() + 1));
		cell = cells > MOST_CELLS ? null : new int[DIMENSIONS][2 * REACH + 1];
		known = cell == null ? null : new Holder[depths.length][];
		int scale = 1;
		if (cell != null) for (int d = 0; d < DIMENSIONS; d++) {
			for (int v = -REACH; v <= REACH; v++) cell[d][v + REACH] = 0;
			for (long end : ends.get(d)) for (int v = (int) Math.max(-REACH, Math.min(REACH + 1L, end)); v <= REACH; v++) cell[d][v + REACH] += scale;
			scale *= ends.get(d).size() + 1;
		}
		size = scale;
	}

	private final int size;

	private static Climate.Parameter range(Climate.ParameterPoint p, int d) {
		return switch (d) {
			case 0 -> p.temperature();
			case 1 -> p.humidity();
			case 2 -> p.continentalness();
			case 3 -> p.erosion();
			default -> p.weirdness();
		};
	}

	@SuppressWarnings("unchecked")
	Holder<Biome> at(Climate.TargetPoint t) {
		if (cell == null || out(t.temperature()) || out(t.humidity()) || out(t.continentalness()) || out(t.erosion()) || out(t.weirdness())) return source.getNoiseBiome(t);
		long least = Long.MAX_VALUE;
		int nearest = -1;
		for (int i = 0; i < depths.length; i++) {
			long d = depths[i].distance(t.depth());
			if (d == least) nearest = -1;
			else if (d < least) {
				least = d;
				nearest = i;
			}
		}
		if (nearest < 0) return source.getNoiseBiome(t);
		var table = known[nearest];
		if (table == null) table = known[nearest] = new Holder[size];
		int i = cell[0][(int) t.temperature() + REACH] + cell[1][(int) t.humidity() + REACH] + cell[2][(int) t.continentalness() + REACH] + cell[3][(int) t.erosion() + REACH] + cell[4][(int) t.weirdness() + REACH];
		var b = table[i];
		if (b != null) return b;
		b = source.getNoiseBiome(t);
		// Only if it fits completely: then nothing can fit better anywhere in the cell.
		for (var p : ranges.getOrDefault(b, List.of())) if (p.depth().equals(depths[nearest]) && fits(p, t)) {
			table[i] = b;
			break;
		}
		return b;
	}

	private static boolean out(long v) { return v < -REACH || v > REACH; }

	private static boolean fits(Climate.ParameterPoint p, Climate.TargetPoint t) {
		return in(p.temperature(), t.temperature()) && in(p.humidity(), t.humidity()) && in(p.continentalness(), t.continentalness()) && in(p.erosion(), t.erosion()) && in(p.weirdness(), t.weirdness());
	}

	private static boolean in(Climate.Parameter p, long v) { return v >= p.min() && v <= p.max(); }
}
