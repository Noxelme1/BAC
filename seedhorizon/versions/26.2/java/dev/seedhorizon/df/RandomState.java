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
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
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
	}

	public static RandomState create(HolderGetter<NormalNoise.NoiseParameters> noises, long seed, NoiseGeneratorSettings settings, boolean noise) {
		return new RandomState(net.minecraft.world.level.levelgen.RandomState.create(settings, noises, seed), seed, noise ? settings : null);
	}

	public SurfaceSystem materialSystem() { return mc.surfaceSystem(); }
	public NormalNoise getOrCreateNoise(ResourceKey<NormalNoise.NoiseParameters> key) { return mc.getOrCreateNoise(key); }
	public PositionalRandomFactory getOrCreateRandomFactory(Identifier id) { return mc.getOrCreateRandomFactory(id); }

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
			if (f instanceof BlendedNoise b) return b.withNewRandom(old ? new LegacyRandomSource(seed) : random.fromHashOf(Identifier.withDefaultNamespace("terrain")));
			if (f instanceof DensityFunctions.EndIslandDensityFunction) return new DensityFunctions.EndIslandDensityFunction(seed);
			if (f instanceof DensityFunctions.Marker m) return new Cached(ids++, m.type(), m.wrapped(), settings == null ? 4 : settings.noiseSettings().getCellWidth(), settings == null ? 8 : settings.noiseSettings().getCellHeight());
			return f;
		}

		@Override public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder n) {
			var data = n.noiseData();
			if (settings != null && settings.useLegacyRandomSource()) {
				if (data.is(Noises.TEMPERATURE)) return new DensityFunction.NoiseHolder(data, NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(seed), new NormalNoise.NoiseParameters(-7, 1, 1)));
				if (data.is(Noises.VEGETATION)) return new DensityFunction.NoiseHolder(data, NormalNoise.createLegacyNetherBiome(new LegacyRandomSource(seed + 1), new NormalNoise.NoiseParameters(-7, 1, 1)));
				if (data.is(Noises.SHIFT)) return new DensityFunction.NoiseHolder(data, NormalNoise.create(random.fromHashOf(Noises.SHIFT.identifier()), new NormalNoise.NoiseParameters(0, 0)));
			}
			return new DensityFunction.NoiseHolder(data, mc.getOrCreateNoise(data.unwrapKey().orElseThrow()));
		}
	};

	public float sampleBlockValueUncached(DensityFunction f, int x, int y, int z) { return getSampler(f).at(x, y, z); }

	public record Flat(DensitySampler temperature, DensitySampler humidity, DensitySampler continentalness, DensitySampler erosion, DensitySampler weirdness) {}

	public Flat climate() {
		var r = settings.noiseRouter();
		return new Flat(getSampler(r.temperature()), getSampler(r.vegetation()), getSampler(r.continents()), getSampler(r.erosion()), getSampler(r.ridges()));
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
		// Others add to the game's sampler what theirs needs, like the seed for the End.
		// The one of Lithostitched only changes what the climate leads to.
		if (!(source instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource) && !source.getClass().getSimpleName().equals("InjectorBiomeSource")) return (x, y, z) -> source.getNoiseBiome(x, y, z, mc.sampler());
		var s = sampler();
		if (upright == null) upright = upright(s);
		if (!upright) return (x, y, z) -> source.getNoiseBiome(x, y, z, s);
		var columns = new Climate.Sampler(new Column(s.temperature(), false), new Column(s.humidity(), false), new Column(s.continentalness(), false), new Column(s.erosion(), false), new Column(s.depth(), true), new Column(s.weirdness(), false), s.spawnTarget());
		return (x, y, z) -> source.getNoiseBiome(x, y, z, columns);
	}

	/** Whether only depth changes with the height, and evenly. */
	private volatile Boolean upright;

	private static boolean upright(Climate.Sampler s) {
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

	/** Ground water of a square of 64 blocks, which this version only knows for single chunks. For one thread. */
	public Aquifer aquifer(int x, int z, Aquifer.FluidPicker fluids) {
		var noise = settings.noiseSettings();
		var parts = new Aquifer[16];
		var surfaces = new Surfaces(x, z, fluids);
		return new Aquifer() {
			private Aquifer last;

			@Override public net.minecraft.world.level.block.state.BlockState computeSubstance(DensityFunction.FunctionContext at, double density) {
				int cx = at.blockX() >> 4, cz = at.blockZ() >> 4, i = (cz & 3) << 2 | cx & 3;
				last = parts[i];
				if (last == null) last = parts[i] = Aquifer.create(surfaces, new ChunkPos(cx, cz), mc.router(), mc.aquiferRandom(), noise.minY(), noise.height(), fluids);
				return last.computeSubstance(at, density);
			}

			@Override public boolean shouldScheduleFluidUpdate() { return last != null && last.shouldScheduleFluidUpdate(); }
		};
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
			long k = ChunkPos.pack(x >> 2, z >> 2);
			if (known.containsKey(k)) return known.get(k);
			if (known.size() > FAR) known.clear();
			int y = net.minecraft.util.Mth.floor(getSampler(settings.noiseRouter().preliminarySurfaceLevel()).f().compute(new DensityFunction.SinglePointContext(x, 0, z)));
			known.put(k, y);
			return y;
		}
	}

	/** Without any land, as setting that up takes far longer than what is asked for. */
	private volatile net.minecraft.world.level.levelgen.RandomState empty;

	private net.minecraft.world.level.levelgen.RandomState empty() {
		if (empty == null) empty = net.minecraft.world.level.levelgen.RandomState.create(dry(settings), mc.noises, seed);
		return empty;
	}

	private volatile NoiseGeneratorSettings dry;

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
		if (o instanceof DensityFunction f && !parts.add(f)) return;
		if (o instanceof DensityFunctions.Spline s) o = s.spline();
		if (!(o instanceof Record)) return;
		if (!(o instanceof DensityFunction) && !o.getClass().getName().contains("Spline")) return;
		for (var c : o.getClass().getRecordComponents()) try {
			var a = c.getAccessor();
			a.setAccessible(true);
			collect(a.invoke(o), parts);
		} catch (ReflectiveOperationException | RuntimeException e) {
			dev.seedhorizon.SeedHorizon.LOG.debug("Cannot look into {}", o.getClass(), e);
		}
	}

	public static Set<DensityFunction> nothing() { return Collections.newSetFromMap(new IdentityHashMap<>()); }

	/** These three are for Terrain Diffusion, which only exists for older versions. */
	public boolean coarse() { return false; }
	public boolean near(boolean near) { return false; }
	public DensityFunction guide(DensityFunction named, DensityFunction density) { return named; }
}
