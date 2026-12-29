package dev.seedhorizon;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.AbstractHugeMushroomFeature;
import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;
import net.minecraft.world.level.levelgen.feature.ChorusPlantFeature;
import net.minecraft.world.level.levelgen.feature.DiskFeature;
import net.minecraft.world.level.levelgen.feature.EndIslandFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.GeodeFeature;
import net.minecraft.world.level.levelgen.feature.IcebergFeature;
import net.minecraft.world.level.levelgen.feature.LakeFeature;
import net.minecraft.world.level.levelgen.feature.MultifaceGrowthFeature;
import net.minecraft.world.level.levelgen.feature.NoOpFeature;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;
import net.minecraft.world.level.levelgen.feature.SimpleBlockFeature;
import net.minecraft.world.level.levelgen.feature.SpikeFeature;
import net.minecraft.world.level.levelgen.feature.SpringFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.VinesFeature;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.HeightmapPlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;

/**
 * The trees a chunk will really get. Runs the game's own tree features with the seeds the game would use, but on a
 * stand-in world that only knows the terrain surface, so no chunk has to be generated. Thread safe.
 */
final class Flora {
	static final int AREA = 64;
	private static final Predicate<BlockState> SOLID = Heightmap.Types.OCEAN_FLOOR.isOpaque();

	/**
	 * Block resolution surface of 64x64 columns. gap: top of the first air below it, as far down as seen tells for each
	 * 16x16 columns. pond: top of the water where it is not the sea, NONE elsewhere, or null. land: a bit for each column that is only below the sea because something was dug there. The last three are null for the quick ground.
	 */
	record Area(short[] ground, Holder<Biome>[] biomes, Surface.Style[] styles, short[] uncut, short[] gap, short[] seen, java.util.BitSet land, short[] pond, BlockState[] covers, short[] rock) {
		/** Whether a needle or an iceberg stands on the terrain here. rock is the terrain without them, or null if there are none. */
		boolean raised(int i) { return rock != null && rock[i] != ground[i]; }
		boolean dry(int i) { return land != null && land.get(i); }
		int water(int i, int sea) { return pond == null || pond[i] == TileData.NONE ? sea : pond[i]; }
	}

	interface Ground {
		Area area(int x0, int z0);
		/** The game's surface rules for a chunk, or null if a guess from the biome will do. */
		default Skin skin(int cx, int cz) { return null; }
		/** The open blocks of a chunk below its surface, by height above the lowest one, z and x; null if nobody knows. */
		default java.util.BitSet open(int cx, int cz) { return null; }
		/** What the land is made of. */
		default BlockState rock() { return Blocks.STONE.defaultBlockState(); }
		/** Every biome in a chunk, those of caves as well. */
		Set<Holder<Biome>> all(int cx, int cz);
	}

	private final Rules world;
	private final ChunkGenerator gen;
	private final Ground source;
	private final int sea;
	private final boolean hasWater;
	private final List<FeatureSorter.StepFeatureData> steps;
	private final Set<PlacedFeature> wanted = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
	/** Sand at shores, ponds and the like, which keep trees away. */
	private final Set<PlacedFeature> soil = Collections.newSetFromMap(new IdentityHashMap<>());
	/** Villages and the like; null for none. */
	Buildings buildings;
	/** Knows plants the game does not; null for none. */
	Distant planter;
	/** Whether this is the exact ground. */
	boolean exact = true;
	/** Whether grass and flowers are planted, too. From afar nobody sees them. */
	boolean meadows = true;
	private final Shared<Area> areas;
	private final Shared<Voxels> chunks = new Shared<>(k -> grow((int) (k >> 32), (int) k, false));
	/** Exact biomes at block resolution, with the game's ragged borders. */
	final BiomeManager biomes;
	private final PalettedContainerFactory palettes;
	private final long seed;
	private volatile boolean warned;

