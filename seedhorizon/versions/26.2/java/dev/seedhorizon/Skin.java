package dev.seedhorizon;

import dev.seedhorizon.df.RandomState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.WorldGenerationContext;

/** Asks the game's own surface rules which block covers a column. One instance per tile and thread. */
final class Skin {
	/** The rules of a world, for each biome only those that can ever apply there: a few out of hundreds. */
	static final class Rules {
		private final SurfaceRules.RuleSource all;
		private final Map<Holder<Biome>, SurfaceRules.RuleSource> known = new ConcurrentHashMap<>();
		private final Map<Holder<Biome>, Usual[]> usual = new ConcurrentHashMap<>();

		Rules(SurfaceRules.RuleSource all) { this.all = all; }

		/** For land far away. */
		Rules far() { return new Rules(all); }

		Usual[] usual(Holder<Biome> biome) {
			var u = usual.get(biome);
			if (u == null) {
				u = new Usual[3 * HEIGHTS];
				java.util.Arrays.setAll(u, i -> new Usual());
				var was = usual.putIfAbsent(biome, u);
				if (was != null) return was;
			}
			return u;
		}

		SurfaceRules.RuleSource of(Holder<Biome> biome) {
			var r = known.get(biome);
			if (r == null) {
				r = only(all, biome);
				known.put(biome, r = r == null ? new SurfaceRules.SequenceRuleSource(List.of()) : r);
			}
			return r;
		}

		/** What is left of a rule in one biome, or null if nothing is. Rules of other mods stay as they are. */
		private static SurfaceRules.RuleSource only(SurfaceRules.RuleSource rule, Holder<Biome> biome) {
			if (rule instanceof SurfaceRules.SequenceRuleSource s) {
				var left = new ArrayList<SurfaceRules.RuleSource>();
				for (var part : s.sequence()) {
					var r = only(part, biome);
					if (r instanceof SurfaceRules.SequenceRuleSource inner) left.addAll(inner.sequence());
					else if (r != null) left.add(r);
				}
				return left.isEmpty() ? null : left.size() == 1 ? left.getFirst() : new SurfaceRules.SequenceRuleSource(left);
			}
			if (rule instanceof SurfaceRules.TestRuleSource c) {
				Boolean sure = always(c.ifTrue(), biome);
				if (sure == Boolean.FALSE) return null;
				var then = only(c.thenRun(), biome);
				return then == null || sure != null ? then : new SurfaceRules.TestRuleSource(c.ifTrue(), then);
			}
			return rule;
		}

		/** What a condition always says in one biome, or null if that depends on the place. */
		private static Boolean always(SurfaceRules.ConditionSource c, Holder<Biome> biome) {
			if (c instanceof SurfaceRules.BiomeConditionSource b) return b.biomes().contains(biome) ? Boolean.TRUE : Boolean.FALSE;
			if (c instanceof SurfaceRules.NotConditionSource n) {
				Boolean b = always(n.target(), biome);
				return b == null ? null : b ? Boolean.FALSE : Boolean.TRUE;
			}
			return null;
		}
	}

	/**
	 * What covers the ground of one biome at one height. Most show the same block everywhere, and then nobody has to go through
	 * all of the rules for each of the millions of cells there are up to the horizon. Several threads may count at once, so it is only about right.
	 */
	static final class Usual {
		private static final int SURE = 160;
		private volatile Block sure;
		private Block seen;
		private int times;

		private void saw(Block b) {
			if (times < 0) return;
			if (seen != null && seen != b) times = -1;
			else {
				seen = b;
				if (++times >= SURE) sure = b;
			}
		}
	}

	/** Steps of 16 blocks, from 80 below the sea on: first those on land, then those under water. In shallow water it changes with every block, so there each of 16 depths counts for itself. */
	private static final int HEIGHTS = 16;

	/** What rules of mods get for the chunk: heights around the block in question, as steep as the ground is there. */
	private static final class Slope extends ProtoChunk {
		private int x, y, z, gradientX, gradientZ;

		Slope() { super(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 0), null, null); }

		private static int over(int gradient, int d) { return Math.floorDiv(gradient * (d + 1), 2) - Math.floorDiv(gradient, 2); }

