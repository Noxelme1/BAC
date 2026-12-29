package dev.seedhorizon;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.StructureAccess;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.BuriedTreasureStructure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.LevelStorageSource;

/**
 * Where this seed puts villages, temples, wrecks and the like, worked out by the game's own code with the numbers it would
 * use. One list for what can be seen from above, and one for what lies in the dark. Thread safe.
 */
final class Buildings {
	/** The farthest chunk a structure may reach from the one it starts in. */
	private static final int REACH = 8;

	/** levels: some of them level the ground. starts: chunks they start in, by squares of 16 chunks, if they could do so in any chunk; or null. */
	private record Kind(StructureSet set, Set<Holder<Biome>> biomes, boolean levels, Shared<long[]> starts) {}

	/** One structure. order: step << 16 | number within the step, which the game's random numbers depend on. */
	static final class Site {
		final StructureStart start;
		final Structure structure;
		final List<StructurePiece> pieces;
		final BoundingBox box;
		final int order;
		/** Its pieces stay as they are. Others look for their height when the first chunk is built. */
		final boolean fixed;
		boolean begun;

		Site(StructureStart s, int order) {
			start = s;
			structure = s.getStructure();
			pieces = s.getPieces();
			box = s.getBoundingBox();
			this.order = order;
			fixed = pieces.stream().allMatch(p -> p instanceof PoolElementStructurePiece);
		}

		boolean meets(int x0, int z0, int x1, int z1) { return box.maxX() >= x0 && box.minX() <= x1 && box.maxZ() >= z0 && box.minZ() <= z1; }

