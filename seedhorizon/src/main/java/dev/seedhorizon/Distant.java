package dev.seedhorizon;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;

/** Generators that work every column out on its own are slow from afar. Some mods have a coarser way as well, which is used through this. */
interface Distant {
	/** A grid of nx x nx columns, step blocks apart. draft: only until there is time for a better one. Null if that does not work any more. */
	Land land(int x0, int z0, int step, int nx, boolean draft);

	/** Whether a draft is so much quicker that far tiles should start with one as well. */
	default boolean slow() { return false; }

	/** Whether this knows as much about single blocks as the generator, or more. */
	boolean near();

	/** Every block of a square for the trees far away, where a rough idea of the ground is enough. */
	default Land rough(int x0, int z0, int n) { return land(x0, z0, 1, n, false); }

	/** Whether plant() does anything. */
	default boolean plants() { return false; }

	/** Sets the plants of a chunk that the mod does not leave to the game. exact: on the ground as it really is. */
	default void plant(net.minecraft.world.level.WorldGenLevel level, int cx, int cz, boolean exact, java.util.List<Buildings.Site> near) {}

	/** What to ask for villages and the like, or null if they cannot be known from afar. exact: on the ground as it really is. */
	default ChunkGenerator builder(boolean exact) { return null; }

	/** Whether the mod tears a structure down again because the place does not suit it. */
	default boolean rejects(net.minecraft.world.level.levelgen.structure.StructureStart start, boolean exact) { return false; }

	/** Levels the highest rocks of a chunk, 256 of them, for the houses that touch it. */
	default void grade(int cx, int cz, java.util.List<Buildings.Site> sites, int[] rock) {}

	/** Whether it sets some in this biome that can be seen from far away. */
	default boolean grows(Holder<Biome> biome) { return false; }

	/** Whether there are wide caves right below the mountains, but no land that floats. */
	default boolean caverns() { return false; }

	/** Tint of water that deep, or -1 to leave that to the biome. */
	default int waterTint(int depth) { return -1; }

	interface Land {
		/** The highest rock of a column. */
		int rock(int x, int z);

		/** The highest water of a column; below the rock if it is dry. */
		int water(int x, int z);

		BlockState top(int x, int z, int rock, int water);

		Holder<Biome> biome(int x, int z);
	}

	/** Every block between the points of a grid. */
	static Land between(Land known, int x0, int z0, int step) {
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

	/** Null for all others, and for versions of these mods that work in another way. */
	static Distant of(ChunkGenerator gen, long seed) {
		String name = gen.getClass().getName();
		try {
			if (name.equals("dev.terraalpina.minecraft.AlpinaChunkGenerator")) return new Alpina(gen);
			if (name.equals("builderb0y.bigglobe.chunkgen.BigGlobeScriptedChunkGenerator")) return new BigGlobe(gen, seed);
			if (name.equals("com.yucareux.tellus.worldgen.EarthChunkGenerator")) return new Tellus(gen);
		} catch (Exception | LinkageError e) {
			SeedHorizon.LOG.warn("This version of {} is only known column by column, so the horizon takes longer", name, e);
		}
		return null;
	}

	static Object call(Object of, String name) throws Exception { return method(of.getClass(), name).invoke(of); }

	static Method method(Class<?> of, String name, Class<?>... takes) throws Exception {
		Method m = of.getDeclaredMethod(name, takes);
		m.setAccessible(true);
		return m;
	}

	/** Without the mod's own classes in its type, so that it can be called from here. */
	static MethodHandle handle(Method m) throws Exception {
		var h = MethodHandles.lookup().unreflect(m);
		MethodType t = h.type();
		for (int i = 0; i < t.parameterCount(); i++) if (foreign(t.parameterType(i))) t = t.changeParameterType(i, Object.class);
		return h.asType(foreign(t.returnType()) ? t.changeReturnType(Object.class) : t);
	}

	private static boolean foreign(Class<?> c) { return !c.isPrimitive() && !c.isArray() && !c.getName().startsWith("net.minecraft.") && !c.getName().startsWith("java."); }
}
