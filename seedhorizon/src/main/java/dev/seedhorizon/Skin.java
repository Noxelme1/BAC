package dev.seedhorizon;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import net.minecraft.world.level.levelgen.material.condition.BiomeCondition;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.condition.NotCondition;
import net.minecraft.world.level.levelgen.material.rule.ConditionRule;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.material.rule.SequenceRule;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Asks the game's own surface rules which block covers a column. One instance per tile and thread. */
final class Skin {
	/** The rules of a world, for each biome only those that can ever apply there: a few out of hundreds. */
	static final class Rules {
		private final MaterialRule all;
		private final Map<Holder<Biome>, MaterialRule> known = new ConcurrentHashMap<>();

		/** For cells so big that a single block of ore would stand for a whole hill. */
		private final boolean far;
		private final Map<Holder<Biome>, Usual[]> usual = new ConcurrentHashMap<>();

		Rules(MaterialRule all) { this(all, false); }

		private Rules(MaterialRule all, boolean far) {
			this.all = all;
			this.far = far;
		}

		Rules far() { return new Rules(all, true); }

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

		MaterialRule of(Holder<Biome> biome) {
			var r = known.get(biome);
			if (r == null) {
				r = only(all, biome);
				known.put(biome, r = r == null ? new SequenceRule(List.of()) : r);
			}
			return r;
		}

		/** What is left of a rule in one biome, or null if nothing is. */
		private MaterialRule only(MaterialRule rule, Holder<Biome> biome) {
			if (far && rule.getClass().getSimpleName().startsWith("OreVein")) return null;
			if (rule instanceof MaterialRule.HolderHolder h) return only(h.holder().value(), biome);
			if (rule instanceof SequenceRule s) {
				var left = new ArrayList<MaterialRule>();
				for (var part : s.sequence()) {
					var r = only(part, biome);
					if (r instanceof SequenceRule inner) left.addAll(inner.sequence());
					else if (r != null) left.add(r);
				}
				return left.isEmpty() ? null : left.size() == 1 ? left.getFirst() : new SequenceRule(left);
			}
			if (rule instanceof ConditionRule c) {
				Boolean sure = always(c.ifTrue(), biome);
				if (sure == Boolean.FALSE) return null;
				var then = only(c.thenRun(), biome);
				return then == null || sure != null ? then : new ConditionRule(c.ifTrue(), then);
			}
			return rule;
		}

		/** What a condition always says in one biome, or null if that depends on the place. */
		private static Boolean always(MaterialCondition c, Holder<Biome> biome) {
			if (c instanceof MaterialCondition.HolderHolder h) return always(h.holder().value(), biome);
			if (c instanceof BiomeCondition b) return b.biomes().contains(biome) ? Boolean.TRUE : Boolean.FALSE;
			if (c instanceof NotCondition n) {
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

	private final MaterialSystem system;
	private final RandomState random;
	private final Rules rules;
	private final BlockState filler;
	private final int x, z, n;

	/** The rules of one biome, ready to be asked about this square. */
	private record Ready(Holder<Biome> biome, MaterialRuleContext context, RuleEvaluator rule, Usual[] usual) {}
	private final List<Ready> ready = new ArrayList<>(2);
	private Ready last;

	/** Everything asked here is the surface, so the costly check for being near it always gets a yes. */
	static MaterialSystem system(RandomState random, int sea) {
		return new MaterialSystem(random, sea, DensityFunctions.constant(-2000), random.random);
	}

	Skin(MaterialSystem system, RandomState random, Rules rules, BlockState filler, int x, int z) { this(system, random, rules, filler, x, z, 1); }

	/** For a square of n x n columns, which share some of the work. */
	Skin(MaterialSystem system, RandomState random, Rules rules, BlockState filler, int x, int z, int n) {
		this.system = system;
		this.random = random;
		this.rules = rules;
		this.filler = filler;
		this.x = x;
		this.z = z;
		this.n = n;
	}

	private Ready of(Holder<Biome> biome) {
		if (last != null && last.biome == biome) return last;
		for (var r : ready) if (r.biome == biome) return last = r;
		var context = new MaterialRuleContext(system, random, new DensityVolume(n, 1, n, x, 0, z, 1, 1, 1), random.samplersWithContext(SamplerContext.EMPTY_UNCACHED), (a, b, c) -> biome, Set.of(biome));
		ready.add(last = new Ready(biome, context, rules.of(biome).compile(context), rules.far ? rules.usual(biome) : null));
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
		r.context.updateXZ(x, z, gradientX, gradientZ);
		r.context.updateY(depth, 64, water, y - 1);
		var s = r.rule.tryApply(x, y - 1, z);
		return s != null ? s : filler;
	}

	/** Rock layers are the same in all biomes. */
	BlockState band(Holder<Biome> biome, int x, int y, int z) { return of(biome).context.getBand(x, y, z); }
}
