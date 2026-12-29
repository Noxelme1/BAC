package dev.seedhorizon;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * Terra Alpina works its land out in pieces of 512 blocks: mountains, rain that wears them down, then lakes. Lakes take by
 * far the longest, up to a third of a second each, and there is one every few hundred blocks. The horizon has hundreds of
 * thousands of them. So from afar they are filled on a coarser map of the mountains, which leaves them where they are and
 * nearly as they are, and from very far only the big ones are asked for.
 *
 * All of that happens in copies of the mod's own objects. What it remembers for the real world must never come from here,
 * or the world would grow differently.
 */
final class Alpina implements Distant {
	private static final String MOD = "dev.terraalpina.", MAPS = MOD + "terrain.";
	/** The mod's own pieces of land. */
	private static final int REGION = 512;
	/** Sides of the squares with at most one lake of each kind in them. */
	private static final int MAJOR = 4608, MEGA = 9216;
	/** Blocks between the samples lakes are filled on. */
	private static final int ROUGH = 32;

	private final Object mountains, lakes, expanded;
	/** The land as it really is; the same with those lakes; and one without the groves, which need a good look around to find their place. */
	private final World real, quick, bare;
	private final long seed;
	private final int generation, passes;
	private final MethodHandle sample, finish, eroded, area, elevation, carve, mega, major, lake, copy, map, region, rock, water, skin, strata, block, biome;
	/** The same for the quick land, so that nothing it finds out ends up in the real one. */
	private final ChunkGenerator gen, quickGen;
	private final MethodHandle decorate, reject, grade;
	private final int[] waterTints;
	private volatile boolean broken, bald;

	private record World(Object source, Object world, Object terrain, Object climate) {
		static World of(Object source) throws Exception {
			var w = Distant.call(source, "world");
			return new World(source, w, Distant.call(w, "terrain"), Distant.call(w, "climate"));
		}
	}

