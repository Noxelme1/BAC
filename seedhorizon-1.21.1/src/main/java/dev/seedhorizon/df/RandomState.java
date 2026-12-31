package dev.seedhorizon.df;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/** The noise of a world, with the ways newer versions of the game have to ask for it. */
public final class RandomState {
	/** The game's own. */
	public final net.minecraft.world.level.levelgen.RandomState mc;
	public final PositionalRandomFactory random;
	private final long seed;
	/** Null for worlds that are not made of noise. */
	private final NoiseGeneratorSettings settings;
	private volatile Map<DensityFunction, DensitySampler> samplers = new IdentityHashMap<>();
	private final Map<DensityFunction, DensityFunction> wired = new HashMap<>();
	private int ids;

	public RandomState(net.minecraft.world.level.levelgen.RandomState mc, long seed, NoiseGeneratorSettings settings) {
		this.mc = mc;
		this.seed = seed;
		this.settings = settings;
		random = mc.random;
		diffused = diffused(settings);
		for (var i : mc.getClass().getInterfaces()) if (i.getName().contains("terraforged")) try {
			fills = i.getMethod("wrap", DensityFunction.class);
		} catch (NoSuchMethodException e) {
			// Another one of its interfaces.
		}
	}

	/** Null without Terrain Diffusion. */
	private Diffused diffused;

	private Diffused diffused(NoiseGeneratorSettings settings) {
		if (settings == null) return null;
		var f = settings.noiseRouter().finalDensity();
		if (f instanceof DensityFunctions.HolderHolder h) f = h.function().value();
		if (!Diffused.is(f)) return null;
		try {
			return new Diffused(f);
		} catch (ReflectiveOperationException e) {
			// Without its coarse map every far tile would keep the graphics card busy for minutes.
			throw new IllegalStateException("Another version of Terrain Diffusion", e);
		}
	}

	/** Whether land far away is only known roughly. */
	public boolean coarse() { return diffused != null; }

	/** Tells whether this thread works on land close by, and returns what it was before. */
	public boolean near(boolean near) { return diffused != null && Diffused.near(near); }

	/** The function that says where the ground is about. */
	public DensityFunction guide(DensityFunction named, DensityFunction density) { return diffused == null ? named : density; }

	public static RandomState create(HolderGetter<NormalNoise.NoiseParameters> noises, long seed, NoiseGeneratorSettings settings, boolean noise) {
		var overworld = overworld();
		if (overworld != null) overworld.set(true);
		try {
			return new RandomState(net.minecraft.world.level.levelgen.RandomState.create(settings, noises, seed), seed, noise ? settings : null);
		} finally {
			if (overworld != null) overworld.remove();
		}
	}

	public SurfaceSystem materialSystem() { return mc.surfaceSystem(); }
	public NormalNoise getOrCreateNoise(ResourceKey<NormalNoise.NoiseParameters> key) { return mc.getOrCreateNoise(key); }
	public PositionalRandomFactory getOrCreateRandomFactory(ResourceLocation id) { return mc.getOrCreateRandomFactory(id); }

	public DensitySampler getSampler(DensityFunction f) {
		var s = samplers.get(f);
		return s != null ? s : add(f);
	}

	private synchronized DensitySampler add(DensityFunction f) {
		var s = samplers.get(f);
		if (s != null) return s;
		var next = new IdentityHashMap<>(samplers);
		next.put(f, s = new DensitySampler(f.mapAll(wiring)));
		samplers = next;
		return s;
	}

	/** ReTerraForged and what came after it leave holes in the functions, and put into the game's noise what fills them. */
	private java.lang.reflect.Method fills;

