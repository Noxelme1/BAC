package dev.seedhorizon;

import com.google.common.hash.Hashing;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Array;
import java.util.Arrays;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Big Globe works its land out in scripts, column by column, and leaves out what cannot be seen from afar when told how far apart the columns are. Its trees come from scripts as well. */
public final class BigGlobe implements Distant {
	private final Object gen, layer, biomes, offset, exactly, all;
	/** What the mod sets into a chunk, in this order, and where the trees begin. */
	private final List<Holder<?>> groups = new java.util.ArrayList<>();
	private final int trees;
	private final Object[] far = new Object[16];
	private final Object overrides;
	private final int minY, maxY;
	private final long seed;
	private final MethodHandle params, column, columns, at, lists, create, generate, biome, holder, block, top;
	private final MethodHandle[] ofColumns = new MethodHandle[4], ofLists = new MethodHandle[4];
	private final MethodHandle world, permute, permuteAt, permuteIn, random, bounds, wrapper, override, plant, run;
	private final Object global;
	private volatile boolean broken, bald, told;

	BigGlobe(ChunkGenerator given, long worldSeed) throws Exception {
		Class<?> g = given.getClass(), i = int.class;
		var loader = g.getClassLoader();
		String p = "builderb0y.bigglobe.";
		// Only the game itself tells a generator its seed.
		gen = (boolean) g.getField("seedSet").get(given) ? given : g.getMethod("copyWithSeed", long.class).invoke(given, Hashing.sha256().hashLong(worldSeed).asLong());
		seed = g.getField("columnSeed").getLong(gen);
		minY = given.getMinY();
		maxY = minY + given.getGenDepth();
		layer = ((Holder<?>) g.getField("layer").get(gen)).value();
		var source = given.getBiomeSource();
		biomes = source.getClass().getField("script").get(source);
		Class<?> col = loader.loadClass(p + "columns.ScriptedColumn"), par = loader.loadClass(col.getName() + "$Params"), hin = loader.loadClass(col.getName() + "$Hints"), use = loader.loadClass(col.getName() + "$ColumnUsage"),
			und = loader.loadClass(col.getName() + "$UndergroundMode"), quad = loader.loadClass(p + "chunkgen.QuadHolder"), quads = loader.loadClass(quad.getName() + "$QuadColumn"), quadLists = loader.loadClass(quad.getName() + "$QuadList"),
			list = loader.loadClass(p + "chunkgen.scripted.BlockSegmentList"), segment = loader.loadClass(p + "chunkgen.scripted.SegmentList$Segment");
		var raw = use.getField("RAW_GENERATION").get(null);
		var hint = hin.getConstructor(boolean.class, und, i, use);
		for (int k = 0; k < far.length; k++) far[k] = hint.newInstance(true, und.getField("NONE").get(null), k, raw);
		var in = MethodHandles.lookup();
		params = in.unreflectConstructor(par.getConstructor(g, i, i, hin));
		column = in.unreflect(g.getMethod("newColumn", i, i, hin));
		columns = in.unreflectConstructor(quads.getConstructor(col, col, col, col));
		at = in.unreflect(quads.getMethod("at", par, i, i, i));
		lists = in.unreflectConstructor(quadLists.getConstructor());
		create = in.unreflect(quadLists.getMethod("createNew", i, i));
		generate = in.unreflect(quad.getMethod("generate", quads, quadLists, loader.loadClass(p + "chunkgen.scripted.TerrainLayer")));
		String[] names = {"object00", "object01", "object10", "object11"};
		for (int k = 0; k < 4; k++) {
			ofColumns[k] = in.unreflectGetter(quad.getField(names[k]));
			ofLists[k] = in.unreflectGetter(quad.getField(names[k]));
		}
		var ask = biomes.getClass().getMethod("get", col, i);
		biome = in.unreflect(ask);
		holder = in.unreflectGetter(ask.getReturnType().getField("entry"));
		block = in.unreflect(list.getMethod("getBlockState", col, i));
		top = in.unreflectGetter(segment.getField("maxY"));

		Class<?> wrap = loader.loadClass(p + "scripting.wrappers.WorldWrapper"), coordination = loader.loadClass(wrap.getName() + "$Coordination"), auto = loader.loadClass(wrap.getName() + "$AutoOverride"), permuter = loader.loadClass(p + "noise.Permuter"), symmetric = loader.loadClass(p + "util.SymmetricOffset"), structures = loader.loadClass(p + "structures.ScriptStructures");
		var orChunk = loader.loadClass(p + "util.WorldOrChunk");
		var features = g.getField("feature_dispatcher").get(gen);
		offset = symmetric.getField("IDENTITY").get(null);
		exactly = use.getMethod("normalHints").invoke(use.getField("FEATURES").get(null));
		all = hint.newInstance(true, und.getField("NONE").get(null), 0, use.getField("FEATURES").get(null));
		world = in.unreflectConstructor(loader.loadClass(orChunk.getName() + "$WorldDelegator").getConstructor(WorldGenLevel.class));
		permute = in.unreflect(permuter.getMethod("permute", long.class, ChunkPos.class));
		permuteAt = in.unreflect(permuter.getMethod("permute", long.class, net.minecraft.core.Vec3i.class));
		random = in.unreflectConstructor(permuter.getConstructor(long.class));
		bounds = in.unreflectConstructor(coordination.getConstructor(symmetric, BoundingBox.class, BoundingBox.class));
		wrapper = in.unreflectConstructor(wrap.getConstructor(orChunk, g, java.util.random.RandomGenerator.class, coordination, hin));
		override = in.unreflectSetter(wrap.getField("overriders"));
		permuteIn = in.unreflect(permuter.getMethod("permute", long.class, i, i, i));
		plant = in.unreflect(loader.loadClass(p + "features.dispatch.FeatureDispatcher").getMethod("generate", wrap, permuter, long.class, Holder.class));
		leaves((Holder<?>) features.getClass().getField("normal").get(features), groups);
		int first = 0;
		while (first < groups.size() && !groups.get(first).getRegisteredName().contains("tree")) first++;
		trees = first == groups.size() ? 0 : first;
		global = loader.loadClass(p + "columns.ScriptedColumnLookup").getField("GLOBAL").get(null);
		run = in.unreflect(global.getClass().getMethod("run", Object.class, Runnable.class));
		// Buildings change the land around them. Without any there is still a list for each of these changes.
		var sorted = g.getMethod("getOverriders").invoke(gen);
		var changes = sorted.getClass().getField("featureColumnValues").get(sorted);
		var overriders = changes.getClass().getMethod("overriders").invoke(changes);
		var values = sorted.getClass().getField("featureColumnValueDependencies").get(sorted);
		var traits = sorted.getClass().getField("featureWorldTraitDependencies").get(sorted);
		var none = Array.newInstance(structures, Array.getLength(overriders));
		for (int k = 0; k < Array.getLength(none); k++) Array.set(none, k, structures.getField("EMPTY_SCRIPT_STRUCTURES").get(null));
		overrides = auto.getConstructors()[0].newInstance(none, overriders, values, traits);
	}