	Alpina(ChunkGenerator gen) throws Exception {
		this.gen = gen;
		real = World.of(get(gen, "biomes"));
		seed = (long) Distant.call(real.world, "seed");
		mountains = get(real.terrain, "mountains");
		var config = get(real.terrain, "config");
		generation = (int) Distant.call(config, "generation");
		passes = (int) get(Distant.call(config, "quality"), "erosionPasses");
		var loader = gen.getClass().getClassLoader();
		Class<?> ranges = loader.loadClass(MAPS + "GlacialRanges"), regionMap = loader.loadClass(MAPS + "RegionMap"), surface = loader.loadClass(MOD + "minecraft.SurfaceGenerator"), heights = loader.loadClass(MAPS + "HeightField$Area"),
			field = loader.loadClass(MAPS + "HeightField"), hydrology = loader.loadClass(MAPS + "GlacialLakes"), lakeType = loader.loadClass(MAPS + "GlacialLakes$Lake"), basin = loader.loadClass(MAPS + "ExpandedLakes$Basin"), many = loader.loadClass(MAPS + "ExpandedLakes");
		if (!ranges.isInstance(mountains)) throw new NoSuchMethodException("older mountains");
		sample = Distant.handle(Distant.method(ranges, "sampleGrid", int.class, int.class, int.class, int.class, float[].class));
		finish = Distant.handle(Distant.method(ranges, "finishGrid", int.class, int.class, int.class, int.class, float[].class));
		eroded = Distant.handle(Distant.method(real.terrain.getClass(), "erodedGrid", heights, int.class, int.class, int.class, int.class, int.class));
		area = Distant.handle(Distant.method(ranges, "forArea", int.class, int.class, int.class, int.class));
		elevation = Distant.handle(Distant.method(field, "elevation", int.class, int.class));
		carve = Distant.handle(Distant.method(hydrology, "carveLakes", int.class, int.class, int.class, int.class, float[].class, short[].class));
		mega = Distant.handle(Distant.method(many, "megaAt", int.class, int.class));
		major = Distant.handle(Distant.method(many, "largeAt", int.class, int.class));
		lake = Distant.handle(Distant.method(basin, "lake"));
		copy = Distant.handle(Distant.method(lakeType, "copyTo", int.class, int.class, int.class, int.class, float[].class, short[].class));
		var c = regionMap.getDeclaredConstructor(int.class, int.class, int.class, int.class, float[].class, short[].class, long.class, boolean.class, boolean.class, boolean.class);
		c.setAccessible(true);
		var made = MethodHandles.lookup().unreflectConstructor(c);
		map = made.asType(made.type().changeReturnType(Object.class));
		region = Distant.handle(Distant.method(real.terrain.getClass(), "regionAt", int.class, int.class));
		rock = Distant.handle(Distant.method(surface, "rockTop", regionMap, int.class, int.class));
		water = Distant.handle(Distant.method(regionMap, "waterAt", int.class, int.class));
		skin = Distant.handle(Distant.method(surface, "skin", regionMap, real.climate.getClass(), long.class, int.class, int.class, int.class, int.class));
		strata = Distant.handle(Distant.method(surface, "strataAt", regionMap, real.climate.getClass(), long.class, int.class, int.class, int.class, BlockState.class));
		block = Distant.handle(Distant.method(surface, "ground", BlockState.class, int.class, int.class, int.class, int.class, int.class));
		biome = Distant.handle(Distant.method(real.source.getClass(), "resolve", real.world.getClass(), regionMap, int.class, int.class));

		var old = get(real.terrain, "hydrology");
		var l = hydrology.getDeclaredConstructor(long.class, heights, loader.loadClass(MAPS + "GlacialValley"), config.getClass());
		l.setAccessible(true);
		lakes = l.newInstance(seed, rough(loader, heights, field), get(old, "valley"), config);
		expanded = get(lakes, "expanded");
		widen(lakes, "basins", 4096);
		if (expanded != null) {
			widen(expanded, "riftLakes", 4096);
			widen(expanded, "majorLakes", 512);
			widen(expanded, "megaLakes", 128);
		}
		quick = World.of(twin(real.source));
		set(quick.terrain, "hydrology", lakes);
		widen(quick.terrain, "cache", 1024);
		var g = gen.getClass().getDeclaredConstructor(real.source.getClass());
		g.setAccessible(true);
		quickGen = (ChunkGenerator) g.newInstance(quick.source);
		decorate = Distant.handle(Distant.method(loader.loadClass(MOD + "minecraft.AlpinaVegetation"), "decorate", WorldGenLevel.class, ChunkPos.class, StructureManager.class, gen.getClass(), real.world.getClass()));
		var sites = loader.loadClass(MOD + "minecraft.StructureSites");
		reject = Distant.handle(Distant.method(sites, "reject", StructureStart.class, real.terrain.getClass()));
		grade = Distant.handle(Distant.method(sites, "grade", ChunkPos.class, StructureManager.class, int[].class));
		waterTints = tints(loader);
		bare = World.of(twin(real.source));
		// Groves only grow low down, so on this land there are none.
		var builder = loader.loadClass(MAPS + "RegionCache$Builder");
		set(bare.terrain, "cache", cache(get(bare.terrain, "cache"), 64, Proxy.newProxyInstance(loader, new Class<?>[]{builder}, (me, m, a) -> {
			if (!m.getName().equals("build")) return plain(me, m, a);
			var h = new float[16];
			java.util.Arrays.fill(h, 300);
			return map((int) a[0] * REGION - REGION, (int) a[1] * REGION - REGION, REGION, 4, h, new short[16]);
		})));
	}

	/** Lakes of this mod are not coloured by their biome. */
	private static int[] tints(ClassLoader loader) {
		try {
			Field f = loader.loadClass(MOD + "minecraft.LakeWaterColor").getDeclaredField("DEPTH_COLORS");
			f.setAccessible(true);
			return ((int[]) f.get(null)).clone();
		} catch (Exception | LinkageError e) {
			return new int[0];
		}
	}

	@Override public int waterTint(int depth) { return waterTints.length == 0 ? -1 : waterTints[Math.clamp(depth, 0, waterTints.length - 1)] & 0xFFFFFF; }