	/** FreeTerraForged only fills the holes for a world that is just being opened as the overworld. Null without it. */
	@SuppressWarnings("unchecked")
	private static ThreadLocal<Boolean> overworld() {
		for (var i : net.minecraft.world.level.levelgen.RandomState.class.getInterfaces()) if (i.getName().contains("terraforged")) try {
			return (ThreadLocal<Boolean>) i.getClassLoader().loadClass(i.getPackageName() + ".FTFWorldGenContext").getField("IS_VANILLA_OVERWORLD").get(null);
		} catch (ReflectiveOperationException e) {
			// ReTerraForged itself always does.
		}
		return null;
	}

	/** Like the game does for the noise of its own world. */
	public RandomState filled(net.minecraft.core.RegistryAccess registries) {
		if (fills != null) try {
			fills.getDeclaringClass().getMethod("initialize", net.minecraft.core.RegistryAccess.class).invoke(mc, registries);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		return this;
	}

	private Object context() {
		try {
			return fills.getDeclaringClass().getMethod("generatorContext").invoke(mc);
		} catch (ReflectiveOperationException e) {
			return null;
		}
	}

	private DensityFunction filled(DensityFunction f) {
		try {
			return Eroded.of((DensityFunction) fills.invoke(mc, f), this::context);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Puts the noise of this world into functions, like the game does when a world is opened. */
	private final DensityFunction.Visitor wiring = new DensityFunction.Visitor() {
		@Override public DensityFunction apply(DensityFunction f) {
			if (f instanceof DensityFunctions.HolderHolder h) return h.function().value();
			var known = wired.get(f);
			if (known == null) wired.put(f, known = wire(f));
			return known;
		}

		private DensityFunction wire(DensityFunction f) {
			boolean old = settings != null && settings.useLegacyRandomSource();
			if (fills != null && f.getClass().getPackageName().contains("terraforged")) return filled(f);
			if (diffused != null && Diffused.is(f)) return diffused;
			if (f instanceof BlendedNoise b) return b.withNewRandom(old ? new LegacyRandomSource(seed) : random.fromHashOf(ResourceLocation.withDefaultNamespace("terrain")));
			if (f instanceof DensityFunctions.EndIslandDensityFunction) return new DensityFunctions.EndIslandDensityFunction(seed);
			if (f instanceof DensityFunctions.Marker m) return new Cached(ids++, m.type(), m.wrapped(), settings == null ? 4 : settings.noiseSettings().getCellWidth(), settings == null ? 8 : settings.noiseSettings().getCellHeight());
			return f;
		}

		@Override public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder n) {
			var data = n.noiseData();
			if (settings != null && settings.useLegacyRandomSource()) {
				if (data.is(Noises.TEMPERATURE)) return new DensityFunction.NoiseHolder(data, NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(seed), new NormalNoise.NoiseParameters(-7, 1, 1)));
				if (data.is(Noises.VEGETATION)) return new DensityFunction.NoiseHolder(data, NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(seed + 1), new NormalNoise.NoiseParameters(-7, 1, 1)));
				if (data.is(Noises.SHIFT)) return new DensityFunction.NoiseHolder(data, NormalNoise.create(random.fromHashOf(Noises.SHIFT.location()), new NormalNoise.NoiseParameters(0, 0)));
			}
			return new DensityFunction.NoiseHolder(data, mc.getOrCreateNoise(data.unwrapKey().orElseThrow()));
		}
	};

	public float sampleBlockValueUncached(DensityFunction f, int x, int y, int z) { return getSampler(f).at(x, y, z); }

	public record Climate(DensitySampler temperature, DensitySampler humidity, DensitySampler continentalness, DensitySampler erosion, DensitySampler weirdness) {}

	public Climate climate() {
		var r = settings.noiseRouter();
		return new Climate(getSampler(r.temperature()), getSampler(r.vegetation()), getSampler(r.continents()), getSampler(r.erosion()), getSampler(r.ridges()));
	}

	private volatile net.minecraft.world.level.biome.Climate.Sampler sampler;

