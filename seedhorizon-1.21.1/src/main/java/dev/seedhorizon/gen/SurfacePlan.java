package dev.seedhorizon.gen;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.SurfaceRules.BiomeConditionSource;
import net.minecraft.world.level.levelgen.SurfaceRules.BlockRuleSource;
import net.minecraft.world.level.levelgen.SurfaceRules.ConditionSource;
import net.minecraft.world.level.levelgen.SurfaceRules.Context;
import net.minecraft.world.level.levelgen.SurfaceRules.NotConditionSource;
import net.minecraft.world.level.levelgen.SurfaceRules.RuleSource;
import net.minecraft.world.level.levelgen.SurfaceRules.SequenceRuleSource;
import net.minecraft.world.level.levelgen.SurfaceRules.SurfaceRule;
import net.minecraft.world.level.levelgen.SurfaceRules.TestRuleSource;
import org.slf4j.LoggerFactory;

/**
 * The rules for the surface, sorted by biome. The game asks every rule for every block whether its biome fits, and terrain mods have
 * hundreds of them; here the ones that cannot fit a biome are left out once. After Known Ground by Naka (MIT, LICENSE_knownground).
 */
public final class SurfacePlan {
	private SurfacePlan() {}

	/** For tests: the game's own way. */
	public static volatile boolean off;

	public static RuleSource of(RuleSource rules) {
		try {
			return sort(rules, new IdentityHashMap<>());
		} catch (LinkageError | StackOverflowError | RuntimeException e) {
			LoggerFactory.getLogger("BigAhhhChunks").warn("Could not sort the rules for the surface, they are used as they are", e);
			return rules;
		}
	}

	private static RuleSource sort(RuleSource rule, Map<RuleSource, Boolean> asking) {
		if (rule instanceof TestRuleSource t) {
			if (asks(t.ifTrue())) return new ByBiome(rule);
			var then = sort(t.thenRun(), asking);
			return then == t.thenRun() ? rule : new TestRuleSource(t.ifTrue(), then);
		}
		if (!(rule instanceof SequenceRuleSource s)) return parts(rule, asking);
		var all = new ArrayList<RuleSource>();
		flatten(s, all);
		var out = new ArrayList<RuleSource>();
		for (int i = 0; i < all.size(); ) {
			int end = i;
			while (end < all.size() && about(all.get(end), asking)) end++;
			if (end - i > 1) {
				out.add(new ByBiome(new SequenceRuleSource(List.copyOf(all.subList(i, end)))));
				i = end;
			} else out.add(sort(all.get(i++), asking));
		}
		return out.size() == 1 ? out.getFirst() : new SequenceRuleSource(List.copyOf(out));
	}

	private static void flatten(SequenceRuleSource s, List<RuleSource> out) {
		for (var r : s.sequence()) {
			if (r instanceof SequenceRuleSource inner) flatten(inner, out);
			else out.add(r);
		}
	}

	/** Whether a biome is asked for anywhere in it. */
	private static boolean about(RuleSource rule, Map<RuleSource, Boolean> known) {
		if (rule instanceof SequenceRuleSource s) return s.sequence().stream().anyMatch(r -> about(r, known));
		if (!(rule instanceof TestRuleSource t)) return false;
		var is = known.get(rule);
		if (is == null) known.put(rule, is = asks(t.ifTrue()) || about(t.thenRun(), known));
		return is;
	}

	private static boolean asks(ConditionSource c) { return c instanceof BiomeConditionSource || c instanceof NotConditionSource n && asks(n.target()); }

	/** Null: does not depend on the biome alone. */
	private static Boolean answer(ConditionSource c, Holder<Biome> biome) {
		if (c instanceof BiomeConditionSource b) return biome.is(b.biomeNameTest);
		if (!(c instanceof NotConditionSource n)) return null;
		var a = answer(n.target(), biome);
		return a == null ? null : !a;
	}