	@Override public boolean grows(Holder<Biome> biome) {
		String n = biome.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
		return !n.startsWith("lake_") && !n.contains("peaks") && !n.contains("river");
	}

	@Override public ChunkGenerator builder(boolean exact) { return exact ? gen : quickGen; }

	@Override public boolean rejects(StructureStart start, boolean exact) {
		try {
			return (boolean) reject.invokeExact(start, (exact ? real : quick).terrain);
		} catch (Throwable e) {
			throw failed(e);
		}
	}

	@Override public void grade(int cx, int cz, java.util.List<Buildings.Site> sites, int[] rock) {
		try {
			grade.invokeExact(new ChunkPos(cx, cz), (StructureManager) new Buildings.Known(null, sites), rock);
		} catch (Throwable e) {
			throw failed(e);
		}
	}

	@Override public void plant(WorldGenLevel level, int cx, int cz, boolean exact, java.util.List<Buildings.Site> near) {
		if (bald) return;
		try {
			decorate.invokeExact(level, new ChunkPos(cx, cz), (StructureManager) new Buildings.Known(level, near), (Object) (exact ? gen : quickGen), (exact ? real : quick).world);
		} catch (Throwable e) {
			for (Throwable c = e; c != null; c = c.getCause()) if (c instanceof java.util.concurrent.CancellationException x) throw x;
			SeedHorizon.LOG.warn("The trees of Terra Alpina cannot be shown from afar", e);
			bald = true;
		}
	}