		@Override public int getHeight(Heightmap.Types type, int x, int z) { return y + over(gradientX, (x & 15) - (this.x & 15)) + over(gradientZ, (z & 15) - (this.z & 15)); }
	}

	private static final class Place extends SurfaceRules.Context {
		private final Slope slope;

		Place(SurfaceSystem system, RandomState random, Holder<Biome> biome, WorldGenerationContext world) { this(new Slope(), system, random, biome, world); }

		private Place(Slope slope, SurfaceSystem system, RandomState random, Holder<Biome> biome, WorldGenerationContext world) {
			super(system, random.mc, slope, null, p -> biome, world, java.util.Set.of(biome));
			this.slope = slope;
			// The game looks at the chunk for that. This is quicker.
			steep = () -> slope.gradientZ >= 4 || slope.gradientX <= -4;
		}

		/** Everything asked here is the surface, so the costly check for being near it always gets a yes. */
		@Override public int getMinSurfaceLevel() { return -4000; }
	}

	private final WorldGenerationContext world;
	private final SurfaceSystem system;
	private final RandomState random;
	private final Rules rules;
	private final BlockState filler;

	/** The rules of one biome, ready to be asked. */
	private record Ready(Holder<Biome> biome, Place context, SurfaceRules.SurfaceRule rule, Usual[] usual) {}
	private final List<Ready> ready = new ArrayList<>(2);
	private Ready last;

	Skin(WorldGenerationContext world, SurfaceSystem system, RandomState random, Rules rules, BlockState filler, int x, int z) { this(world, system, random, rules, filler, x, z, 1); }

	Skin(WorldGenerationContext world, SurfaceSystem system, RandomState random, Rules rules, BlockState filler, int x, int z, int n) {
		this.world = world;
		this.system = system;
		this.random = random;
		this.rules = rules;
		this.filler = filler;
	}

	private Ready of(Holder<Biome> biome) {
		if (last != null && last.biome == biome) return last;
		for (var r : ready) if (r.biome == biome) return last = r;
		var context = new Place(system, random, biome, world);
		ready.add(last = new Ready(biome, context, rules.of(biome).apply(context), rules.usual(biome)));
		return last;
	}

	/** y is the top face of the ground, water the top of the water above it or MIN_VALUE. Gradients are height differences over two blocks. */
	BlockState top(Holder<Biome> biome, int x, int y, int z, int water, int gradientX, int gradientZ) {
		return at(biome, x, y, z, 1, water, gradientX, gradientZ);
	}

	/** The same for land far away, which may show what is usual there. */
	Block farTop(Holder<Biome> biome, int x, int y, int z, int water, int gradientX, int gradientZ, int sea) {
		if ((gradientX | gradientZ) != 0) return top(biome, x, y, z, water, gradientX, gradientZ).getBlock();
		int deep = water == Integer.MIN_VALUE ? 0 : water - y, at = deep > 0 && deep <= HEIGHTS ? 2 * HEIGHTS + deep - 1 : (deep > 0 ? HEIGHTS : 0) + Math.clamp((y - sea >> 4) + 5, 0, HEIGHTS - 1);
		var u = of(biome).usual[at];
		if (u.sure != null) return u.sure;
		var b = top(biome, x, y, z, water, 0, 0).getBlock();
		u.saw(b);
		return b;
	}

	/** The same for a block that had others on top; depth counts from 1. */
	BlockState at(Holder<Biome> biome, int x, int y, int z, int depth, int water, int gradientX, int gradientZ) {
		var r = of(biome);
		var s = r.context.slope;
		s.x = x;
		s.y = y - 1;
		s.z = z;
		s.gradientX = gradientX;
		s.gradientZ = gradientZ;
		r.context.updateXZ(x, z);
		r.context.updateY(depth, 64, water, y - 1);
		var b = r.rule.tryApply(x, y - 1, z);
		return b != null ? b : filler;
	}

	/** Rock layers are the same in all biomes. */
	BlockState band(Holder<Biome> biome, int x, int y, int z) { return system.getBand(x, y, z); }
}