	/** What is left of a rule in one biome. Null: nothing. */
	private static RuleSource left(Holder<Biome> biome, RuleSource rule) {
		if (rule instanceof TestRuleSource t) {
			var a = answer(t.ifTrue(), biome);
			if (a == Boolean.FALSE) return null;
			var then = left(biome, t.thenRun());
			return then == null || a != null ? then : then == t.thenRun() ? rule : new TestRuleSource(t.ifTrue(), then);
		}
		if (!(rule instanceof SequenceRuleSource s)) return parts(rule, new IdentityHashMap<>());
		var out = new ArrayList<RuleSource>();
		for (var r : s.sequence()) {
			var some = left(biome, r);
			if (some instanceof SequenceRuleSource more) out.addAll(more.sequence());
			else if (some != null) out.add(some);
			// Always gives a block, so nothing after it is ever asked.
			if (!out.isEmpty() && out.getLast() instanceof BlockRuleSource) break;
		}
		return out.isEmpty() ? null : out.size() == 1 ? out.getFirst() : new SequenceRuleSource(List.copyOf(out));
	}

	/** Rules of other mods that hold further ones. */
	private static RuleSource parts(RuleSource rule, Map<RuleSource, Boolean> asking) {
		if (!(rule instanceof Record) || rule instanceof BlockRuleSource) return rule;
		var parts = rule.getClass().getRecordComponents();
		var types = new Class<?>[parts.length];
		var values = new Object[parts.length];
		boolean changed = false;
		try {
			for (int i = 0; i < parts.length; i++) {
				types[i] = parts[i].getType();
				var f = rule.getClass().getDeclaredField(parts[i].getName());
				f.setAccessible(true);
				Object own = f.get(rule);
				values[i] = own;
				if (types[i] == RuleSource.class && own != null) values[i] = sort((RuleSource) own, asking);
				else if (own instanceof List<?> l && types[i] == List.class) {
					var out = new ArrayList<Object>();
					boolean other = false;
					for (Object o : l) {
						Object to = o instanceof RuleSource r ? sort(r, asking) : o;
						other |= to != o;
						out.add(to);
					}
					if (other) values[i] = out;
				} else if (own instanceof Map<?, ?> m && types[i] == Map.class) {
					var out = new LinkedHashMap<Object, Object>();
					boolean other = false;
					for (var e : m.entrySet()) {
						Object to = e.getValue() instanceof RuleSource r ? sort(r, asking) : e.getValue();
						other |= to != e.getValue();
						out.put(e.getKey(), to);
					}
					if (other) values[i] = out;
				}
				changed |= values[i] != own;
			}
			if (!changed) return rule;
			var make = rule.getClass().getDeclaredConstructor(types);
			make.setAccessible(true);
			return (RuleSource) make.newInstance(values);
		} catch (RuntimeException | ReflectiveOperationException e) {
			return rule;
		}
	}

	/** Rules of which each biome gets only its own. */
	private static final class ByBiome implements RuleSource {
		private static final Object NOTHING = new Object();
		private final RuleSource own;
		private final Map<Holder<Biome>, Object> left = new ConcurrentHashMap<>();

		ByBiome(RuleSource own) { this.own = own; }

		@Override public SurfaceRule apply(Context context) { return new Chosen(this, context); }

		SurfaceRule build(Holder<Biome> biome, Context context) {
			var rules = left.computeIfAbsent(biome, b -> {
				var some = SurfacePlan.left(b, own);
				return some == null ? NOTHING : some;
			});
			return rules == NOTHING ? null : ((RuleSource) rules).apply(context);
		}

		@Override public KeyDispatchDataCodec<? extends RuleSource> codec() { return own.codec(); }
	}

	private static final class Chosen implements SurfaceRule {
		private final ByBiome rules;
		private final Context context;
		private final Map<Holder<Biome>, SurfaceRule> built = new IdentityHashMap<>(4);
		private Holder<Biome> last;
		private SurfaceRule now;

		Chosen(ByBiome rules, Context context) {
			this.rules = rules;
			this.context = context;
		}

		@Override public BlockState tryApply(int x, int y, int z) {
			var biome = context.biome.get();
			if (biome != last) {
				if (!built.containsKey(biome)) built.put(biome, rules.build(biome, context));
				now = built.get(biome);
				last = biome;
			}
			return now == null ? null : now.tryApply(x, y, z);
		}
	}
}