	private static Field field(Object of, String name) throws Exception {
		Field f = of.getClass().getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	private static Object get(Object of, String name) throws Exception { return field(of, name).get(of); }

	private static void set(Object of, String name, Object to) throws Exception { field(of, name).set(of, to); }

	private static Object cache(Object like, int capacity, Object builder) throws Exception {
		var c = like.getClass().getDeclaredConstructors()[0];
		c.setAccessible(true);
		return c.newInstance(capacity, builder);
	}

	/** The mod only remembers what is near the player. */
	private static void widen(Object of, String name, int capacity) throws Exception {
		var c = get(of, name);
		set(of, name, cache(c, capacity, get(c, "builder")));
	}

	/** Another source of biomes just like that one, with nothing remembered yet. */
	private static Object twin(Object source) throws Exception {
		Constructor<?> c = source.getClass().getDeclaredConstructors()[0];
		c.setAccessible(true);
		var config = get(source, "config");
		var with = new java.util.ArrayList<Object>(java.util.List.of(Distant.call(config, "quality"), Distant.call(config, "cacheRegions"), Distant.call(config, "generation")));
		// What it was made from is kept in fields of the same order.
		for (Field f : source.getClass().getDeclaredFields()) {
			if (Modifier.isStatic(f.getModifiers()) || f.getType() != Holder.class && f.getType() != java.util.Optional.class) continue;
			f.setAccessible(true);
			with.add(f.get(source));
		}
		var twin = c.newInstance(with.toArray());
		Method bind = Distant.method(source.getClass(), "bind", long.class);
		bind.invoke(twin, (long) Distant.call(Distant.call(source, "world"), "seed"));
		return twin;
	}

	private static Object plain(Object me, Method m, Object[] a) {
		return switch (m.getName()) {
			case "equals" -> me == a[0];
			case "hashCode" -> System.identityHashCode(me);
			default -> "SeedHorizon";
		};
	}

	/** The mountains for lakes: places for them are looked for on the real ones, but a lake is filled on a coarse map without rain. */
	private Object rough(ClassLoader loader, Class<?> area, Class<?> field) {
		// Both at once, as one of the two is hidden and has to be in the same package.
		var both = new Class<?>[]{area, field};
		return Proxy.newProxyInstance(loader, both, (me, m, a) -> {
			if (m.getName().equals("finishGrid")) {
				finish.invokeExact(mountains, (int) a[0], (int) a[1], (int) a[2], (int) a[3], (float[]) a[4]);
				return null;
			}
			if (!m.getName().equals("forArea")) return plain(me, m, a);
			int x0 = (int) a[0], z0 = (int) a[1], w = (int) a[2] - x0;
			if (w == MAJOR / 2 || w == MAJOR || w == MEGA) return (Object) this.area.invokeExact(mountains, x0, z0, (int) a[2], (int) a[3]);
			if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
			int ox = Math.floorDiv(x0, ROUGH) * ROUGH, oz = Math.floorDiv(z0, ROUGH) * ROUGH, n = w / ROUGH + 3;
			var h = new float[n * n];
			sample.invokeExact(mountains, ox, oz, ROUGH, n, h);
			return Proxy.newProxyInstance(loader, both, (me2, m2, b) -> {
				if (!m2.getName().equals("elevation")) return plain(me2, m2, b);
				int x = (int) b[0] - ox, z = (int) b[1] - oz, i = z / ROUGH * n + x / ROUGH;
				float fx = x % ROUGH / (float) ROUGH, fz = z % ROUGH / (float) ROUGH;
				return (double) ((h[i] * (1 - fx) + h[i + 1] * fx) * (1 - fz) + (h[i + n] * (1 - fx) + h[i + n + 1] * fx) * fz);
			});
		});
	}

	private Object map(int x, int z, int gap, int n, float[] height, short[] wet) throws Throwable { return (Object) map.invokeExact(x, z, gap, n, height, wet, seed, generation >= 6, generation >= 16, generation >= 17); }

	@Override public boolean near() { return true; }

	@Override public boolean slow() { return true; }

	@Override public boolean caverns() { return true; }

	@Override public boolean plants() { return true; }

	@Override public Distant.Land rough(int x0, int z0, int n) { return pieces(quick, x0, z0, n); }

	@Override public Distant.Land land(int x0, int z0, int step, int nx, boolean draft) {
		if (broken) return null;
		if (step < 8) return pieces(draft ? quick : real, x0, z0, nx * step);
		// As fine as the mod itself where that can be seen. Rain leaves its marks in the same way only on about the same grid.
		int gap = step <= 16 ? 8 : step <= 64 ? 16 : step <= 512 ? step / 2 : step, x = (Math.floorDiv(x0, gap) - 3) * gap, z = (Math.floorDiv(z0, gap) - 3) * gap, n = (nx * step) / gap + 8;
		try {
			float[] height;
			var wet = new short[n * n];
			if (gap <= 16) height = (float[]) eroded.invokeExact(mountains, x, z, gap, n, passes);
			else {
				height = new float[n * n];
				if (step < 2048) sample.invokeExact(mountains, x, z, gap, n, height);
				else points(x, z, gap, n, height);
				finish.invokeExact(mountains, x, z, gap, n, height);
			}
			if (!draft) carve(x, z, gap, n, height, wet, step);
			return new Piece(draft || step > 32 ? bare : quick, map(x, z, gap, n, height, wet));
		} catch (java.util.concurrent.CancellationException e) {
			throw e;
		} catch (Throwable e) {
			throw failed(e);
		}
	}

	/** So far apart that all mountains in between would be looked at for nothing. */
	private void points(int x, int z, int gap, int n, float[] height) throws Throwable {
		for (int j = 0; j < n; j += 2) {
			if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
			for (int i = 0; i < n; i += 2) {
				int px = x + i * gap, pz = z + j * gap;
				Object f = (Object) area.invokeExact(mountains, px, pz, px, pz);
				height[j * n + i] = (float) (double) elevation.invokeExact(f, px, pz);
			}
			for (int i = 1; i < n; i += 2) height[j * n + i] = i + 1 < n ? (height[j * n + i - 1] + height[j * n + i + 1]) / 2 : height[j * n + i - 1];
		}
		for (int j = 1; j < n; j += 2) for (int i = 0; i < n; i++) height[j * n + i] = j + 1 < n ? (height[(j - 1) * n + i] + height[(j + 1) * n + i]) / 2 : height[(j - 1) * n + i];
	}

	private void carve(int x, int z, int gap, int n, float[] height, short[] wet, int step) throws Throwable {
		if (step <= 64) {
			carve.invokeExact(lakes, x, z, gap, n, height, wet);
			return;
		}
		if (expanded == null || step > 512) return;
		// Smaller lakes than these cover no more than a cell or two.
		for (int side = MEGA; side >= (step <= 256 ? MAJOR : MEGA); side /= 2) {
			int end = (n - 1) * gap;
			for (int cz = Math.floorDiv(z, side); cz <= Math.floorDiv(z + end, side); cz++) for (int cx = Math.floorDiv(x, side); cx <= Math.floorDiv(x + end, side); cx++) {
				if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
				Object b = side == MEGA ? (Object) mega.invokeExact(expanded, cx, cz) : (Object) major.invokeExact(expanded, cx, cz), l = (Object) lake.invokeExact(b);
				copy.invokeExact(l, x, z, gap, n, height, wet);
			}
		}
	}

	private RuntimeException failed(Throwable e) {
		// Lakes are waited for by others, who then get it wrapped.
		for (Throwable c = e; c != null; c = c.getCause()) if (c instanceof java.util.concurrent.CancellationException x) return x;
		if (!broken) SeedHorizon.LOG.warn("The quick way to the land of Terra Alpina does not work", e);
		broken = true;
		return e instanceof RuntimeException r ? r : new IllegalStateException(e);
	}

	/** Land out of the pieces a world keeps, to the block. */
	private Distant.Land pieces(World w, int x0, int z0, int size) {
		int rx = Math.floorDiv(x0, REGION), rz = Math.floorDiv(z0, REGION), n = Math.floorDiv(x0 + size - 1, REGION) - rx + 1, nz = Math.floorDiv(z0 + size - 1, REGION) - rz + 1;
		var all = new Piece[n * nz];
		for (int i = 0; i < all.length; i++) {
			if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
			try {
				all[i] = new Piece(w, (Object) region.invokeExact(w.terrain, (rx + i % n) * REGION, (rz + i / n) * REGION));
			} catch (Throwable e) {
				throw failed(e);
			}
		}
		if (all.length == 1) return all[0];
		return new Distant.Land() {
			private Piece at(int x, int z) { return all[((z >> 9) - rz) * n + (x >> 9) - rx]; }

			@Override public int rock(int x, int z) { return at(x, z).rock(x, z); }
			@Override public int water(int x, int z) { return at(x, z).water(x, z); }
			@Override public BlockState top(int x, int z, int rock, int water) { return at(x, z).top(x, z, rock, water); }
			@Override public Holder<Biome> biome(int x, int z) { return at(x, z).biome(x, z); }
		};
	}

	private final class Piece implements Distant.Land {
		private final World world;
		private final Object map;

		private Piece(World world, Object map) {
			this.world = world;
			this.map = map;
		}

		@Override public int rock(int x, int z) {
			try {
				return (int) rock.invokeExact(map, x, z);
			} catch (Throwable e) {
				throw failed(e);
			}
		}

		@Override public int water(int x, int z) {
			try {
				return (int) water.invokeExact(map, x, z);
			} catch (Throwable e) {
				throw failed(e);
			}
		}

		@Override public BlockState top(int x, int z, int rock, int water) {
			try {
				var s = (BlockState) skin.invokeExact(map, world.climate, seed, x, z, rock, water);
				// Bare rock lies in layers.
				int layers = (int) strata.invokeExact(map, world.climate, seed, x, z, rock, s);
				return (BlockState) block.invokeExact(s, 0, rock, 0, -64, layers);
			} catch (Throwable e) {
				throw failed(e);
			}
		}

		@Override public Holder<Biome> biome(int x, int z) {
			try {
				// The mod asks in the middle of the squares of four blocks that share one.
				return (Holder<Biome>) biome.invokeExact(world.source, world.world, map, (x & ~3) + 2, (z & ~3) + 2);
			} catch (Throwable e) {
				throw failed(e);
			}
		}
	}
}