		/** What StructureStart.placeInChunk does, except that a piece that wants more than there is spoils no other one. */
		void place(WorldGenLevel level, ChunkGenerator gen, RandomSource random, int cx, int cz) {
			int low = level.getMinY();
			var chunk = new ChunkPos(cx, cz);
			var in = new BoundingBox(cx * 16, low + 1, cz * 16, cx * 16 + 15, low + level.getHeight() - 1, cz * 16 + 15);
			var first = pieces.getFirst().getBoundingBox();
			var middle = first.getCenter();
			var origin = new BlockPos(middle.getX(), first.minY(), middle.getZ());
			for (var p : pieces) if (p.getBoundingBox().intersects(in)) try {
				p.postProcess(level, null, gen, random, in, chunk, origin);
			} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
				cancelled(e);
				failed(e);
			}
			try {
				structure.afterPlace(level, null, gen, random, in, chunk, new PiecesContainer(pieces));
			} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
				cancelled(e);
				failed(e);
			}
		}
	}

	/** What a mod is told when it asks what stands in or near a chunk. */
	static final class Known extends StructureManager {
		private final List<Site> sites;

		Known(WorldGenLevel level, List<Site> sites) {
			super(level, new WorldOptions(0, !sites.isEmpty(), false), null);
			this.sites = sites;
		}

		@Override public boolean shouldGenerateStructures() { return !sites.isEmpty(); }

		@Override public List<StructureStart> startsForStructure(int cx, int cz, Predicate<Structure> which) {
			return sites.stream().filter(s -> which.test(s.structure) && s.meets(cx * 16, cz * 16, cx * 16 + 15, cz * 16 + 15)).map(s -> s.start).toList();
		}

		@Override public StructureStart getStartForStructure(Structure s, StructureAccess in) {
			if (in instanceof ChunkAccess c) for (var a : sites) if (a.structure == s && a.start.getChunkPos().equals(c.getPos())) return a.start;
			return null;
		}
	}

	/** Nobody wants the result any more, which must not be taken for "there is nothing". */
	private static void cancelled(Throwable e) {
		for (Throwable c = e; c != null; c = c.getCause()) if (c instanceof CancellationException x) throw x;
	}

	private static volatile boolean warned;

	private static void failed(Throwable e) {
		if (!warned) SeedHorizon.LOG.warn("A structure cannot be shown completely in the distance", e);
		warned = true;
	}

	private final Rules world;
	private final SeedTerrain terrain;
	private final ChunkGeneratorStructureState state;
	private final StructureTemplateManager templates;
	private final ResourceKey<net.minecraft.world.level.Level> dimension;
	/** Only what nobody sees from above. */
	private final boolean dark;
	private final List<Kind> kinds = new ArrayList<>();
	private final java.util.IdentityHashMap<Structure, Integer> orders = new java.util.IdentityHashMap<>();
	private final int sea;
	/** By the chunk they start in. Those that look for their height do it once on the exact ground and once on the quick one. */
	private final Shared<List<Site>> exact = new Shared<>(k -> start((int) (k >> 32), (int) k)), quick = new Shared<>(k -> again((int) (k >> 32), (int) k));
	/** Null if the game itself builds the land. */
	private final Distant distant;

	/** Null if the world has none. */
	static Buildings of(Rules world, SeedTerrain terrain, boolean dark) {
		try {
			if (world.level() instanceof ServerLevel l) {
				if (!l.structureManager().shouldGenerateStructures()) return null;
				return new Buildings(world, terrain, l.getChunkSource().getGeneratorState(), l.getServer().getStructureTemplateManager(), l.dimension(), dark);
			}
			if (world.level() == null) return null;
			var state = world.gen().createState(world.registries().lookupOrThrow(Registries.STRUCTURE_SET), world.random(), world.seed());
			return new Buildings(world, terrain, state, models(world), world.level().dimension(), dark);
		} catch (Exception | LinkageError e) {
			SeedHorizon.LOG.warn("Structures of the seed cannot be shown", e);
			return null;
		}
	}

	/** Models of the houses, those of mods as well. It wants the folder of a world with them, so it gets an empty one. */
	private static StructureTemplateManager models(Rules world) throws java.io.IOException {
		var packs = world.files();
		Path none = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve("structures");
		java.nio.file.Files.createDirectories(none);
		try (var folder = LevelStorageSource.createDefault(none).createAccess("none")) {
			return new StructureTemplateManager(packs, folder, Minecraft.getInstance().getFixerUpper(), world.registries().lookupOrThrow(Registries.BLOCK));
		}
	}

	private Buildings(Rules world, SeedTerrain terrain, ChunkGeneratorStructureState state, StructureTemplateManager templates, ResourceKey<net.minecraft.world.level.Level> dimension, boolean dark) {
		this.world = world;
		this.dark = dark;
		this.terrain = terrain;
		distant = terrain.distant;
		this.state = state;
		this.templates = templates;
		this.dimension = dimension;
		sea = world.gen().getSeaLevel();
		int[] number = new int[GenerationStep.Decoration.values().length];
		world.registries().lookupOrThrow(Registries.STRUCTURE).stream().forEach(s -> {
			int step = s.step().ordinal();
			orders.put(s, step << 16 | number[step]++);
		});
		for (var h : state.possibleStructureSets()) {
			var biomes = new HashSet<Holder<Biome>>();
			for (var e : h.value().structures()) if (wanted(e.structure().value())) for (var b : e.structure().value().biomes()) biomes.add(b);
			if (biomes.isEmpty() || !(h.value().placement() instanceof RandomSpreadStructurePlacement || dark && h.value().placement() instanceof ConcentricRingsStructurePlacement)) continue;
			kinds.add(new Kind(h.value(), biomes, h.value().structures().stream().anyMatch(e -> wanted(e.structure().value()) && e.structure().value().terrainAdaptation() != TerrainAdjustment.NONE), starts(h.value())));
		}
	}

	/** The game may start one in every chunk, but does so in few. Asking all chunks around each time would take too long. */
	private Shared<long[]> starts(StructureSet set) {
		var where = set.placement();
		if (where instanceof RandomSpreadStructurePlacement r && r.spacing() > 4) return null;
		return new Shared<>(k -> {
			int x0 = (int) (k >> 32) * 16, z0 = (int) k * 16;
			var out = new it.unimi.dsi.fastutil.longs.LongArrayList();
			for (int z = z0; z < z0 + 16; z++) for (int x = x0; x < x0 + 16; x++) if (where.isStructureChunk(state, x, z)) out.add(Shared.key(x, z));
			return out.toLongArray();
		});
	}

	boolean none() { return kinds.isEmpty(); }

	private boolean wanted(Structure s) { return dark ? !open(s) && !(s instanceof BuriedTreasureStructure) : open(s); }

	/** Whether some of it can be seen from above. */
	private static boolean open(Structure s) {
		// Mines of badlands come out of the slopes, and the roofs of trail ruins out of the ground.
		if (s instanceof MineshaftStructure) return s.biomes().size() > 0 && s.biomes().stream().allMatch(b -> b.is(BiomeTags.IS_BADLANDS));
		if (s instanceof JigsawStructure && s.terrainAdaptation() == TerrainAdjustment.BURY) return true;
		return switch (s.step()) {
			case UNDERGROUND_STRUCTURES, UNDERGROUND_DECORATION, UNDERGROUND_ORES, STRONGHOLDS -> false;
			default -> s.terrainAdaptation() != TerrainAdjustment.BURY && s.terrainAdaptation() != TerrainAdjustment.ENCAPSULATE;
		};
	}

	private static final ThreadLocal<WorldgenRandom> DICE = ThreadLocal.withInitial(() -> new WorldgenRandom(new LegacyRandomSource(0)));

	/** Structures touching a square of blocks (ends included), in the order the game builds them. */
	List<Site> in(int x0, int z0, int x1, int z1, boolean onExact) { return in(x0, z0, x1, z1, onExact, false); }

	/** levels: only those that level the ground. */
	private List<Site> in(int x0, int z0, int x1, int z1, boolean onExact, boolean levels) {
		List<Site> out = null;
		var from = onExact ? exact : quick;
		var seen = new it.unimi.dsi.fastutil.longs.LongArrayList(8);
		var dice = DICE.get();
		int cx0 = (x0 >> 4) - REACH, cz0 = (z0 >> 4) - REACH, cx1 = (x1 >> 4) + REACH, cz1 = (z1 >> 4) + REACH;
		for (var k : kinds) if (k.levels || !levels) {
			if (k.starts != null) {
				for (int gz = cz0 >> 4; gz <= cz1 >> 4; gz++) for (int gx = cx0 >> 4; gx <= cx1 >> 4; gx++) for (long at : k.starts.get(gx, gz)) {
					int x = (int) (at >> 32), z = (int) at;
					if (x < cx0 || z < cz0 || x > cx1 || z > cz1 || seen.contains(at)) continue;
					seen.add(at);
					for (var s : from.get(x, z)) if (s.meets(x0, z0, x1, z1)) {
						if (out == null) out = new ArrayList<>();
						out.add(s);
					}
				}
				continue;
			}
			var spread = (RandomSpreadStructurePlacement) k.set.placement();
			int n = spread.spacing();
			for (int gz = Math.floorDiv(cz0, n); gz <= Math.floorDiv(cz1, n); gz++) for (int gx = Math.floorDiv(cx0, n); gx <= Math.floorDiv(cx1, n); gx++) {
				// What getPotentialStructureChunk does, without leaving five objects behind each time.
				int x, z;
				if (spread.getClass() == RandomSpreadStructurePlacement.class) {
					dice.setLargeFeatureWithSalt(world.seed(), gx, gz, spread.salt());
					int free = n - spread.separation();
					x = gx * n + spread.spreadType().evaluate(dice, free);
					z = gz * n + spread.spreadType().evaluate(dice, free);
				} else {
					// A mod may have a way of its own.
					var at = spread.getPotentialStructureChunk(world.seed(), gx * n, gz * n);
					x = at.x();
					z = at.z();
				}
				if (x < cx0 || z < cz0 || x > cx1 || z > cz1 || seen.contains(Shared.key(x, z))) continue;
				seen.add(Shared.key(x, z));
				for (var s : from.get(x, z)) if (s.meets(x0, z0, x1, z1)) {
					if (out == null) out = new ArrayList<>();
					out.add(s);
				}
			}
		}
		if (out == null) return List.of();
		out.sort(Comparator.comparingInt(s -> s.order));
		return out;
	}

	/** What levels the ground of a square of blocks. */
	record Levelled(List<Beardifier.Rigid> boxes, List<JigsawJunction> joints) {
		/** Only what is near enough to a part of the square, or null if nothing is. A village has hundreds of pieces, and every block asks every one of them. */
		Beardifier near(int x0, int z0, int x1, int z1) {
			var b = new ArrayList<Beardifier.Rigid>();
			var j = new ArrayList<JigsawJunction>();
			BoundingBox all = null;
			for (var o : boxes) if (o.box().intersects(x0 - LEVELS, z0 - LEVELS, x1 + LEVELS, z1 + LEVELS)) {
				b.add(o);
				all = join(all, o.box());
			}
			for (var o : joints) if (o.getSourceX() >= x0 - LEVELS && o.getSourceX() <= x1 + LEVELS && o.getSourceZ() >= z0 - LEVELS && o.getSourceZ() <= z1 + LEVELS) {
				j.add(o);
				all = join(all, new BoundingBox(new BlockPos(o.getSourceX(), o.getSourceGroundY(), o.getSourceZ())));
			}
			return all == null ? null : new Beardifier(b, j, all.inflatedBy(24));
		}
	}

	/** As far as a piece changes the ground around it. */
	private static final int LEVELS = 12;

	/** How the ground is levelled for villages in a square of blocks, or null if it is not. */
	Levelled level(int x0, int z0, int x1, int z1) {
		var boxes = new ArrayList<Beardifier.Rigid>();
		var joints = new ArrayList<JigsawJunction>();
		for (var s : in(x0 - LEVELS, z0 - LEVELS, x1 + LEVELS, z1 + LEVELS, true, true)) {
			var how = s.structure.terrainAdaptation();
			if (how == TerrainAdjustment.NONE) continue;
			for (var p : s.pieces) {
				var box = p.getBoundingBox();
				if (!(p instanceof PoolElementStructurePiece e)) boxes.add(new Beardifier.Rigid(box, how, 0));
				else {
					joints.addAll(e.getJunctions());
					if (e.getElement().getProjection() != StructureTemplatePool.Projection.RIGID) continue;
					boxes.add(new Beardifier.Rigid(box, how, e.getGroundLevelDelta()));
				}
			}
		}
		return boxes.isEmpty() && joints.isEmpty() ? null : new Levelled(boxes, joints);
	}

	/** The land of a mod with the ground it levels for houses. For one thread. */
	Distant.Land graded(Distant.Land land, int x0, int z0, int x1, int z1, boolean onExact) {
		var sites = in(x0 & ~15, z0 & ~15, x1 | 15, z1 | 15, onExact);
		if (sites.stream().noneMatch(s -> s.structure instanceof JigsawStructure)) return land;
		var chunks = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<int[]>();
		return new Distant.Land() {
			@Override public int rock(int x, int z) {
				int cx = x >> 4, cz = z >> 4;
				long k = Shared.key(cx, cz);
				int[] rock = chunks.get(k);
				if (rock == null) {
					rock = NO_ROCK;
					if (sites.stream().anyMatch(s -> s.meets(cx * 16, cz * 16, cx * 16 + 15, cz * 16 + 15))) {
						rock = new int[256];
						for (int i = 0; i < 256; i++) rock[i] = land.rock(cx * 16 + (i & 15), cz * 16 + (i >> 4));
						distant.grade(cx, cz, sites, rock);
					}
					chunks.put(k, rock);
				}
				return rock == NO_ROCK ? land.rock(x, z) : rock[(z & 15) << 4 | x & 15];
			}

			@Override public int water(int x, int z) { return land.water(x, z); }
			@Override public net.minecraft.world.level.block.state.BlockState top(int x, int z, int rock, int water) { return land.top(x, z, rock, water); }
			@Override public Holder<Biome> biome(int x, int z) { return land.biome(x, z); }
		};
	}

	private static final int[] NO_ROCK = {};

	private static BoundingBox join(BoundingBox a, BoundingBox b) { return a == null ? b : BoundingBox.encapsulating(a, b); }

	/** Sets the ground of coarse cells under houses to their floor. */
	void floors(short[] ground, int x0, int z0, int step, int n) {
		for (var s : in(x0, z0, x0 + (n - 1) * step, z0 + (n - 1) * step, true, true)) {
			if (s.structure.terrainAdaptation() == TerrainAdjustment.NONE || s.structure.terrainAdaptation() == TerrainAdjustment.BURY) continue;
			for (var p : s.pieces) if (p instanceof PoolElementStructurePiece e && e.getElement().getProjection() == StructureTemplatePool.Projection.RIGID) {
				var b = p.getBoundingBox();
				for (int z = Math.max(0, Math.ceilDiv(b.minZ() - z0, step)); z < n && z0 + z * step <= b.maxZ(); z++) for (int x = Math.max(0, Math.ceilDiv(b.minX() - x0, step)); x < n && x0 + x * step <= b.maxX(); x++)
					if (ground[z * n + x] != TileData.NONE) ground[z * n + x] = (short) (b.minY() + e.getGroundLevelDelta());
			}
		}
	}

	/** For tests: what starts in a chunk, and whether something could. */
	List<String> names(int cx, int cz) {
		var all = world.registries().lookupOrThrow(Registries.STRUCTURE);
		return exact.get(cx, cz).stream().map(s -> all.getKey(s.structure) + " " + s.box).sorted().toList();
	}

	boolean open(int cx, int cz) { return kinds.stream().anyMatch(k -> k.set.placement().isStructureChunk(state, cx, cz)); }

	static boolean shown(Structure s) { return open(s); }

	void thin() {
		exact.thin(20_000);
		quick.thin(20_000);
		for (var k : kinds) if (k.starts != null) k.starts.thin(20_000);
	}

	private List<Site> start(int cx, int cz) { return start(cx, cz, true); }

	private List<Site> start(int cx, int cz, boolean onExact) {
		var gen = distant == null ? world.gen() : distant.builder(onExact);
		List<Site> out = null;
		for (var k : kinds) {
			if (!k.set.placement().isStructureChunk(state, cx, cz)) continue;
			if (!dark && !fits(gen, k, cx, cz)) continue;
			var s = choose(gen, k.set, new ChunkPos(cx, cz));
			if (s == null || !wanted(s.getStructure()) || distant != null && distant.rejects(s, onExact)) continue;
			if (out == null) out = new ArrayList<>();
			out.add(new Site(s, orders.get(s.getStructure())));
		}
		return out == null ? List.of() : out;
	}

	private List<Site> again(int cx, int cz) {
		// Finding out what really stands there would need the real land.
		if (distant != null) return start(cx, cz, false);
		var out = new ArrayList<Site>();
		for (var s : exact.get(cx, cz)) {
			if (s.fixed) out.add(s);
			else for (var e : world.registries().lookupOrThrow(Registries.STRUCTURE).listElements().toList()) if (e.value() == s.structure) {
				var a = generate(world.gen(), e, new ChunkPos(cx, cz));
				if (a != null) out.add(new Site(a, s.order));
			}
		}
		return out.isEmpty() ? List.of() : out;
	}

	/** Most places have the wrong biome, which is much quicker to find out than what would stand there. The game asks in the middle of the first piece, which may lie beyond the chunk. */
	private boolean fits(ChunkGenerator gen, Kind k, int cx, int cz) {
		// Most of a climate is the same all the way up, so it is remembered from one height to the next.
		var biomes = gen.getBiomeSource().createCachingResolver(world.random());
		for (int z = -8; z <= 12; z += 4) for (int x = -8; x <= 12; x += 4) for (int y = sea; y <= sea + 128; y += 64)
			if (k.biomes.contains(biomes.getNoiseBiome((cx << 2) + x, y >> 2, (cz << 2) + z))) return true;
		return false;
	}

	/** Tries the structures of a set one after the other, as the game does. */
	private StructureStart choose(ChunkGenerator gen, StructureSet set, ChunkPos chunk) {
		if (set.structures().size() == 1) return generate(gen, set.structures().getFirst().structure(), chunk);
		var left = new ArrayList<>(set.structures());
		var random = new WorldgenRandom(new LegacyRandomSource(0));
		random.setLargeFeatureSeed(world.seed(), chunk.x(), chunk.z());
		int sum = left.stream().mapToInt(e -> e.weight()).sum();
		while (!left.isEmpty()) {
			int roll = random.nextInt(sum), i = 0;
			while ((roll -= left.get(i).weight()) >= 0) i++;
			var s = generate(gen, left.get(i).structure(), chunk);
			if (s != null) return s;
			sum -= left.remove(i).weight();
		}
		return null;
	}

	private StructureStart generate(ChunkGenerator gen, Holder<Structure> kind, ChunkPos chunk) {
		var s = kind.value();
		SeedTerrain.ASKS.set(terrain);
		try {
			return s.generate(kind, dimension, world.registries(), gen, gen.getBiomeSource(), world.random().createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.EMPTY_UNCACHED), world.random(), templates, world.seed(), chunk, world, s.biomes()::contains);
		} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
			cancelled(e);
			failed(e);
			return null;
		} finally {
			SeedTerrain.ASKS.remove();
		}
	}
}