	/** For the scripts of trees: like the mod itself, which asks the server of a real world for its generator. */
	public static boolean place(WorldGenLevel level, Object entry, BlockPos pos, RandomSource random) {
		var q = Quiet.here();
		// Nobody sees what is in the caves.
		if (pos.getY() < level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, pos.getX(), pos.getZ()) - 16) return true;
		var f = (Feature) ((Holder<?>) entry(entry)).value();
		// The game leaves something in the place of large trees until all chunks around are there, and lets them grow last.
		if (waits(f)) {
			var at = pos.immutable();
			q.later.put(at, () -> f.place(level, q.gen, RandomSource.create(q.random.applyAsLong(at)), at));
			return true;
		}
		return f.place(level, q.gen, random, pos);
	}

	/** What hangs on a tree, with the random numbers of that tree. */
	public static void decorate(Object what, Object tree, BlockPos pos) {
		try {
			var f = (Feature) ((Holder<?>) what.getClass().getField("feature").get(what)).value();
			var dice = tree.getClass().getField("random").get(tree);
			f.place((WorldGenLevel) tree.getClass().getField("worldQueue").get(tree), Quiet.here().gen, (RandomSource) dice.getClass().getMethod("mojang").invoke(dice), pos);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Object entry(Object of) {
		try {
			return of.getClass().getField("entry").get(of);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static boolean waits(Feature f) {
		try {
			var kind = f.getClass();
			if (!kind.getName().startsWith("builderb0y.") || Arrays.stream(kind.getInterfaces()).noneMatch(i -> i.getSimpleName().equals("SizedDelayedFeature"))) return false;
			var config = kind.getMethod("getSizedDelayedConfig").invoke(f);
			var delay = part(config, "delay");
			return (boolean) delay.getClass().getMethod("shouldDelay", int.class).invoke(delay, part(config, "max_radius_in_blocks"));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
	private static Object part(Object of, String name) throws ReflectiveOperationException { return of instanceof Record ? of.getClass().getMethod(name).invoke(of) : of.getClass().getField(name).get(of); }

	/** What the mod mixes into the seed for those that wait. */
	private static final long WAITING = -3918586636870718228L;

	@Override public boolean near() { return true; }

	@Override public Land land(int x0, int z0, int step, int nx, boolean draft) {
		if (broken) return null;
		int n = nx * nx;
		int[] rocks = new int[n], waters = new int[n];
		var tops = new BlockState[n];
		@SuppressWarnings("unchecked") Holder<Biome>[] kinds = new Holder[n];
		try {
			// Caves take a hundred times as long as the ground, and hardly any of them open up.
			var hints = far[Math.min(far.length - 1, 31 - Integer.numberOfLeadingZeros(step))];
			Object from = params.invoke(gen, x0, z0, hints), quad = columns.invoke((Object) column.invoke(gen, x0, z0, hints), (Object) column.invoke(gen, x0, z0, hints), (Object) column.invoke(gen, x0, z0, hints), (Object) column.invoke(gen, x0, z0, hints));
			// The mod looks at two times two columns at once to know how steep the ground is, always the same ones.
			int ax = Math.floorDiv(x0, step) & 1, az = Math.floorDiv(z0, step) & 1;
			for (int z = -az; z < nx; z += 2) {
				if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
				for (int x = -ax; x < nx; x += 2) {
					at.invoke(quad, from, x0 + x * step, z0 + z * step, step);
					Object found = lists.invoke();
					create.invoke(found, minY, maxY);
					generate.invoke(quad, found, layer);
					for (int k = 0; k < 4; k++) {
						// 01 is the one further along z.
						int cx = x + (k >> 1), cz = z + (k & 1), at = cz * nx + cx;
						if (cx < 0 || cz < 0 || cx >= nx || cz >= nx) continue;
						Object c = ofColumns[k].invoke(quad);
						var parts = (List<?>) ofLists[k].invoke(found);
						int rock = minY - 1, water = Integer.MIN_VALUE;
						for (int s = parts.size() - 1; s >= 0; s--) {
							int y = (int) top.invoke(parts.get(s));
							var b = (BlockState) block.invoke(parts, c, y);
							if (b == null || b.isAir()) continue;
							if (!b.getFluidState().isEmpty()) water = Math.max(water, y);
							else if (!b.canBeReplaced()) {
								rock = y;
								tops[at] = b;
								break;
							}
						}
						rocks[at] = rock;
						waters[at] = water == Integer.MIN_VALUE ? rock - 1 : water;
						@SuppressWarnings("unchecked") var kind = (Holder<Biome>) holder.invoke((Object) biome.invoke(biomes, c, Math.max(rock, water) + 1));
						kinds[at] = kind;
					}
				}
			}
		} catch (java.util.concurrent.CancellationException e) {
			throw e;
		} catch (Throwable e) {
			if (!broken) SeedHorizon.LOG.warn("The quick way to the land of Big Globe does not work", e);
			broken = true;
			throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
		}
		return new Land() {
			private int at(int x, int z) { return (z - z0) / step * nx + (x - x0) / step; }
			@Override public int rock(int x, int z) { return rocks[at(x, z)]; }
			@Override public int water(int x, int z) { return waters[at(x, z)]; }
			@Override public BlockState top(int x, int z, int rock, int water) { return tops[at(x, z)]; }
			@Override public Holder<Biome> biome(int x, int z) { return kinds[at(x, z)]; }
		};
	}

	@Override public Land rough(int x0, int z0, int n) { return Distant.between(land(x0, z0, 4, (n - 1) / 4 + 2, false), x0, z0, 4); }

	@Override public boolean plants() { return true; }

	@Override public boolean grows(Holder<Biome> biome) { return true; }

	@Override public void plant(WorldGenLevel level, int cx, int cz, boolean exact, List<Buildings.Site> near) {
		if (bald) return;
		try {
			int x = cx * 16, z = cz * 16;
			// All of a chunk draws from one row of random numbers. What comes before the trees has to draw exactly as many as in the game, which depends on the caves.
			Object dice = random.invoke((long) permute.invoke(seed, new ChunkPos(cx, cz))), before = wrapper(level, x, z, dice, exactly), after = wrapper(level, x, z, dice, all);
			long own = (long) permuteIn.invoke(level.getSeed() ^ GROUPS, cx, minY >> 4, cz);
			var quiet = new Quiet((ChunkGenerator) gen, at -> {
				try {
					return (long) permuteAt.invoke(level.getSeed() ^ WAITING, (net.minecraft.core.Vec3i) at);
				} catch (Throwable e) {
					throw new IllegalStateException(e);
				}
			});
			quiet.run(() -> {
				set(before, own, 0, trees);
				set(after, own, trees, groups.size());
				in(after, () -> {
					// The game keeps them in such a map, first while it makes the chunk and then in the finished one, and goes through them in that order. Where they stand close, the first wins.
					for (int round = 0; round < 4 && !quiet.later.isEmpty(); round++) {
						var turn = new Object2ObjectOpenHashMap<BlockPos, Runnable>();
						quiet.later.forEach(turn::put);
						quiet.later.clear();
						for (var tree : turn.values()) try {
							tree.run();
						} catch (RuntimeException e) {
							// One tree less is still a forest.
							Quiet.took(e);
						}
					}
				});
			});
			if (quiet.error instanceof java.util.concurrent.CancellationException e) throw e;
			if (quiet.error != null && !told) {
				told = true;
				SeedHorizon.LOG.warn("Some plants of Big Globe cannot be shown from afar", quiet.error);
			}
		} catch (Throwable e) {
			for (Throwable c = e; c != null; c = c.getCause()) if (c instanceof java.util.concurrent.CancellationException x) throw x;
			SeedHorizon.LOG.warn("The trees of Big Globe cannot be shown from afar", e);
			bald = true;
		}
	}

	private Object wrapper(WorldGenLevel level, int x, int z, Object dice, Object hints) throws Throwable {
		Object w = wrapper.invoke((Object) world.invoke(level), gen, dice,
			(Object) bounds.invoke(offset, new BoundingBox(x, minY, z, x + 15, maxY - 1, z + 15), new BoundingBox(x - 16, minY, z - 16, x + 31, maxY - 1, z + 31)), hints);
		override.invoke(w, overrides);
		return w;
	}

	private void set(Object w, long own, int from, int to) {
		if (from < to) in(w, () -> {
			try {
				Object none = random.invoke(0L);
				for (var h : groups.subList(from, to)) plant.invoke(h.value(), w, none, own, h);
			} catch (RuntimeException | Error e) {
				throw e;
			} catch (Throwable e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private void in(Object w, Runnable what) {
		try {
			run.invoke(global, w, what);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable e) {
			throw new IllegalStateException(e);
		}
	}

	private static void leaves(Holder<?> of, List<Holder<?>> to) throws ReflectiveOperationException {
		var kind = of.value().getClass();
		switch (kind.getSimpleName()) {
			case "GroupFeatureDispatcher" -> { for (var h : (Holder<?>[]) kind.getField("dispatchers").get(of.value())) leaves(h, to); }
			case "TagFeatureDispatcher" -> {
				var tag = kind.getField("tag").get(of.value());
				for (var h : (List<?>) tag.getClass().getMethod("entryList").invoke(tag)) leaves((Holder<?>) h, to);
			}
			default -> to.add(of);
		}
	}
	/** What the mod mixes into the seed for its groups. */
	private static final long GROUPS = -2496769386563958079L;
}