	Flora(Rules world, ChunkGenerator gen, Ground ground, int sea, boolean hasWater) {
		this.world = world;
		this.gen = gen;
		source = ground;
		areas = new Shared<>(k -> ground.area((int) (k >> 32) * AREA, (int) k * AREA));
		this.sea = sea;
		this.hasWater = hasWater;
		seed = BiomeManager.obfuscateSeed(world.seed());
		biomes = new BiomeManager((x, y, z) -> biomeAt(x << 2, z << 2), seed);
		palettes = PalettedContainerFactory.create(world.registries());
		steps = gen.featuresPerStep.get();
		cutters = cutters();
		turning = TURNS;
		everywhere = new Shared<>(k -> ground.all((int) (k >> 32), (int) k));
		if (turning) for (var s : world.registries().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE)) houseKinds[s.step().ordinal()]++;
		for (var s : steps) for (PlacedFeature f : s.features()) if (f.getFeatures().anyMatch(h -> tall(h.value()))) wanted.add(f);
		else if (f.getFeatures().anyMatch(h -> h.value() instanceof DiskFeature || h.value() instanceof LakeFeature)) (buried(f) ? marks : soil).add(f);
		for (int s = 0; s < steps.size(); s++) {
			var data = steps.get(s);
			for (PlacedFeature f : data.features()) if (!wanted.contains(f) && !soil.contains(f) && !marks.contains(f) && strange(f)) trials.put(s << 20 | data.indexMapping().applyAsInt(f), new Trial(f));
		}
	}

	/** Patches deep down. No one ever sees them, but some mods write down there what may grow above. */
	private final Set<PlacedFeature> marks = Collections.newSetFromMap(new IdentityHashMap<>());

	/** Whether that starts at a height of its own and never looks for the ground. */
	private static boolean buried(PlacedFeature f) {
		return f.placement().stream().anyMatch(m -> m instanceof net.minecraft.world.level.levelgen.placement.HeightRangePlacement)
			&& f.placement().stream().noneMatch(m -> m instanceof HeightmapPlacement || m instanceof net.minecraft.world.level.levelgen.placement.EnvironmentScanPlacement);
	}

	/** By step << 20 | number: features that count the floors on their way down or start in the dark. For them the caves matter. */
	private final java.util.concurrent.ConcurrentHashMap<Integer, Boolean> probing = new java.util.concurrent.ConcurrentHashMap<>();

	private static boolean probes(PlacedFeature f) {
		return f.placement().stream().anyMatch(m -> m instanceof net.minecraft.world.level.levelgen.placement.CountOnEveryLayerPlacement || m instanceof net.minecraft.world.level.levelgen.placement.EnvironmentScanPlacement);
	}

	/** Plants of mods: only trying shows whether they are trees or flowers. */
	private final java.util.concurrent.ConcurrentHashMap<Integer, Trial> trials = new java.util.concurrent.ConcurrentHashMap<>();

	private static final class Trial {
		final PlacedFeature feature;
		int runs, grown;

		Trial(PlacedFeature feature) { this.feature = feature; }
	}

	/** Plants of mods, and the game's own kinds as mods arrange them: a tree may be hidden in a patch, a sequence or a structure file. */
	private static boolean strange(PlacedFeature f) {
		return f.getFeatures().anyMatch(h -> !h.value().getClass().getName().startsWith("net.minecraft.")
			|| !small(h.value()) && h.unwrapKey().map(k -> !k.identifier().getNamespace().equals("minecraft")).orElse(true));
	}

	private static boolean small(Feature f) {
		return f instanceof SimpleBlockFeature || f instanceof OreFeature || f instanceof ScatteredOreFeature || f instanceof SpringFeature || f instanceof VinesFeature || f instanceof MultifaceGrowthFeature || f instanceof GeodeFeature || f instanceof NoOpFeature;
	}

	/** Looks at what such a plant has placed. What puts solid blocks on the ground counts as a tree from then on; what only ever set grass, or nothing at all, no longer. */
	private void judge(int key, Stage level, int from) {
		var t = trials.get(key);
		if (t == null) return;
		boolean solid = false, any = false;
		for (int i = from; i < level.placed.size() && !solid; i++) {
			long p = level.placed.getLong(i);
			int x = BlockPos.getX(p), y = BlockPos.getY(p), z = BlockPos.getZ(p);
			if (y < level.ground(x, z)) continue;
			any = true;
			var s = level.placedAt(x, y, z);
			solid = SOLID.test(s) || s.getBlock() instanceof LeavesBlock;
		}
		synchronized (t) {
			t.runs++;
			if (any) t.grown++;
			if (!solid && t.grown < 48 && t.runs < 1500) return;
		}
		if (trials.remove(key) == null) return;
		if (solid) wanted.add(t.feature);
		plans.clear();
	}

	/** Features that can be seen from far away. */
	private static boolean tall(Feature f) {
		return f instanceof TreeFeature || f instanceof AbstractHugeMushroomFeature || f instanceof IcebergFeature || f instanceof ChorusPlantFeature || f instanceof EndIslandFeature || f instanceof SpikeFeature || f instanceof BlockBlobFeature;
	}

	/** What the setting for water leaves out. */
	private static final java.util.regex.Pattern WATERY = java.util.regex.Pattern.compile("kelp|seagrass|sea_pickle|coral|warm_ocean_vegetation|iceberg");
	private static boolean watery(Holder<PlacedFeature> f) { return f.unwrapKey().map(k -> WATERY.matcher(k.identifier().getPath()).find()).orElse(false); }

	/** The game does not count these as solid. */
	private static boolean chorus(BlockState s) { return s.is(Blocks.CHORUS_PLANT) || s.is(Blocks.CHORUS_FLOWER); }

	private static long key(int x, int z) { return Shared.key(x, z); }

	Area area(int ax, int az) { return areas.get(ax, az); }

	Set<Holder<Biome>> everywhere(int cx, int cz) { return everywhere.get(cx, cz); }

	void prepare(int ax0, int az0, int ax1, int az1) { areas.prepare(ax0, az0, ax1, az1); }

	/** Whether everything for such a square was worked out already. */
	boolean knows(int x0, int z0, int size, boolean trees) {
		for (int z = z0 - 32 >> 6; z <= z0 + size + 31 >> 6; z++) for (int x = x0 - 32 >> 6; x <= x0 + size + 31 >> 6; x++) if (areas.peek(x, z) == null) return false;
		if (trees) for (int z = (z0 >> 4) - 1; z <= (z0 + size - 1 >> 4) + 1; z++) for (int x = (x0 >> 4) - 1; x <= (x0 + size - 1 >> 4) + 1; x++) if (chunks.peek(x, z) == null) return false;
		return true;
	}

	/** Surface heights of an n x n grid. */
	short[] ground(int x0, int z0, int step, int n) {
		areas.prepare(Math.floorDiv(x0, AREA), Math.floorDiv(z0, AREA), Math.floorDiv(x0 + (n - 1) * step, AREA), Math.floorDiv(z0 + (n - 1) * step, AREA));
		var out = new short[n * n];
		Area a = null;
		int lastX = 0, lastZ = 0;
		for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
			int wx = x0 + x * step, wz = z0 + z * step, ax = Math.floorDiv(wx, AREA), az = Math.floorDiv(wz, AREA);
			if (a == null || ax != lastX || az != lastZ) {
				a = area(ax, az);
				lastX = ax;
				lastZ = az;
			}
			out[z * n + x] = a.ground[(wz & 63) * AREA + (wx & 63)];
		}
		return out;
	}

	/** Everything standing in or reaching into the square, relative to its corner. */
	Voxels collect(int x0, int z0, int size) { return collect(x0, z0, size, false); }

	/** plants: with grass and flowers. */
	Voxels collect(int x0, int z0, int size, boolean plants) { return collect(x0, z0, size, plants, this::chunk); }

	private interface Grown { Voxels chunk(int cx, int cz); }

	private Voxels collect(int x0, int z0, int size, boolean plants, Grown grown) {
		chunks.thin(10_000);
		houses.thin(4000);
		// The quick ones only take a fraction of the memory.
		areas.thin(exact ? 1400 : 3500);
		everywhere.thin(24_000);
		int ax0 = (x0 >> 4) - 1, az0 = (z0 >> 4) - 1, ax1 = (x0 + size - 1 >> 4) + 1, az1 = (z0 + size - 1 >> 4) + 1;
		// Trees look up to a chunk around their own.
		areas.prepare(ax0 - 1 >> 2, az0 - 1 >> 2, ax1 + 1 >> 2, az1 + 1 >> 2);
		chunks.prepare(ax0, az0, ax1, az1);
		int about = 0;
		for (int cz = az0 + 1; cz < az1; cz++) for (int cx = ax0 + 1; cx < ax1; cx++) about += grown.chunk(cx, cz).size();
		var out = new Voxels(about);
		// Who gets a block that several chunks want is decided as in FixedRegion. First those reaching into another chunk.
		var guests = new Int2IntOpenHashMap();
		for (int pass = 0; pass < 3; pass++) for (int cz = az0; cz <= az1; cz++) for (int cx = ax0; cx <= ax1; cx++) {
			var from = grown.chunk(cx, cz);
			int dx = cx * 16 - x0, dz = cz * 16 - z0;
			int[] kinds = new int[from.looks.size()], ranks = new int[kinds.length];
			for (int i = 0; i < kinds.length; i++) {
				kinds[i] = -1;
				ranks[i] = FixedRegion.rank(Looks.get(from.looks.getShort(i)).state());
			}
			for (int i = 0; i < from.size(); i++) {
				int p = from.pos.getInt(i), ix = Voxels.x(p) >> 4, iz = Voxels.z(p) >> 4;
				if ((ix == 0 && iz == 0) != (pass == 1)) continue;
				int x = Voxels.x(p) + dx, z = Voxels.z(p) + dz, k = from.kind.getShort(i);
				if (x < 0 || z < 0 || x >= size || z >= size) continue;
				int at = Voxels.pack(x, Voxels.y(p), z), claim = FixedRegion.claim(ranks[k], FixedRegion.writer(-ix, -iz)), best = guests.get(at);
				if (pass == 0) {
					if (claim > best) guests.put(at, claim);
					continue;
				}
				if (claim < best || pass != 1 && inHouse(x + x0, Voxels.y(p), z + z0)) continue;
				if (pass == 1 && best > 0) guests.put(at, Integer.MAX_VALUE);
				if (kinds[k] < 0) kinds[k] = out.kindOf(from.looks.getShort(k), from.tints.getInt(k));
				out.add(x, Voxels.y(p), z, kinds[k]);
			}
		}
		if (plants) for (int cz = az0; cz <= az1; cz++) for (int cx = ax0; cx <= ax1; cx++) {
			var from = grown.chunk(cx, cz).plants;
			if (from == null) continue;
			int dx = cx * 16 - x0, dz = cz * 16 - z0;
			int[] kinds = new int[from.looks.size()];
			for (int i = 0; i < kinds.length; i++) kinds[i] = out.plants().kindOf(from.looks.getShort(i), from.tints.getInt(i));
			for (int i = 0; i < from.size(); i++) {
				int p = from.pos.getInt(i), x = Voxels.x(p) + dx, y = Voxels.y(p), z = Voxels.z(p) + dz;
				// A tree of the next chunk, or a house, may stand there.
				if (x < 0 || z < 0 || x >= size || z >= size || guests.get(Voxels.pack(x, y, z)) > 0 || inHouse(x + x0, y, z + z0)) continue;
				out.plants.add(x, y, z, kinds[from.kind.getShort(i)]);
			}
		}
		// Of two patches the one of the chunk itself wins, then the first.
		for (int pass = 0; pass < 2; pass++) for (int cz = az1; cz >= az0; cz--) for (int cx = ax1; cx >= ax0; cx--) {
			var from = grown.chunk(cx, cz).soil;
			if (from == null) continue;
			int dx = cx * 16 - x0, dz = cz * 16 - z0;
			for (int i = 0; i < from.size(); i++) {
				int p = from.pos.getInt(i), ix = Voxels.x(p), iz = Voxels.z(p), x = ix + dx, z = iz + dz, k = from.kind.getShort(i);
				if ((ix >> 4 == 0 && iz >> 4 == 0) != (pass == 1) || x < 0 || z < 0 || x >= size || z >= size) continue;
				out.soil().add(x, Voxels.y(p), z, out.soil.kindOf(from.looks.getShort(k), from.tints.getInt(k)));
			}
		}
		return out;
	}

	/** No neighbour's tree may damage a house. */
	private boolean inHouse(int x, int y, int z) {
		if (buildings == null) return false;
		var h = chunk(x >> 4, z >> 4).house;
		return h != null && h.at(x & 15, y, z & 15) != null;
	}

	static void copy(Voxels from, Voxels to, int dx, int dz, int size) {
		int[] kinds = new int[from.looks.size()];
		for (int i = 0; i < kinds.length; i++) kinds[i] = -1;
		for (int i = 0; i < from.size(); i++) {
			int p = from.pos.getInt(i), x = Voxels.x(p) + dx, z = Voxels.z(p) + dz, k = from.kind.getShort(i);
			if (x < 0 || z < 0 || x >= size || z >= size) continue;
			if (kinds[k] < 0) kinds[k] = to.kindOf(from.looks.getShort(k), from.tints.getInt(k));
			to.add(x, Voxels.y(p), z, kinds[k]);
		}
		if (from.plants != null) copy(from.plants, to.plants(), dx, dz, size);
	}

	/**
	 * Blocks placed while decorating one chunk. They may lie up to a chunk outside of it. Every chunk is grown as if it was
	 * the first of its neighbours. With {@link FixedRegion} the game does the same; elsewhere its order depends on how the player moves.
	 */
	Voxels chunk(int cx, int cz) { return chunks.get(cx, cz); }

	private static final ThreadLocal<Voxels> GROWN = ThreadLocal.withInitial(Voxels::new);

	private Voxels grow(int cx, int cz, boolean wet) {
		boolean was = Preview.PLANTING.get();
		Preview.PLANTING.set(true);
		try {
			return planted(cx, cz, wet);
		} finally {
			Preview.PLANTING.set(was);
		}
	}

	private Voxels planted(int cx, int cz, boolean wet) {
		var streams = wet ? cutsAround(cx, cz) : null;
		if (wet && streams == null) return chunk(cx, cz);
		int bx = cx * 16, bz = cz * 16;
		Set<Holder<Biome>> biomes = Collections.newSetFromMap(new IdentityHashMap<>());
		var level = new Stage(bx - 16, bz - 16);
		level.streams = streams;
		for (int z = -4; z <= 16; z += 4) for (int x = -4; x <= 16; x += 4) biomes.add(level.at(bx + x, bz + z).biomes[(bz + z & 63) / 4 * 16 + (bx + x & 63) / 4]);
		boolean shore = shore(biomes, bx, bz), land = land(level, bx, bz);
		var deep = marks.isEmpty() || !exact || !land ? Set.<Holder<Biome>>of() : around(cx, cz);
		var sites = buildings == null ? List.<Buildings.Site>of() : buildings.in(bx, bz, bx + 15, bz + 15, exact);
		var placer = new FeaturePlacer(level, gen);
		var random = new WorldgenRandom(new XoroshiroRandomSource(0));
		long decoration = random.setDecorationSeed(world.seed(), bx, bz);
		var turns = turning ? new Turns(cx, cz) : null;
		var origin = new BlockPos(bx, SectionPos.sectionToBlockCoord(world.getMinSectionY()), bz);
		var run = new IntOpenHashSet();
		for (int s = 0; s < steps.size() || !sites.isEmpty() && s <= sites.getLast().order >> 16; s++) {
			int drawn = -1;
			for (var site : sites) if (site.order >> 16 == s) {
				if (site.order != drawn) random.setFeatureSeed(turns == null ? decoration : turns.house(decoration, site.order), (drawn = site.order) & 0xFFFF, s);
				build(site, level, random, cx, cz);
			}
			if (s >= steps.size()) continue;
			var data = steps.get(s);
			run.clear();
			// Grass of one biome may come before the trees of another.
			int last = -1;
			for (var b : biomes) if (s < plan(b).last.length) last = Math.max(last, plan(b).last[s]);
			for (var b : biomes) {
				var plan = plan(b);
				if (s >= plan.plants.length) continue;
				for (int i : plan.plants[s]) if (i <= last || land && meadows) run.add(i);
				if (shore) for (int i : plan.soil[s]) run.add(i);
			}
			for (var b : deep) {
				var lists = gen.getBiomeGenerationSettings(b).features();
				if (s < lists.size()) for (var f : lists.get(s)) if (marks.contains(f.value())) run.add(data.indexMapping().applyAsInt(f.value()));
			}
			int[] order = run.toIntArray();
			java.util.Arrays.sort(order);
			if (FixedRegion.trace != null) for (var b : biomes) if (s < gen.getBiomeGenerationSettings(b).features().size()) for (var f : gen.getBiomeGenerationSettings(b).features().get(s)) {
				int i = data.indexMapping().applyAsInt(f.value());
				if (!run.contains(i)) FixedRegion.trace.look(false, cx, cz, "left out " + s + " " + i + " " + describe(f.value()) + (small(f.value().feature().value()) ? " small" : ""));
			}
			for (int index : order) {
				if (hopeless.contains(s << 20 | index)) continue;
				random.setFeatureSeed(turns == null ? decoration : turns.plant(decoration, s, index), index, s);
				int before = level.placed.size();
				level.probed = exact && probing.computeIfAbsent(s << 20 | index, k -> probes(data.features().get(index)));
				try {
					placer.placeWithBiomeCheck(data.features().get(index), random, origin);
					if (!trials.isEmpty()) judge(s << 20 | index, level, before);
					if (FixedRegion.trace != null) FixedRegion.trace.look(false, cx, cz, "step " + s + " " + index + " " + describe(data.features().get(index)) + " placed " + (level.placed.size() - before));
				} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
					// A modded feature may want more than a surface. Its plants are missing then, nothing else.
					if (!warned && world.level() != null) SeedHorizon.LOG.warn("Cannot preview feature {} of step {}", index, s, e);
					warned = true;
					// A tag that is not known here will not be next time. Corals want one. And a feature that insists on the game's own kind of world gets none.
					if (e instanceof IllegalStateException || e instanceof ClassCastException || e instanceof Error) hopeless.add(s << 20 | index);
					if (failed != null) failed.merge(data.features().get(index).feature().value().getClass().getSimpleName() + ": " + String.valueOf(e).replaceAll("\\(.*", ""), 1, Integer::sum);
				}
			}
		}
		level.probed = false;
		if (land && planter != null) {
			snow(level, bx, bz);
			level.stands = buildings == null ? List.of() : buildings.in(bx - 16, bz - 16, bx + 31, bz + 31, exact);
			planter.plant(level, cx, cz, exact, level.stands);
		}
		var pos = new BlockPos.MutableBlockPos();
		// The list is kept for long, so it is put together in one that is used again.
		var out = GROWN.get();
		out.clear();
		for (int i = 0; i < level.placed.size(); i++) {
			pos.set(level.placed.getLong(i));
			BlockState state = level.placedAt(pos.getX(), pos.getY(), pos.getZ());
			int x = pos.getX() - bx, z = pos.getZ() - bz;
			if (level.built != null && level.built.contains(level.placed.getLong(i))) continue;
			boolean leaves = state.getBlock() instanceof LeavesBlock;
			if (pos.getY() == level.ground(pos.getX(), pos.getZ()) - 1 && level.streams == null) soil(level, pos, x, z, out);
			if (state.isAir()) continue;
			if (land && !leaves && Plants.of(state) instanceof Plants.Kind plant) {
				int y = pos.getY(), g = level.ground(pos.getX(), pos.getZ());
				if (x < -16 || z < -16 || x > 31 || z > 31 || y < g || hasWater && y < level.pond(pos.getX(), pos.getZ())) continue;
				var style = level.styleAt(pos.getX(), pos.getZ());
				var list = out.plants();
				list.add(x, y, z, list.kindOf(plant.sprite(), plant.tint(plant.grassy() ? style.grass() : plant.hanging() ? Surface.leafTint(style, Blocks.OAK_LEAVES) : state.is(Blocks.LILY_PAD) ? 0x208030 : style.biome().getDryFoliageColor())));
				continue;
			}
			if (!leaves && !SOLID.test(state) && !chorus(state) || x < -16 || z < -16 || x > 31 || z > 31 || pos.getY() < level.ground(pos.getX(), pos.getZ())) continue;
			int tint = 0xFFFFFF, y = pos.getY();
			if (leaves) {
				var style = level.styleAt(pos.getX(), pos.getZ());
				tint = Surface.leafTint(style, state.getBlock());
				// Trees set after the snow has fallen only carry what was put there.
				if (planter != null && planter.grows(style.holder()) ? level.placedAt(pos.getX(), y + 1, pos.getZ()) instanceof BlockState above && above.is(Blocks.SNOW)
					: y + 1 == level.anyTop[level.column(pos.getX(), pos.getZ())] && Surface.snowy(style, pos.getX(), y + 1, pos.getZ(), sea)) tint |= Voxels.SNOWY;
			}
			else if ((state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE) || state.is(Blocks.SNOW_BLOCK)) && y + 1 == level.anyTop[level.column(pos.getX(), pos.getZ())] && Surface.snowy(level.styleAt(pos.getX(), pos.getZ()), pos.getX(), y + 1, pos.getZ(), sea)) tint |= Voxels.SNOWY;
			out.add(x, y, z, out.kindOf(Looks.of(state.getBlock()).index(), tint));
		}
		out = out.packed();
		if (level.built != null) out.house = House.Blocks.of(level.built, bx, bz, level::placedAt);
		level.close();
		return out;
	}

	/** Sand, moss or podzol that was laid into the ground, or a pond: what the highest block of the column is now. */
	private void soil(Stage level, BlockPos p, int x, int z, Voxels out) {
		if (x < -16 || z < -16 || x > 31 || z > 31) return;
		int wx = p.getX(), wz = p.getZ(), top = p.getY(), low = Math.max(world.getMinY() + 1, top - 12), y = top;
		var at = new BlockPos.MutableBlockPos();
		while (y > low && level.getBlockState(at.set(wx, y, wz)).isAir()) y--;
		int wet = TileData.NONE;
		var s = level.getBlockState(at.set(wx, y, wz));
		if (s.is(Blocks.LAVA)) wet = y + 1;
		else if (s.is(Blocks.WATER)) {
			wet = y + 1;
			while (y > low && level.getBlockState(at.set(wx, y, wz)).is(Blocks.WATER)) y--;
			s = level.getBlockState(at.set(wx, y, wz));
		}
		if (y == low || !s.is(Blocks.LAVA) && !SOLID.test(s)) return;
		if (y == top) {
			// The dirt below a trunk is not to be seen.
			if (level.placedAt(wx, top + 1, wz) instanceof BlockState above && SOLID.test(above) && !(above.getBlock() instanceof LeavesBlock)) return;
			if (cover(level.at(wx, wz), wx, wz, null, level.near) instanceof BlockState was && was.is(s.getBlock())) return;
		}
		out.soil().add(x, y, z, out.soil.kindOf(Looks.of(s.getBlock()).index(), wet));
	}

	/** Features of mods that cut streams into finished land, by the name of their kind. */
	private static final Set<String> CUTTERS = Set.of("streamsreflowing:river_carver");
	/** Step << 20 | number of those that are in use here. */
	private final int[] cutters;

	private int[] cutters() {
		var out = new IntArrayList();
		for (int s = 0; s < steps.size(); s++) for (int i = 0; i < steps.get(s).features().size(); i++)
			if (steps.get(s).features().get(i).getFeatures().anyMatch(h -> CUTTERS.contains(String.valueOf(net.minecraft.core.registries.BuiltInRegistries.FEATURE_TYPE.getKey(h.value().codec()))))) out.add(s << 20 | i);
		return out.toIntArray();
	}

	boolean cuts() { return cutters.length > 0; }

	/** Columns of a chunk a stream goes through: the ground below it, the top of its water or NONE, and the block on the ground. */
	record Cut(java.util.BitSet there, short[] ground, short[] water, BlockState[] top) {}

	/** Slow, and the mod behind it may do everything one after the other. Only for {@link Rivers}. */
	private final Shared<Optional<Cut>> cuts = new Shared<>(k -> Optional.ofNullable(cut((int) (k >> 32), (int) k)));
	/** Trees that know about the streams. */
	private final Shared<Voxels> wet = new Shared<>(k -> grow((int) (k >> 32), (int) k, true));

	Cut cutOf(int cx, int cz) { return cuts.get(cx, cz).orElse(null); }

	private Cut cut(int cx, int cz) {
		var level = new Stage(cx * 16 - 16, cz * 16 - 16);
		try {
			var random = new WorldgenRandom(new XoroshiroRandomSource(0));
			long decoration = random.setDecorationSeed(world.seed(), cx * 16, cz * 16);
			var turns = turning ? new Turns(cx, cz) : null;
			for (int c : cutters) {
				int s = c >> 20, i = c & 0xFFFFF;
				random.setFeatureSeed(turns == null ? decoration : turns.plant(decoration, s, i), i, s);
				new FeaturePlacer(level, gen).placeWithBiomeCheck(steps.get(s).features().get(i), random, new BlockPos(cx * 16, SectionPos.sectionToBlockCoord(world.getMinSectionY()), cz * 16));
			}
			var highest = new int[256];
			java.util.Arrays.fill(highest, Integer.MIN_VALUE);
			for (int i = 0; i < level.placed.size(); i++) {
				long p = level.placed.getLong(i);
				int x = BlockPos.getX(p) - cx * 16, z = BlockPos.getZ(p) - cz * 16;
				if ((x | z) >= 0 && x < 16 && z < 16) highest[z * 16 + x] = Math.max(highest[z * 16 + x], BlockPos.getY(p));
			}
			Cut out = null;
			var pos = new BlockPos.MutableBlockPos();
			for (int i = 0; i < 256; i++) {
				if (highest[i] == Integer.MIN_VALUE) continue;
				int x = cx * 16 + i % 16, z = cz * 16 + i / 16, g = level.ground(x, z), pond = level.pond(x, z), y = Math.max(highest[i], Math.max(g, hasWater ? pond : g) - 1);
				short water = TileData.NONE;
				BlockState top = null;
				for (; y >= level.minY; y--) {
					var b = level.getBlockState(pos.set(x, y, z));
					if (!b.getFluidState().isEmpty()) {
						if (water == TileData.NONE) water = (short) (y + 1);
					} else if (SOLID.test(b) && !(b.getBlock() instanceof LeavesBlock)) {
						top = b;
						break;
					}
				}
				if (top == null || y + 1 == g && water == (hasWater && g < pond ? pond : TileData.NONE) && top.is(level.getBlockState(pos.set(x, y, z)).getBlock()) && level.placedAt(x, y, z) == null) continue;
				if (out == null) out = new Cut(new java.util.BitSet(256), new short[256], new short[256], new BlockState[256]);
				out.there.set(i);
				out.ground[i] = (short) (y + 1);
				out.water[i] = water;
				out.top[i] = top;
			}
			return out;
		} finally {
			level.close();
		}
	}

	/** The streams of a chunk and those around it, or null if there are none. */
	private Cut[] cutsAround(int cx, int cz) {
		Cut[] all = null;
		for (int i = 0; i < 9; i++) {
			var c = cutOf(cx + i % 3 - 1, cz + i / 3 - 1);
			if (c == null) continue;
			if (all == null) all = new Cut[9];
			all[i] = c;
		}
		return all;
	}

	/** Everything that grows in a chunk when there are streams. */
	Voxels wet(int cx, int cz) {
		cuts.thin(10_000);
		wet.thin(4000);
		return collect(cx * 16, cz * 16, 16, true, wet::get);
	}

	Voxels dry(int cx, int cz) { return collect(cx * 16, cz * 16, 16, true); }

	/** What the game itself does last, but still before a mod's own plants: hardly anything grows where snow lies. */
	private void snow(Stage level, int bx, int bz) {
		var pos = new BlockPos.MutableBlockPos();
		for (int z = bz; z < bz + 16; z++) for (int x = bx; x < bx + 16; x++) {
			int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
			Biome biome = level.getBiome(pos.set(x, y, z)).value();
			if (!biome.hasPrecipitation() || !biome.coldEnoughToSnow(pos, sea) || !level.getBlockState(pos).isAir()) continue;
			BlockState below = level.getBlockState(pos.setY(y - 1));
			if (below.getFluidState().isEmpty() && !below.is(Blocks.ICE) && !below.is(Blocks.PACKED_ICE)) level.setBlock(pos.setY(y), Blocks.SNOW.defaultBlockState(), 0, 0);
		}
	}

	/** Step << 20 | number of features that can never be shown. */
	private final java.util.Set<Integer> hopeless = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** For tests. */
	private static String describe(PlacedFeature f) {
		return f.feature().unwrapKey().map(k -> k.identifier().toString()).orElse(f.feature().value().getClass().getSimpleName()) + f.placement().stream().map(m -> m.getClass().getSimpleName().replaceAll("[a-z]|Placement", "")).toList();
	}

	/** For tests: features that could not be shown and why, or null. */
	static java.util.Map<String, Integer> failed;

	/** For tests: what plants cost. */
	private static final boolean BARE = Boolean.getBoolean("lodtest.bareland");

	/** Whether plants may grow in a chunk. Most of the world is sea, and nobody sees the grass on its ground. */
	private boolean land(Stage level, int bx, int bz) {
		if (BARE) return false;
		for (int i = 0; i < 64; i++) {
			int x = bx + (i & 7) * 2, z = bz + (i >> 3) * 2;
			if (!hasWater || level.ground(x, z) >= level.pond(x, z)) return true;
		}
		return false;
	}

	/** Puts the part of a structure into the stand-in world that lies in a chunk. */
	private void build(Buildings.Site site, Stage level, WorldgenRandom random, int cx, int cz) {
		if (site.fixed) {
			place(site, level, random, cx, cz);
			return;
		}
		synchronized (site) {
			int fx = site.box.minX() >> 4, fz = site.box.minZ() >> 4;
			// Which chunk comes first decides how high it stands. In the game that depends on where the player comes from, here it is always the same one.
			if (!site.begun && (fx != cx || fz != cz)) {
				var other = new Stage(fx * 16 - 16, fz * 16 - 16);
				var dice = new WorldgenRandom(new XoroshiroRandomSource(0));
				long decoration = dice.setDecorationSeed(world.seed(), fx * 16, fz * 16);
				dice.setFeatureSeed(turning ? new Turns(fx, fz).house(decoration, site.order) : decoration, site.order & 0xFFFF, site.order >> 16);
				place(site, other, dice, fx, fz);
				other.close();
			}
			site.begun = true;
			place(site, level, random, cx, cz);
		}
	}

	private void place(Buildings.Site site, Stage level, WorldgenRandom random, int cx, int cz) {
		if (level.built == null) level.built = new LongOpenHashSet();
		level.building = true;
		site.place(level, gen, random, cx, cz);
		level.building = false;
	}

	/** The blocks of structures that lie in the dark below a chunk, or null. caves: where there is air already. */
	House.Blocks cellar(Buildings dark, int cx, int cz, Air caves) {
		int bx = cx * 16, bz = cz * 16;
		var sites = dark.in(bx, bz, bx + 15, bz + 15, true);
		if (sites.isEmpty()) return null;
		var level = new Stage(bx - 16, bz - 16);
		boolean was = Preview.PLANTING.get();
		Preview.PLANTING.set(true);
		try {
			level.caves = caves;
			var random = new WorldgenRandom(new XoroshiroRandomSource(0));
			long decoration = random.setDecorationSeed(world.seed(), bx, bz);
			var turns = turning ? new Turns(cx, cz) : null;
			int last = -1;
			for (var site : sites) {
				if (site.order != last) random.setFeatureSeed(turns == null ? decoration : turns.house(decoration, site.order), (last = site.order) & 0xFFFF, site.order >> 16);
				place(site, level, random, cx, cz);
			}
			return House.Blocks.of(level.built, bx, bz, level::placedAt);
		} finally {
			Preview.PLANTING.set(was);
			level.close();
		}
	}

	interface Air { boolean at(int x, int y, int z); }

	/** What structures leave in a chunk as distant land needs it, or null if there are none. */
	Explored.Chunk house(int cx, int cz) { return houses.get(cx, cz).orElse(null); }

	private final Shared<Optional<Explored.Chunk>> houses = new Shared<>(k -> Optional.ofNullable(furnish((int) (k >> 32), (int) k)));

	private Explored.Chunk furnish(int cx, int cz) {
		var mine = chunk(cx, cz).house;
		if (mine == null) return null;
		var around = new House.Blocks[9];
		for (int i = 0; i < 9; i++) {
			int x = cx + i % 3 - 1, z = cz + i / 3 - 1;
			// Next door only matters if there is something as well.
			if (i == 4 || !buildings.in(x * 16, z * 16, x * 16 + 15, z * 16 + 15, exact).isEmpty()) around[i] = chunk(x, z).house;
		}
		return new House(this, cx, cz, around, sea, hasWater, world.getMinY(), world.getHeight()).look();
	}

	/** For tests. */
	String sizes() { return "chunks " + chunks.size() + " houses " + houses.size() + " areas " + areas.size() + " everywhere " + everywhere.size(); }

	void regrow() { chunks.clear(); }

	/** Forgets everything, as the ground may be another one now. */
	void clear() {
		areas.clear();
		chunks.clear();
		cuts.clear();
		wet.clear();
		houses.clear();
	}

	/** Nothing is to be built. What was not needed since the last time can be computed again. */
	void rest() {
		areas.rest();
		chunks.rest();
		cuts.rest();
		wet.rest();
	}

	/** Whether structures touch a chunk. */
	boolean built(int cx, int cz) { return buildings != null && !buildings.in(cx * 16, cz * 16, cx * 16 + 15, cz * 16 + 15, exact).isEmpty(); }

	/** Which features of a biome to run in each step, as numbers within the step. */
	private record Plan(int[][] plants, int[] last, int[][] soil, boolean trees) {}

	private final java.util.concurrent.ConcurrentHashMap<Holder<Biome>, Plan> plans = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * BCLib, on which BetterEnd and others are built, turns the game's number for a chunk by one bit for everything placed before.
	 * So every single kind of plant, ore and building of the chunk counts, even those of caves.
	 */
	private static final boolean TURNS = turns();
	private final boolean turning;
	/** Kinds of buildings in each step. */
	private final int[] houseKinds = new int[32];
	private final Shared<Set<Holder<Biome>>> everywhere;
	private final java.util.Map<Holder<Biome>, java.util.BitSet[]> kinds = new java.util.concurrent.ConcurrentHashMap<>();

	private static boolean turns() {
		try (var in = Flora.class.getResourceAsStream("/org/betterx/bclib/mixin/common/ChunkGeneratorMixin.class")) {
			return in != null && new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("rotateRight");
		} catch (java.io.IOException e) {
			return false;
		}
	}

	/** Which of the features of each step a biome has. */
	private java.util.BitSet[] kinds(Holder<Biome> biome) {
		return kinds.computeIfAbsent(biome, b -> {
			var lists = gen.getBiomeGenerationSettings(b).features();
			var out = new java.util.BitSet[steps.size()];
			for (int s = 0; s < out.length; s++) {
				out[s] = new java.util.BitSet();
				if (s < lists.size()) for (var f : lists.get(s)) out[s].set(steps.get(s).indexMapping().applyAsInt(f.value()));
			}
			return out;
		});
	}

	/** Every biome in a chunk and those around it, in caves as well: the game places in a chunk what any of them has. */
	private Set<Holder<Biome>> around(int cx, int cz) {
		everywhere.prepare(cx - 1, cz - 1, cx + 1, cz + 1);
		Set<Holder<Biome>> all = Collections.newSetFromMap(new IdentityHashMap<>());
		for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) all.addAll(everywhere.get(cx + x, cz + z));
		all.retainAll(gen.getBiomeSource().possibleBiomes());
		return all;
	}

	private final class Turns {
		private final java.util.BitSet[] there = new java.util.BitSet[steps.size()];
		/** So much is placed before a step begins. */
		private final int[] before = new int[houseKinds.length + 1];

		Turns(int cx, int cz) {
			var all = around(cx, cz);
			for (int s = 0; s < there.length; s++) {
				there[s] = new java.util.BitSet();
				for (var b : all) there[s].or(kinds(b)[s]);
			}
			for (int s = 0; s < houseKinds.length; s++) before[s + 1] = before[s] + houseKinds[s] + (s < there.length ? there[s].cardinality() : 0);
		}

		long house(long decoration, int order) { return Long.rotateRight(decoration, before[order >> 16] + (order & 0xFFFF)); }
		long plant(long decoration, int s, int index) { return Long.rotateRight(decoration, before[s] + houseKinds[s] + there[s].get(0, index).cardinality()); }
	}

	private Plan plan(Holder<Biome> biome) {
		var known = plans.get(biome);
		if (known != null) return known;
		var lists = gen.getBiomeGenerationSettings(biome).features();
		int n = Math.min(lists.size(), steps.size());
		int[][] plants = new int[n][], patches = new int[n][];
		int[] lasts = new int[n];
		boolean trees = false;
		for (int s = 0; s < n; s++) {
			var index = steps.get(s).indexMapping();
			// Flowers set before the trees matter as well: they decide where leaf litter fits, and that shifts all later random numbers.
			int last = -1, step = s;
			for (var f : lists.get(s)) if (wanted.contains(f.value()) || marks.contains(f.value()) || trials.containsKey(s << 20 | index.applyAsInt(f.value()))) last = Math.max(last, index.applyAsInt(f.value()));
			trees |= last >= 0 && lists.get(s).stream().anyMatch(f -> !marks.contains(f.value()) && (wanted.contains(f.value()) || trials.containsKey(step << 20 | index.applyAsInt(f.value()))));
			lasts[s] = last;
			var a = new IntOpenHashSet();
			var b = new IntOpenHashSet();
			for (var f : lists.get(s)) {
				int i = index.applyAsInt(f.value());
				if (!Config.INSTANCE.waterFeatures && watery(f)) continue;
				// The game's own patches only lie at the water. Those of mods lie anywhere, and trees do not grow on all of them.
				if (soil.contains(f.value()) && (i > last || f.unwrapKey().map(k -> k.identifier().getNamespace().equals("minecraft")).orElse(false))) b.add(i);
				else if ((wanted.contains(f.value()) || soil.contains(f.value()) || marks.contains(f.value()) || trials.containsKey(s << 20 | i) || f.value().placement().stream().anyMatch(m -> m instanceof HeightmapPlacement))) a.add(i);
			}
			plants[s] = a.toIntArray();
			patches[s] = b.toIntArray();
		}
		var made = new Plan(plants, lasts, patches, trees);
		plans.put(biome, made);
		return made;
	}

	/** Whether a biome has trees. */
	boolean grows(Holder<Biome> biome) { return plan(biome).trees || planter != null && planter.grows(biome); }

	/** Whether trees may grow in an area or reach into it. Asked on the quick ground, as most of the world is water and desert. */
	boolean wooded(int ax, int az) {
		prepare(ax - 1, az - 1, ax + 1, az + 1);
		Holder<Biome> last = null;
		for (int d = 0; d < 9; d++) {
			var a = area(ax + d % 3 - 1, az + d / 3 - 1);
			// One chunk around it is enough.
			for (int i = 0; i < 256; i++) {
				int x = d % 3 * 16 - 16 + i % 16, z = d / 3 * 16 - 16 + i / 16, g = a.ground[(i / 16 * 4 + 2) * AREA + i % 16 * 4 + 2];
				if (x < -5 || z < -5 || x > 20 || z > 20 || g == TileData.NONE || a.biomes[i] == last) continue;
				// Mangroves stand in the water, but not in the deep.
				if (hasWater && g < sea - 8 && a.styles[i].pillars() != Pillars.ICEBERGS) continue;
				if (grows(last = a.biomes[i])) return true;
			}
		}
		return false;
	}

	/** Whether trees and patches of sand may meet in a chunk, as it has dry land and not only that, or patches show through shallow water. */
	private boolean shore(Set<Holder<Biome>> biomes, int bx, int bz) {
		boolean trees = false, land = false, water = false;
		for (var b : biomes) trees |= plan(b).trees;
		boolean clear = exact && meadows && hasWater, shallow = false;
		if (!trees && !clear) return false;
		var near = new Reader();
		for (int z = -8; z < 24; z += 2) for (int x = -8; x < 24; x += 2) {
			int g = near.at(bx + x, bz + z).ground[(bz + z & 63) * AREA + (bx + x & 63)];
			land |= g >= sea;
			water |= g < sea;
			shallow |= g < sea && g > sea - 24;
		}
		return clear && shallow || trees && land && (water || !hasWater);
	}

	Holder<Biome> biomeAt(int x, int z) {
		return area(Math.floorDiv(x, AREA), Math.floorDiv(z, AREA)).biomes[(z & 63) / 4 * 16 + (x & 63) / 4];
	}

	Surface.Style styleAt(int x, int z) {
		return area(Math.floorDiv(x, AREA), Math.floorDiv(z, AREA)).styles[(z & 63) / 4 * 16 + (x & 63) / 4];
	}

	/** The block on top of the ground as the game lays it, or null if that is unknown. Everybody who asks gets it from the same place. */
	BlockState cover(Area a, int x, int z, Holder<Biome> biome, BiomeManager biomes) {
		int i = (z & 63) * AREA + (x & 63), g = a.ground[i];
		if (a.covers == null || g <= world.getMinY()) return null;
		BlockState s = a.covers[i];
		if (s != null) return s;
		var skin = source.skin(x >> 4, z >> 4);
		if (skin == null) return null;
		if (!exact) {
			// Far away the biome is only known roughly, and what is usual there will do.
			int wet = hasWater && g < a.water(i, sea) ? a.water(i, sea) : Integer.MIN_VALUE;
			int dx = a.ground[(x & 15) == 15 ? i : i + 1] - a.ground[(x & 15) == 0 ? i : i - 1], dz = a.ground[(z & 15) == 15 ? i : i + AREA] - a.ground[(z & 15) == 0 ? i : i - AREA];
			return a.covers[i] = skin.farTop(a.biomes[(z & 63) / 4 * 16 + (x & 63) / 4], x, g, z, wet, dx, dz, sea).defaultBlockState();
		}
		int u = a.uncut[i], level = a.water(i, sea), water = hasWater && u < level ? level : Integer.MIN_VALUE;
		// The game only knows the slope within a chunk.
		int gx = uncut(a, (x & 15) == 15 ? i : i + 1) - uncut(a, (x & 15) == 0 ? i : i - 1), gz = uncut(a, (z & 15) == 15 ? i : i + AREA) - uncut(a, (z & 15) == 0 ? i : i - AREA);
		if (biome == null) biome = biomes.getBiome(new BlockPos(x, g - 1, z));
		s = skin.at(biome, x, g, z, Math.max(1, u - g + 1), water, gx, gz);
		// Where a cave cut the grass away, the game lets it grow again on the dirt below.
		if (u > g && s.is(Blocks.DIRT)) s = skin.top(biome, x, g, z, hasWater && g < level ? level : Integer.MIN_VALUE, gx, gz);
		return a.covers[i] = s;
	}

	private int uncut(Area a, int i) { return hasWater ? Math.max(a.uncut[i], a.water(i, sea)) : a.uncut[i]; }

	/** Reads the area at hand, which is much quicker than asking the shared ones every time. For one thread. */
	final class Reader {
		final BiomeManager biomes = new BiomeManager((x, y, z) -> at(x << 2, z << 2).biomes[(z & 15) * 16 + (x & 15)], seed);
		private Area last;
		private int lastX, lastZ;

		Area at(int x, int z) {
			int ax = x >> 6, az = z >> 6;
			if (last == null || ax != lastX || az != lastZ) {
				last = area(ax, az);
				lastX = ax;
				lastZ = az;
			}
			return last;
		}
	}

	/** Blocks of 16x16x16, all empty, to be used again: every chunk needs a dozen of them for a few hundred blocks. */
	private static final ThreadLocal<java.util.ArrayDeque<BlockState[]>> SPARE = ThreadLocal.withInitial(java.util.ArrayDeque::new);
	private static final ThreadLocal<java.util.ArrayDeque<LongArrayList>> PLACED = ThreadLocal.withInitial(java.util.ArrayDeque::new);
	private static final ThreadLocal<java.util.ArrayDeque<int[][]>> TOPS = ThreadLocal.withInitial(java.util.ArrayDeque::new);

	/** The stand-in world of one chunk. */
	private final class Stage implements WorldGenLevel, Preview {
		private static final int SIZE = 48;
		/** Corner of the 3x3 chunks a feature may reach. Everything in them lies in plain arrays, as trees ask for thousands of blocks. */
		private final int x0, z0, minY = world.getMinY();
		private final BlockState[][] sections = new BlockState[9 * (world.getHeight() + 15 >> 4)][];
		/** What strays outside. */
		private final Long2ObjectOpenHashMap<BlockState> outside = new Long2ObjectOpenHashMap<>();
		/** Positions inside in the order they were first set. */
		final LongArrayList placed = PLACED.get().isEmpty() ? new LongArrayList(1024) : PLACED.get().pop();
		/** First free height above placed blocks, per column: solid ones, solid ones except leaves, and all of them. */
		final int[] solidTop, hardTop, anyTop;
		private final int[][] tops;

		Stage(int x0, int z0) {
			this.x0 = x0;
			this.z0 = z0;
			tops = TOPS.get().isEmpty() ? new int[3][SIZE * SIZE] : TOPS.get().pop();
			for (int[] a : tops) java.util.Arrays.fill(a, Integer.MIN_VALUE);
			solidTop = tops[0];
			hardTop = tops[1];
			anyTop = tops[2];
		}

		/** -1 outside. */
		int column(int x, int z) {
			x -= x0;
			z -= z0;
			return (x | z) < 0 || x >= SIZE || z >= SIZE ? -1 : z * SIZE + x;
		}

		BlockState placedAt(int x, int y, int z) {
			int dx = x - x0, dz = z - z0, s = y - minY >> 4;
			if ((dx | dz | s) < 0 || dx >= SIZE || dz >= SIZE || s >= sections.length / 9) return outside.isEmpty() ? null : outside.get(BlockPos.asLong(x, y, z));
			var a = sections[s * 9 + (dz >> 4) * 3 + (dx >> 4)];
			return a == null ? null : a[(y - minY & 15) << 8 | (dz & 15) << 4 | dx & 15];
		}

		private final Reader reader = new Reader();
		private final BiomeManager near = reader.biomes;
		private final java.util.ArrayDeque<BlockState[]> spare = SPARE.get();
		private final Slate[] slates = new Slate[9];
		/** Structures a mod may ask for. */
		List<Buildings.Site> stands = List.of();
		/** Blocks of structures, or null. */
		LongOpenHashSet built;
		boolean building;
		/** Whether blocks below the ground have to be right. */
		boolean probed;
		private final java.util.BitSet[] open = new java.util.BitSet[9];

		/** Whether there is a cave, or nothing at all below an island. */
		private boolean open(int x, int y, int z) {
			if (y < minY || column(x, z) < 0) return y < minY;
			int k = (z - z0 >> 4) * 3 + (x - x0 >> 4);
			var o = open[k];
			if (o == null) {
				o = source.open(x >> 4, z >> 4);
				open[k] = o = o == null ? new java.util.BitSet(0) : o;
			}
			return o.get(((y - minY) * 16 + (z & 15)) * 16 + (x & 15));
		}

		/** Knows the caves below the ground, or null. */
		Air caves;

		/** Gives the arrays back once nobody asks for blocks any more. */
		void close() {
			for (int i = 0; i < placed.size(); i++) {
				long p = placed.getLong(i);
				int dx = BlockPos.getX(p) - x0, dz = BlockPos.getZ(p) - z0, y = BlockPos.getY(p) - minY;
				sections[(y >> 4) * 9 + (dz >> 4) * 3 + (dx >> 4)][(y & 15) << 8 | (dz & 15) << 4 | dx & 15] = null;
			}
			for (int i = 0; i < sections.length; i++) if (sections[i] != null) {
				if (spare.size() < 64) spare.push(sections[i]);
				sections[i] = null;
			}
			TOPS.get().push(tops);
			placed.clear();
			PLACED.get().push(placed);
		}

		@Override public net.minecraft.world.level.chunk.ChunkGenerator generator() { return world.gen(); }

		@Override public boolean top(BlockPos p) {
			return column(p.getX(), p.getZ()) < 0 || p.getY() == height(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getX(), p.getZ()) - 1;
		}

		Area at(int x, int z) { return reader.at(x, z); }

		Surface.Style styleAt(int x, int z) { return at(x, z).styles[(z & 63) / 4 * 16 + (x & 63) / 4]; }

		/** Streams in the 3x3 chunks, or null. */
		Cut[] streams;

		private Cut stream(int x, int z) {
			if (streams == null || column(x, z) < 0) return null;
			var c = streams[(z - z0 >> 4) * 3 + (x - x0 >> 4)];
			return c != null && c.there.get((z & 15) * 16 + (x & 15)) ? c : null;
		}

		private int pond(int x, int z) {
			if (stream(x, z) instanceof Cut c) return c.water[(z & 15) * 16 + (x & 15)];
			return at(x, z).water((z & 63) * AREA + (x & 63), sea);
		}

		int ground(int x, int z) {
			if (stream(x, z) instanceof Cut c) return c.ground[(z & 15) * 16 + (x & 15)];
			int y = at(x, z).ground[(z & 63) * AREA + (x & 63)];
			return y == TileData.NONE ? getMinY() : y;
		}

		@Override public BlockState getBlockState(BlockPos p) {
			int x = p.getX(), y = p.getY(), z = p.getZ();
			BlockState s = placedAt(x, y, z);
			if (s != null) return s;
			int g = ground(x, z);
			if (y >= g) return hasWater && y < pond(x, z) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
			if (caves != null && caves.at(x, y, z)) return Blocks.AIR.defaultBlockState();
			if (y == g - 1 && stream(x, z) instanceof Cut c) return c.top[(z & 15) * 16 + (x & 15)];
			if (probed) {
				if (open(x, y, z)) return Blocks.AIR.defaultBlockState();
				if (y < g - 1 && open(x, y + 1, z) && source.skin(x >> 4, z >> 4) instanceof Skin skin) return skin.top(near.getBiome(x, y, z), x, y + 1, z, Integer.MIN_VALUE, 0, 0);
			}
			// Some mods write down in the lowest blocks what may grow above them.
			if (y < minY + LOWEST && y < g - 4 && y >= minY) return lowest(x, y, z, g);
			if (y < g - 4) return source.rock();
			if (y == g - 1 && cover(x, g, z) instanceof BlockState c) return c;
			Block top = at(x, z).styles[(z & 63) / 4 * 16 + (x & 63) / 4].top();
			if (hasWater && g < pond(x, z)) top = top == Blocks.MUD ? top : Blocks.DIRT;
			return (y == g - 1 || top != Blocks.GRASS_BLOCK && top != Blocks.PODZOL && top != Blocks.MYCELIUM ? top : Blocks.DIRT).defaultBlockState();
		}

		private static final int LOWEST = 4;
		private BlockState[] lowest;

		private BlockState lowest(int x, int y, int z, int g) {
			int c = column(x, z), i = c * LOWEST + y - minY;
			if (c < 0) return source.rock();
			if (lowest == null) lowest = new BlockState[SIZE * SIZE * LOWEST];
			if (lowest[i] == null) lowest[i] = source.skin(x >> 4, z >> 4) instanceof Skin skin ? skin.at(near.getBiome(x, y, z), x, y + 1, z, g - y, Integer.MIN_VALUE, 0, 0) : source.rock();
			return lowest[i];
		}

		/** The block on top of the ground as the game lays it, or null if that is unknown. Trees do not grow on all of them. */
		private BlockState cover(int x, int g, int z) {
			return Flora.this.cover(at(x, z), x, z, null, near);
		}

		@Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }

		@Override public boolean setBlock(BlockPos p, BlockState s, int flags, int limit) {
			if (FixedRegion.trace != null) FixedRegion.trace.set(false, (x0 >> 4) + 1, (z0 >> 4) + 1, p, s);
			int x = p.getX(), y = p.getY(), z = p.getZ(), c = column(x, z), h = y - minY >> 4;
			if (building && c >= 0 && h >= 0 && h < sections.length / 9) built.add(BlockPos.asLong(x, y, z));
			if (c < 0 || h < 0 || h >= sections.length / 9) {
				outside.put(p.asLong(), s);
				if (c < 0) return true;
			} else {
				int dx = x - x0, dz = z - z0, k = h * 9 + (dz >> 4) * 3 + (dx >> 4), at = (y - minY & 15) << 8 | (dz & 15) << 4 | dx & 15;
				var a = sections[k];
				if (a == null) a = sections[k] = spare.isEmpty() ? new BlockState[4096] : spare.pop();
				if (a[at] == null) placed.add(p.asLong());
				a[at] = s;
			}
			if (!s.isAir()) {
				if (y >= anyTop[c]) anyTop[c] = y + 1;
				if (y >= hardTop[c] && SOLID.test(s)) {
					if (y >= solidTop[c]) solidTop[c] = y + 1;
					if (!(s.getBlock() instanceof LeavesBlock)) hardTop[c] = y + 1;
				}
			}
			return true;
		}

		@Override public int getHeight(Heightmap.Types type, int x, int z) {
			int y = height(type, x, z);
			if (FixedRegion.trace != null) FixedRegion.trace.look(false, (x0 >> 4) + 1, (z0 >> 4) + 1, type + " " + (x - x0 - 16) + "," + y + "," + (z - z0 - 16));
			return y;
		}

		private int height(Heightmap.Types type, int x, int z) {
			int g = ground(x, z);
			boolean floor = type == Heightmap.Types.OCEAN_FLOOR || type == Heightmap.Types.OCEAN_FLOOR_WG;
			if (!floor && hasWater) g = Math.max(g, pond(x, z));
			if (type == Heightmap.Types.WORLD_SURFACE_WG || type == Heightmap.Types.OCEAN_FLOOR_WG) return g;
			int c = column(x, z);
			return c < 0 ? g : Math.max(g, (type == Heightmap.Types.WORLD_SURFACE ? anyTop : type == Heightmap.Types.MOTION_BLOCKING_NO_LEAVES ? hardTop : solidTop)[c]);
		}

		@Override public Holder<Biome> getBiome(int x, int y, int z) { return near.getBiome(x, y, z); }
		// Only some versions of the game ask this, so it cannot be marked as an override.
		public Holder<Biome> getNoiseBiome(int x, int y, int z) { return at(x << 2, z << 2).biomes[(z & 15) * 16 + (x & 15)]; }
		@Override public Holder<Biome> getUncachedBiome(int x, int y, int z) { return near.getBiome(x, y, z); }
		@Override public boolean isStateAtPosition(BlockPos p, Predicate<BlockState> t) { return t.test(getBlockState(p)); }
		@Override public boolean isFluidAtPosition(BlockPos p, Predicate<FluidState> t) { return t.test(getFluidState(p)); }
		@Override public boolean removeBlock(BlockPos p, boolean moving) { return setBlock(p, Blocks.AIR.defaultBlockState(), 0, 0); }
		@Override public boolean destroyBlock(BlockPos p, boolean drop, Entity by, int limit) { return removeBlock(p, false); }
		@Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
		@Override public <T extends BlockEntity> Optional<T> getBlockEntity(BlockPos p, BlockEntityType<T> t) { return Optional.empty(); }
		@Override public int getBrightness(LightLayer l, BlockPos p) { return l == LightLayer.SKY ? 15 : 0; }
		@Override public int getRawBrightness(BlockPos p, int darken) { return 15 - darken; }
		@Override public long getSeed() { return world.seed(); }
		@Override public ServerLevel getLevel() { return world.level() instanceof ServerLevel l ? l : null; }
		@Override public RandomSource getRandom() { return new XoroshiroRandomSource(0); }
		@Override public int getSeaLevel() { return sea; }
		@Override public int getMinY() { return world.getMinY(); }
		@Override public int getHeight() { return world.getHeight(); }
		@Override public DimensionType dimensionType() { return world.type(); }
		@Override public RegistryAccess registryAccess() { return world.registries(); }
		@Override public FeatureFlagSet enabledFeatures() { return world.level() == null ? net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS : world.level().enabledFeatures(); }
		@Override public EnvironmentAttributeReader environmentAttributes() { return world.level().environmentAttributes(); }
		@Override public LevelTickAccess<Block> getBlockTicks() { return BlackholeTickAccess.emptyLevelList(); }
		@Override public LevelTickAccess<Fluid> getFluidTicks() { return BlackholeTickAccess.emptyLevelList(); }
		@Override public boolean isClientSide() { return false; }
		@Override public int getSkyDarken() { return 0; }
		@Override public boolean hasChunk(int x, int z) { return true; }
		@Override public long nextSubTickCount() { return 0; }
		@Override public LevelData getLevelData() { return world.level().getLevelData(); }
		@Override public DifficultyInstance getCurrentDifficultyAt(BlockPos p) { return new DifficultyInstance(net.minecraft.world.Difficulty.NORMAL, 0, 0, 0); }
		@Override public MinecraftServer getServer() { return world.level().getServer(); }
		/** Hands out the stand-in chunks. With the real one a mod would make the game create the land itself. */
		@Override public ChunkSource getChunkSource() {
			return new ChunkSource() {
				@Override public ChunkAccess getChunk(int x, int z, ChunkStatus s, boolean load) { return Stage.this.getChunk(x, z, s, load); }
				@Override public void tick(java.util.function.BooleanSupplier time, boolean chunks) {}
				@Override public String gatherStats() { return ""; }
				@Override public int getLoadedChunksCount() { return 0; }
				@Override public LevelLightEngine getLightEngine() { return Stage.this.getLightEngine(); }
				@Override public BlockGetter getLevel() { return Stage.this; }
			};
		}
		@Override public ChunkAccess getChunk(int x, int z, ChunkStatus s, boolean load) {
			if (!stands.isEmpty()) {
				var c = new Slate(x, z);
				for (var a : stands) if (a.meets(x * 16, z * 16, x * 16 + 15, z * 16 + 15)) c.addReferenceForStructure(a.structure, a.start.getChunkPos().pack());
				return c;
			}
			int k = column(x << 4, z << 4) < 0 ? -1 : (z - (z0 >> 4)) * 3 + x - (x0 >> 4);
			if (k < 0) return new Slate(x, z);
			return slates[k] == null ? slates[k] = new Slate(x, z) : slates[k];
		}

		/** Some features of mods read and write a chunk instead of the world. */
		private final class Slate extends ProtoChunk {
			final int x, z;

			Slate(int x, int z) {
				super(new ChunkPos(x, z), UpgradeData.EMPTY, world, palettes, null);
				this.x = x;
				this.z = z;
			}

			private BlockPos at(BlockPos p) { return new BlockPos(x << 4 | p.getX() & 15, p.getY(), z << 4 | p.getZ() & 15); }

			@Override public BlockState getBlockState(BlockPos p) { return Stage.this.getBlockState(at(p)); }
			@Override public FluidState getFluidState(BlockPos p) { return Stage.this.getFluidState(at(p)); }
			@Override public BlockState setBlockState(BlockPos p, BlockState s, int flags) {
				var q = at(p);
				var old = Stage.this.getBlockState(q);
				Stage.this.setBlock(q, s, flags, 0);
				return old;
			}
			@Override public int getHeight(Heightmap.Types type, int x, int z) { return Stage.this.getHeight(type, this.x << 4 | x & 15, this.z << 4 | z & 15) - 1; }
			@Override public boolean hasPrimedHeightmap(Heightmap.Types type) { return true; }
			// One of these is what the version of the game asks.
			public Holder<Biome> getNoiseBiome(int x, int y, int z) { return Stage.this.getNoiseBiome(this.x << 2 | x & 3, y, this.z << 2 | z & 3); }
			public Holder<Biome> getBiome(int x, int y, int z) { return getNoiseBiome(x, y, z); }
		}
		@Override public LevelLightEngine getLightEngine() { throw no(); }
		@Override public WorldBorder getWorldBorder() { return world.level().getWorldBorder(); }
		@Override public BlockGetter getChunkForCollisions(int x, int z) { return this; }
		@Override public List<VoxelShape> getEntityCollisions(Entity e, AABB b) { return List.of(); }
		@Override public List<Entity> getEntities(Entity e, AABB b, Predicate<? super Entity> p) { return List.of(); }
		@Override public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> t, AABB b, Predicate<? super T> p) { return List.of(); }
		@Override public List<? extends Player> players() { return List.of(); }
		@Override public void playSound(Entity e, BlockPos p, SoundEvent s, SoundSource c, float v, float t) {}
		@Override public void addParticle(ParticleOptions o, double x, double y, double z, double a, double b, double c) {}
		@Override public void levelEvent(Entity e, int t, BlockPos p, int d) {}
		@Override public void gameEvent(Holder<GameEvent> e, Vec3 p, GameEvent.Context c) {}

		private static UnsupportedOperationException no() { return new UnsupportedOperationException("not available in the LOD preview"); }
	}
}