	/** The climate as chunks get it: with one value for a square of 4 blocks where the functions say so, which the game's own sampler leaves out. */
	public net.minecraft.world.level.biome.Climate.Sampler sampler() {
		if (settings == null) return mc.sampler();
		if (sampler == null) {
			var c = climate();
			var depth = getSampler(settings.noiseRouter().depth());
			sampler = new net.minecraft.world.level.biome.Climate.Sampler(c.temperature().f(), c.humidity().f(), c.continentalness().f(), c.erosion().f(), depth.f(), c.weirdness().f(), mc.sampler().spawnTarget());
		}
		return sampler;
	}

	/** Biomes by quarters of 4 blocks, straight from the game. */
	public BiomeManager.NoiseBiomeSource biomes(BiomeSource source) {
		if (diffused != null && source.getClass().getSimpleName().equals("TerrainDiffusionBiomeSource")) return diffused.biomes(source);
		// Others add to the game's sampler what theirs needs, like the seed for the End.
		// The one of Lithostitched only changes what the climate leads to.
		if (!(source instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource) && !source.getClass().getSimpleName().equals("InjectorBiomeSource")) return (x, y, z) -> source.getNoiseBiome(x, y, z, mc.sampler());
		var s = sampler();
		if (upright == null) upright = upright(s);
		if (!upright) return (x, y, z) -> source.getNoiseBiome(x, y, z, s);
		var columns = new net.minecraft.world.level.biome.Climate.Sampler(new Column(s.temperature(), false), new Column(s.humidity(), false), new Column(s.continentalness(), false), new Column(s.erosion(), false), new Column(s.depth(), true), new Column(s.weirdness(), false), s.spawnTarget());
		return (x, y, z) -> source.getNoiseBiome(x, y, z, columns);
	}

	/** Whether only depth changes with the height, and evenly. */
	private volatile Boolean upright;

	private static boolean upright(net.minecraft.world.level.biome.Climate.Sampler s) {
		for (int k = 0; k < 24; k++) {
			int x = (int) (k * 0x9E3779B1L % 40000) & ~3, z = (int) (k * 0x85EBCA77L % 40000) & ~3;
			for (var f : List.of(s.temperature(), s.humidity(), s.continentalness(), s.erosion(), s.weirdness()))
				if (at(f, x, LOW, z) != at(f, x, HIGH, z) || at(f, x, LOW, z) != at(f, x, 60, z)) return false;
			double a = at(s.depth(), x, LOW, z), b = at(s.depth(), x, HIGH, z);
			for (int y : new int[]{-8, 60, 132}) if (Math.abs(at(s.depth(), x, y, z) - a - (b - a) * (y - LOW) / (HIGH - LOW)) > 1e-5) return false;
		}
		return true;
	}

	private static final int LOW = -64, HIGH = 256;

	private static double at(DensityFunction f, int x, int y, int z) { return f.compute(new DensityFunction.SinglePointContext(x, y, z)); }

	/** Keeps the last column: who asks for one height mostly asks for the next one, too. Threads may share it, as what is kept never changes. */
	private static final class Column implements DensityFunction.SimpleFunction {
		private record Known(int x, int z, double low, double high) {}
		private final DensityFunction f;
		private final boolean slopes;
		private Known last;

		Column(DensityFunction f, boolean slopes) {
			this.f = f;
			this.slopes = slopes;
		}

		@Override public double compute(DensityFunction.FunctionContext c) {
			var k = last;
			int x = c.blockX(), z = c.blockZ();
			if (k == null || k.x != x || k.z != z) {
				double low = at(f, x, LOW, z);
				last = k = new Known(x, z, low, slopes ? at(f, x, HIGH, z) : low);
			}
			return slopes ? k.low + (k.high - k.low) * (c.blockY() - LOW) / (HIGH - LOW) : k.low;
		}

		@Override public double minValue() { return f.minValue(); }
		@Override public double maxValue() { return f.maxValue(); }
		@Override public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
	}

	/** Ground water of a square of 64 blocks. For one thread. */
	public Aquifer aquifer(int x, int z, Aquifer.FluidPicker fluids) {
		var noise = settings.noiseSettings();
		var corner = new ChunkPos(x >> 4, z >> 4) {
			@Override public int getMaxBlockX() { return getMinBlockX() + 63; }
			@Override public int getMaxBlockZ() { return getMinBlockZ() + 63; }
		};
		return Aquifer.create(new Surfaces(x, z, fluids), corner, mc.router(), mc.aquiferRandom(), noise.minY(), noise.height(), fluids);
	}

	private static final int FAR = 1 << 14;
	/** Where the ground is about, by quarters of 4 blocks. Neighbouring squares ask for the same places. */
	private final ThreadLocal<it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap> surfaces = ThreadLocal.withInitial(it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap::new);

	/** Knows nothing but where the ground is about, which is all that ground water asks for. */
	private final class Surfaces extends NoiseChunk {
		Surfaces(int x, int z, Aquifer.FluidPicker fluids) {
			super(1, empty(), x, z, settings.noiseSettings(), DensityFunctions.BeardifierMarker.INSTANCE, dry(settings), fluids, Blender.empty());
		}

		@Override public int preliminarySurfaceLevel(int x, int z) {
			x &= ~3;
			z &= ~3;
			var known = surfaces.get();
			long k = ChunkPos.asLong(x >> 2, z >> 2);
			if (known.containsKey(k)) return known.get(k);
			if (known.size() > FAR) known.clear();
			var noise = settings.noiseSettings();
			int h = noise.getCellHeight(), n = noise.height() / h, y = Integer.MAX_VALUE;
			var f = getSampler(settings.noiseRouter().initialDensityWithoutJaggedness()).f();
			var v = new DensityVolume(1, n + 1, 1, x, noise.minY(), z, 1, h, 1);
			for (int i = n; i >= 0; i--) if (f.compute(v.at(0, i, 0)) > .390625) {
				y = noise.minY() + i * h;
				break;
			}
			known.put(k, y);
			return y;
		}
	}

	private volatile NoiseGeneratorSettings dry;

	/** Without any land, as setting that up takes far longer than what is asked for. */
	private volatile net.minecraft.world.level.levelgen.RandomState empty;

	private net.minecraft.world.level.levelgen.RandomState empty() {
		if (empty == null) empty = net.minecraft.world.level.levelgen.RandomState.create(dry(settings), mc.noises, seed);
		return empty;
	}

	private NoiseGeneratorSettings dry(NoiseGeneratorSettings s) {
		var o = DensityFunctions.zero();
		if (dry == null) dry = new NoiseGeneratorSettings(s.noiseSettings(), s.defaultBlock(), s.defaultFluid(), new NoiseRouter(o, o, o, o, o, o, o, o, o, o, o, o, o, o, o), s.surfaceRule(), List.of(), s.seaLevel(), true, false, false, s.useLegacyRandomSource());
		return dry;
	}

	/** Everything a function is made of. */
	public static void collect(Object o, Set<DensityFunction> parts) {
		if (o instanceof DensityFunctions.HolderHolder h) o = h.function().value();
		if (o instanceof Holder<?> h) o = h.value();
		if (o instanceof List<?> l) {
			for (var e : l) collect(e, parts);
			return;
		}
		if (o instanceof DensityFunction f && !parts.add(f) || !(o instanceof Record)) return;
		// By type, as the names are others in the finished game.
		if (!(o instanceof DensityFunction || o instanceof net.minecraft.util.CubicSpline<?, ?> || o instanceof DensityFunctions.Spline.Coordinate)) return;
		for (var c : o.getClass().getRecordComponents()) try {
			var a = c.getAccessor();
			a.setAccessible(true);
			collect(a.invoke(o), parts);
		} catch (ReflectiveOperationException | RuntimeException e) {
			dev.seedhorizon.SeedHorizon.LOG.debug("Cannot look into {}", o.getClass(), e);
		}
	}

	public static Set<DensityFunction> nothing() { return Collections.newSetFromMap(new IdentityHashMap<>()); }
}
