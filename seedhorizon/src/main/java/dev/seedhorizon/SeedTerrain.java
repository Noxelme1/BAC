package dev.seedhorizon;

import static dev.seedhorizon.TileData.*;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.CarverOutput;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.carver.CaveWorldCarver;
import net.minecraft.world.level.levelgen.carver.WorldCarver;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/** Computes tiles straight from the world's own generator settings; no chunks are generated. Thread safe. */
public final class SeedTerrain {
	/** Height of the boxes between whose corners the density is taken to be even. The game's own worlds use 8, mods sometimes less. */
	private int sy = 8;
	/** The same for near land, which has to be right to the block. In the End the game itself uses 4. */
	private int nearSy = 8;
	/** Remembers the last grid of the slow flat noises, which several functions share. Belongs to one dimension: others number their functions alike. */
	/** The game's tools for one thread. Buffers are used again, as for its own chunks, instead of clearing gigabytes of fresh memory. */
	private record Tools(SamplerContext context, DensityBufferPool pool) {}
	private final ThreadLocal<Tools> tools = ThreadLocal.withInitial(() -> {
		var pool = new DensityBufferPool(4);
		return new Tools(SamplerContext.builder().useBufferArena(pool).enableCaches().build(), pool);
	});

	private SamplerContext context() { return tools.get().context; }

	private net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer sampled(DensitySampler sampler, DensityVolume v) {
		var c = context();
		var b = c.acquireBuffer(v);
		sampler.sampleVolume(c, b, v);
		return b;
	}
	/** Up to this cell size the stand-ins for trees are replaced by boxes around the real ones, when there is time. */
	static final int CANOPY_STEP = 16;
	/** Up to this cell size every tree is grown for real. */
	static final int TREE_STEP = 4;
	/** From this step on the cheap depth estimate alone is precise enough for the cell size. */
	private static final int ESTIMATE_ONLY_STEP = 16;

	private final Rules level;
	private final ChunkGenerator gen;
	private final RandomState random;
	private final DensityFunction density, depth;
	/** Same surface as density but without caves, which makes it four times as fast. */
	private final DensityFunction base;
	/** Whether caves may open in the ground, which then is looked at block by block. */
	private final boolean holes;
	boolean holes() { return holes; }
	/** For samples that are at least 8 blocks apart. */
	private final DensityFunction coarse;
	/** Near trees stand on block exact ground. For far ones, where a block is hardly a pixel, a quicker ground will do. */
	private final Flora near, far;
	/** Like far, but only with what is big enough for cells of 4 blocks and more. */
	private final Flora bare;
	private final Skin.Rules rules, farRules;
	/** From this cell size on the ground shows what is usual there, see Skin.farTop. */
	private static final int USUAL_STEP = 64;
	private final MaterialSystem materials;
	private final BlockState filler;
	private final Pillars pillars;
	/** Villages and the like; null for none. */
	private Buildings buildings;
	private final int minY, height, sea;
	int sea() { return sea; }
	private final boolean hasWater;
	private final long seed;
	/** How much depth falls per block of height; 0 if the depth function is no usable height estimate. */
	private final float slope, bias;
	/** How many blocks from the estimate the ground is looked for first, and from which cell size on the estimate is the ground. */
	private final int spread, estimateOnly;
	/** Whether the biomes only depend on the climate, so that whole areas can be asked for at once. Some mods have regions besides. */
	private final boolean quickBiomes;
	private final Climates climates;
	private final ThreadLocal<Long2ObjectLinkedOpenHashMap<Skin>> skins = ThreadLocal.withInitial(Long2ObjectLinkedOpenHashMap::new), farSkins = ThreadLocal.withInitial(Long2ObjectLinkedOpenHashMap::new);
	/** Whether there are carved caves at all, and whether they are the same everywhere. */
	private final boolean digs, sameCarvers;
	/** Whether some of them spare the soil. */
	private final boolean sparing;

	public SeedTerrain(ServerLevel level) { this(Rules.of(level)); }

	public SeedTerrain(Rules level) {
		this.level = level;
		gen = level.gen();
		random = level.random();
		seed = level.seed();
		minY = gen.getMinY();
		height = gen.getGenDepth();
		sea = gen.getSeaLevel();
		if (gen instanceof NoiseBasedChunkGenerator n) {
			var s = n.generatorSettings().value();
			density = s.noiseRouter().finalDensity();
			hasWater = s.defaultFluid().is(Blocks.WATER);
			rules = new Skin.Rules(s.materialRule().value());
			aquifers = s.aquifers().orElse(null);
			fluids = n.globalFluidPicker.get();
			surfaced = true;
			distant = null;
			filler = level.type().hasCeiling() ? Blocks.NETHERRACK.defaultBlockState() : Blocks.STONE.defaultBlockState();
		} else {
			density = null;
			rules = null;
			filler = null;
			boolean lava = false;
			var kinds = new java.util.HashSet<Object>();
			distant = Distant.of(gen, seed);
			for (int k = 0; k < (distant == null ? 32 : 0); k++) {
				var c = gen.getBaseColumn((int) (k / 8 * 6000 + k * 0x9E3779B1L % 500), (int) (k * 0x85EBCA77L % 500), level, random);
				boolean top = false;
				for (int y = minY + height - 1; y >= minY && !top; y--) {
					var s = c.getBlock(y);
					if (s != null && !s.getFluidState().isEmpty()) lava |= s.is(Blocks.LAVA);
					else if (top = s == null || !s.isAir()) kinds.add(s == null ? Blocks.STONE : s.getBlock());
				}
			}
			// Every column tells how high its water stands, if any.
			hasWater = !lava;
			surfaced = distant != null || kinds.size() > 1 || !kinds.contains(Blocks.STONE);
		}
		farRules = rules == null ? null : rules.far();
		pillars = rules == null || !hasWater ? null : new Pillars(random, sea);
		materials = rules == null ? null : Skin.system(random, sea);
		if (density != null && !level.type().hasCeiling()) {
			sy = boxes();
			nearSy = sy == 4 || lowBoxes() ? 4 : sy;
		}
		var guide = !(gen instanceof NoiseBasedChunkGenerator n) || level.type().hasCeiling() ? Guide.NONE
			: Guide.of(random, level.registries().lookupOrThrow(Registries.DENSITY_FUNCTION), n.generatorSettings().value().noiseRouter().depth(), density, this::sounded);
		depth = guide.depth();
		slope = guide.slope();
		bias = guide.bias();
		spread = guide.spread();
		estimateOnly = guide.rough() ? 128 : ESTIMATE_ONLY_STEP;
		climates = gen.getBiomeSource() instanceof MultiNoiseBiomeSource m ? new Climates(m) : null;
		quickBiomes = climates != null && slope != 0 && sameBiomes();
		coarse = density == null ? null : coarse(density);
		base = density == null ? null : withoutCaves();
		holes = density != null && slope != 0;
		floats = density != null && slope == 0 && !hasWater && !level.type().hasCeiling();
		var dug = new java.util.HashSet<java.util.List<Object>>();
		for (var b : gen.getBiomeSource().possibleBiomes()) {
			var list = new java.util.ArrayList<Object>();
			gen.getBiomeGenerationSettings(b).getCarvers().forEach(list::add);
			dug.add(list);
		}
		digs = density != null && dug.stream().anyMatch(l -> !l.isEmpty());
		sameCarvers = dug.size() == 1;
		sparing = dug.stream().flatMap(java.util.List::stream).anyMatch(SeedTerrain::spares);
		near = new Flora(level, gen, new Flora.Ground() {
			@Override public Flora.Area area(int x, int z) { return SeedTerrain.this.area(x, z, true); }
			@Override public Set<Holder<Biome>> all(int cx, int cz) { return SeedTerrain.this.all(cx, cz); }
			@Override public Skin skin(int cx, int cz) { return SeedTerrain.this.skin(skins, rules, cx, cz); }
			@Override public java.util.BitSet open(int cx, int cz) {
				if (density == null) return null;
				hollows.thin(600);
				return hollows.get(cx, cz);
			}
			@Override public BlockState rock() { return filler == null ? Blocks.STONE.defaultBlockState() : filler; }
		}, sea, hasWater);
		far = new Flora(level, gen, new Flora.Ground() {
			@Override public Flora.Area area(int x, int z) { return SeedTerrain.this.area(x, z, false); }
			@Override public Skin skin(int cx, int cz) { return SeedTerrain.this.skin(farSkins, farRules, cx, cz); }
			@Override public Set<Holder<Biome>> all(int cx, int cz) { return near.everywhere(cx, cz); }
		}, sea, hasWater);
		far.exact = false;
		bare = new Flora(level, gen, new Flora.Ground() {
			@Override public Flora.Area area(int x, int z) { return far.area(x >> 6, z >> 6); }
			@Override public Skin skin(int cx, int cz) { return SeedTerrain.this.skin(farSkins, farRules, cx, cz); }
			@Override public Set<Holder<Biome>> all(int cx, int cz) { return near.everywhere(cx, cz); }
		}, sea, hasWater);
		bare.exact = bare.meadows = false;
		near.planter = far.planter = bare.planter = distant != null && distant.plants() ? distant : null;
		structures();
	}

	private Skin skin(ThreadLocal<Long2ObjectLinkedOpenHashMap<Skin>> all, Skin.Rules rules, int cx, int cz) {
		if (rules == null) return null;
		// Setting one up takes as long as asking it a hundred times.
		var known = all.get();
		long k = Shared.key(cx, cz);
		var s = known.getAndMoveToLast(k);
		if (s != null) return s;
		if (known.size() >= 32) known.removeFirst();
		known.putAndMoveToLast(k, s = new Skin(random.materialSystem(), random, rules, filler, cx * 16, cz * 16, 16));
		return s;
	}

	long seed() { return seed; }
	/** Tells tiles that were kept apart from those of other worlds, and from older ones of islands without a lower side. */
	long stamp() { return floats ? seed ^ 0x49534C48L : seed; }

	/** Takes over whether structures are wanted. */
	synchronized void structures() {
		if (Config.INSTANCE.structures == (buildings != null) || density == null && (distant == null || distant.builder(true) == null)) return;
		var b = Config.INSTANCE.structures ? Buildings.of(level, this, false) : null;
		cellars.clear();
		rooms.clear();
		dark = null;
		if (b != null && b.none() || b == null && buildings == null) return;
		buildings = near.buildings = far.buildings = bare.buildings = b;
		near.clear();
		far.clear();
		bare.clear();
		canopies.clear();
		quick.clear();
		caves.clear();
		tunnels.clear();
		hollows.clear();
	}

	/** Structures in the dark, or null if there are none. Only worked out once somebody is below the ground. */
	private volatile Buildings dark;

	private Buildings dark() {
		if (buildings == null || density == null) return null;
		var d = dark;
		if (d == null) synchronized (this) {
			if ((d = dark) == null && (d = Buildings.of(level, this, true)) != null) dark = d;
		}
		return d == null || d.none() ? null : d;
	}

	private final Shared<java.util.Optional<House.Blocks>> rooms = new Shared<>(k -> java.util.Optional.ofNullable(room((int) (k >> 32), (int) k)));
	private final Shared<java.util.Optional<House.Cellar>> cellars = new Shared<>(k -> java.util.Optional.ofNullable(cellar((int) (k >> 32), (int) k)));

	private House.Blocks room(int cx, int cz) { return near.cellar(dark(), cx, cz, this::air); }

	/** Whether a tunnel is there. */
	private boolean air(int x, int y, int z) {
		var c = tunnels.get(x >> 6, z >> 6);
		int[] column = c.open == null ? null : c.open[(z & 63) * 64 + (x & 63)];
		if (column == null) return false;
		int lo = 0, hi = column.length - 1, want = y + 2048;
		while (lo <= hi) {
			int mid = lo + hi >>> 1, at = column[mid] >>> 20;
			if (at == want) return true;
			if (at < want) lo = mid + 1;
			else hi = mid - 1;
		}
		return false;
	}

	private House.Cellar cellar(int cx, int cz) {
		var around = new House.Blocks[9];
		if ((around[4] = rooms.get(cx, cz).orElse(null)) == null) return null;
		for (int i = 0; i < 9; i++) if (i != 4) around[i] = rooms.get(cx + i % 3 - 1, cz + i / 3 - 1).orElse(null);
		return House.cellar(near, cx, cz, around, minY, this::air);
	}

	/** Opens the ground of a tile where structures lie in the dark, and adds what they are built of. */
	private void cellars(TileData t, int x0, int z0) {
		var d = dark();
		if (d == null || d.in(x0 - 1, z0 - 1, x0 + TileData.N, z0 + TileData.N, true).isEmpty()) return;
		d.thin();
		rooms.thin(1000);
		cellars.thin(600);
		for (int cz = z0 - 1 >> 4; cz <= z0 + TileData.N >> 4; cz++) for (int cx = x0 - 1 >> 4; cx <= x0 + TileData.N >> 4; cx++) {
			var c = cellars.get(cx, cz).orElse(null);
			if (c == null) continue;
			int bx = cx * 16 - x0, bz = cz * 16 - z0;
			for (int j = 0; j < 256; j++) {
				int x = bx + (j & 15) + 1, z = bz + (j >> 4) + 1, i = z * W + x;
				if (c.open()[j] == null || x < 0 || z < 0 || x >= W || z >= W || t.ground[i] == NONE) continue;
				if (t.hollow == null) t.hollow = new int[W * W][];
				t.hollow[i] = Caves.join(t.hollow[i], c.open()[j], t.ground[i]);
			}
			if (c.faces() != null && bx >= 0 && bz >= 0 && bx < TileData.N && bz < TileData.N) t.builds.add(new TileData.Built(c.faces(), bx, bz, true));
		}
	}

	private static DensityFunction coarse(DensityFunction f) { return f; }

	/** Looks for the terrain function below the caves and makes sure that it really belongs to this world. */
	private DensityFunction withoutCaves() {
		if (slope == 0) return density;
		var all = new java.util.ArrayList<DensityFunction>();
		for (var f : level.registries().lookupOrThrow(Registries.DENSITY_FUNCTION).listElements().toList()) if (f.key().identifier().getPath().endsWith("sloped_cheese")) all.add(f.value());
		var best = fits(all, 36);
		// Some worlds are no more than the even function that says where the ground is, with caves in it.
		return best != density ? best : fits(java.util.List.of(depth), 10);
	}

	private DensityFunction fits(java.util.List<DensityFunction> all, int fewest) {
		var best = density;
		// An opening of a cave here and there is no reason against one, so only count how often they differ.
		int places = 16;
		for (var f : all) {
			int off = 0;
			for (int i = 0; i < places && off < fewest; i++) {
				int x = i * 5003 & ~3, z = i * -9001 & ~3;
				short[] a = new short[9], b = new short[9];
				float[] est = estimate(x, z, 4, 3, 3);
				fine(a, est, 3, 3, x, z, 4, 4, sy, density);
				fine(b, est, 3, 3, x, z, 4, 4, sy, f);
				for (int j = 0; j < 9; j++) if (Math.abs(a[j] - b[j]) > 3) off++;
			}
			if (off < fewest) {
				fewest = off;
				best = f;
			}
		}
		return best;
	}

	/**
	 * Block exact heights including cave openings. The cheap function without caves says where the surface is, so the
	 * expensive one is only asked around there, and further down only where it finds a hole.
	 */
	/** Returns the top of the water where it is not the sea, for dry holes some height below; NONE elsewhere, null if there is nothing like that. */
	private short[] exact(short[] out, short[] uncut, short[] gap, short[] seen, java.util.BitSet land, float[] est, int n, int x0, int z0) {
		java.util.Arrays.fill(gap, NONE);
		java.util.Arrays.fill(seen, NONE);
		fine(out, est, n, n, x0, z0, 1, 8, sy, base);
		int low = Integer.MAX_VALUE, high = minY;
		for (short y : out) if (y != NONE) {
			low = Math.min(low, y);
			high = Math.max(high, y);
		}
		for (int i = 0; i < out.length; i++) if (out[i] >= sea) land.set(i);
		short[] whole = out.clone();
		var wells = walls ? new Wells() : null;
		short[] pond = null;
		int bottom = Math.max(minY + 1, low - 64);
		var carved = low > high ? null : carved(x0, z0, n, bottom, Math.min(minY + height - 8, high + 24));
		var deep = carved == null || !sparing ? null : carved(x0, z0, n, bottom, Math.min(minY + height - 8, high + 24), true);
		carvings.thin(150);
		carvings.put(x0 >> 6, z0 >> 6, new Carving(low > high ? minY + 1 : bottom, carved));
		java.util.Arrays.fill(uncut, NONE);
		var levelled = buildings == null ? null : buildings.level(x0, z0, x0 + n - 1, z0 + n - 1);
		for (int pz = 0; pz < n; pz += PATCH) for (int px = 0; px < n; px += PATCH) {
			int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
			for (int z = 0; z < PATCH; z++) for (int x = 0; x < PATCH; x++) {
				int y = out[(pz + z) * n + px + x];
				if (y == NONE) continue;
				lo = Math.min(lo, y);
				hi = Math.max(hi, y);
			}
			if (lo > hi) continue;
			var beard = levelled == null ? null : levelled.near(x0 + px, z0 + pz, x0 + px + PATCH - 1, z0 + pz + PATCH - 1);
			int top = Math.min(height, hi - minY + 4), a = Math.max(0, lo - minY - 3), bx0 = 0, bz0 = 0, bx1 = PATCH, bz1 = PATCH;
			boolean raised = false;
			boolean[] open = new boolean[PATCH * PATCH];
			java.util.Arrays.fill(open, true);
			while (true) {
				// The box around columns still without ground. Every single block is asked for: the game interpolates parts of the function on their own.
				int sx = bx1 - bx0, sz = bz1 - bz0, ny = top - a, y0 = minY + a;
				var v = new DensityVolume(sx, ny, sz, x0 + px + bx0, y0, z0 + pz + bz0, 1, 1, 1);
				var buf = sampled(random.getSampler(density), v);
				if (beard != null) add(beard, buf, v);
				if (!raised && top < height) {
					// The quick look can miss a peak, which then reaches the highest sample.
					boolean cut = false;
					for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) cut |= buf.get(v.indexUnchecked(x, ny - 1, z)) > 0;
					if (cut) {
						buf.close();
						top = Math.min(height, top + 24);
						continue;
					}
				}
				if (!raised) seen[pz / PATCH * (n / PATCH) + px / PATCH] = (short) y0;
				raised = true;
				int nx0 = PATCH, nz0 = PATCH, nx1 = 0, nz1 = 0;
				for (int z = bz0; z < bz1; z++) for (int x = bx0; x < bx1; x++) {
					if (!open[z * PATCH + x]) continue;
					int k = ny - 1;
					int column = (pz + z) * n + px + x;
					for (; k >= 0; k--) {
						float d = buf.get(v.indexUnchecked(x - bx0, k, z - bz0));
						// In a hole the game builds walls of rock between water and air, and does not dig them away either.
						boolean wall = wells != null && y0 + k < whole[column];
						if (d <= 0) {
							int fill = wall ? wells.at(x0 + px + x, y0 + k, z0 + pz + z, d) : Caves.AIR;
							if (fill == Caves.WATER && whole[column] >= sea) pond = pond(pond, column, y0 + k + 1);
							if (fill != Caves.ROCK) continue;
						}
						if (uncut[column] == NONE) {
							uncut[column] = (short) (y0 + k + 1);
							for (int j = 0, i = ((y0 + k - minY) * n + pz + z) * n + px + x; deep != null && j < SOIL && i >= 0; j++, i -= n * n) carved.set(i, carved.get(i) && deep.get(i));
						}
						if (carved == null || !carved.get(((y0 + k - minY) * n + pz + z) * n + px + x)) break;
						int fill = wall ? wells.at(x0 + px + x, y0 + k, z0 + pz + z, 0) : Caves.AIR;
						if (fill == Caves.WATER && whole[column] >= sea) pond = pond(pond, column, y0 + k + 1);
						if (fill == Caves.ROCK) break;
					}
					if (k >= 0) {
						open[z * PATCH + x] = false;
						out[(pz + z) * n + px + x] = (short) (y0 + k + 1);
						for (int j = k - 1; j >= 0; j--) if (buf.get(v.indexUnchecked(x - bx0, j, z - bz0)) <= 0 || carved != null && carved.get(((y0 + j - minY) * n + pz + z) * n + px + x)) {
							gap[(pz + z) * n + px + x] = (short) (y0 + j + 1);
							break;
						}
						continue;
					}
					out[(pz + z) * n + px + x] = NONE;
					nx0 = Math.min(nx0, x);
					nz0 = Math.min(nz0, z);
					nx1 = Math.max(nx1, x + 1);
					nz1 = Math.max(nz1, z + 1);
				}
				buf.close();
				if (nx1 == 0 || a == 0) break;
				bx0 = nx0;
				bz0 = nz0;
				bx1 = nx1;
				bz1 = nz1;
				top = a;
				a = Math.max(0, a - 16);
			}
		}
		if (wells == null || !hasWater) return pond;
		for (int i = 0; i < out.length; i++) if (out[i] < sea && out[i] != NONE && whole[i] >= sea && (pond == null || pond[i] == NONE)) pond = pond(pond, i, out[i]);
		// Ground water may stand lower than the sea. That only shows from the shore on, as far as it is dry.
		var ask = new it.unimi.dsi.fastutil.ints.IntArrayList();
		boolean[] asked = new boolean[n * n];
		for (int i = 0; i < out.length; i++) {
			if (whole[i] == NONE || whole[i] >= sea) continue;
			int x = i % n, z = i / n;
			if (x == 0 || z == 0 || x == n - 1 || z == n - 1 || whole[i - 1] >= sea || whole[i + 1] >= sea || whole[i - n] >= sea || whole[i + n] >= sea) {
				ask.add(i);
				asked[i] = true;
			}
		}
		for (int q = 0; q < ask.size(); q++) {
			int i = ask.getInt(q), x = i % n, z = i / n, y = sea, kind = Caves.AIR;
			// Open air counts as density below 0, how far does not matter this close to it.
			while (y > out[i] && (kind = wells.at(x0 + x, y - 1, z0 + z, -.05f)) == Caves.AIR) y--;
			if (y == sea && kind == Caves.WATER) continue;
			if (kind == Caves.ROCK) out[i] = uncut[i] = (short) y;
			pond = pond(pond, i, y);
			for (int d = 0; d < 4; d++) {
				int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0), k = nz * n + nx;
				if (nx < 0 || nz < 0 || nx >= n || nz >= n || asked[k] || whole[k] == NONE || whole[k] >= sea) continue;
				asked[k] = true;
				ask.add(k);
			}
		}
		return pond;
	}

	private static short[] pond(short[] known, int column, int top) {
		if (known == null) java.util.Arrays.fill(known = new short[Flora.AREA * Flora.AREA], NONE);
		if (known[column] < top) known[column] = (short) top;
		return known;
	}

	/** Blocks of a square of chunks that caves and canyons of the older kind take away, dug by the game's own code, by height above minY, z and x; null for none. */
	private java.util.BitSet carved(int x0, int z0, int n, int low, int high) { return carved(x0, z0, n, low, high, false); }

	/** How deep grass and dirt or sand lie on the rock, most of the time. */
	private static final int SOIL = 4;

	/** Up to 26.2 a mod may forbid them to dig through the soil. */
	private static boolean spares(Object carver) { return false; }

	/** @param all only those that dig through everything */
	private java.util.BitSet carved(int x0, int z0, int n, int low, int high, boolean all) {
		if (!digs) return null;
		var digger = new Digger(x0, z0, n, minY, low, high);
		var context = VerticalAnchor.Context.from(gen, level);
		var dice = new WorldgenRandom(new LegacyRandomSource(0));
		var resolver = sameCarvers ? null : gen.getBiomeSource().createUncachedResolver(random);
		int cx = x0 >> 4, cz = z0 >> 4, w = n >> 4;
		var any = gen.getBiomeSource().possibleBiomes().iterator().next();
		var same = resolver == null ? carvers(any) : null;
		// Which numbers a chunk starts with only depends on these two.
		long[] a = new long[MOST_CARVERS], b = new long[MOST_CARVERS];
		for (int i = 0; i < MOST_CARVERS; i++) {
			dice.setSeed(seed + i);
			a[i] = dice.nextLong();
			b[i] = dice.nextLong();
		}
		for (int z = cz - 8; z < cz + w + 8; z++) for (int x = cx - 8; x < cx + w + 8; x++) {
			int i = -1;
			for (var c : same != null ? same : carvers(resolver.getNoiseBiome(x << 2, 0, z << 2))) {
				i++;
				if (i < MOST_CARVERS) dice.setSeed(x * a[i] ^ z * b[i] ^ seed + i);
				else dice.setLargeFeatureSeed(seed + i, x, z);
				if (!c.isStartChunk(dice) || all && spares(c)) continue;
				var from = new ChunkPos(x, z);
				if (c instanceof CaveWorldCarver cave) {
					digger.caves(cave, r -> cave.y().sample(r, context), dice, from);
					continue;
				}
				for (int tz = Math.max(cz, z - 8); tz <= Math.min(cz + w - 1, z + 8); tz++) for (int tx = Math.max(cx, x - 8); tx <= Math.min(cx + w - 1, x + 8); tx++) {
					int ox = (tx - cx) * 16, oz = (tz - cz) * 16;
					dice.setLargeFeatureSeed(seed + i, x, z);
					c.isStartChunk(dice);
					c.carve(context, dice, new ChunkPos(tx, tz), from, new CarverOutput() {
						@Override public int minY() { return low; }
						@Override public int maxY() { return high; }
						@Override public void carve(int bx, int by, int bz) { digger.set(ox + (bx & 15), by, oz + (bz & 15)); }
					});
				}
			}
		}
		return digger.any || all ? java.util.BitSet.valueOf(digger.bits) : null;
	}

	private static final int MOST_CARVERS = 8;

	private java.util.List<WorldCarver> carvers(Holder<Biome> biome) {
		var out = new java.util.ArrayList<WorldCarver>();
		for (var c : gen.getBiomeGenerationSettings(biome).getCarvers()) out.add(c.value());
		return out;
	}

	private static final int PATCH = 16;

	/** Blocks dug in 64x64 columns, from a height upwards; set may be null. */
	private record Carving(int low, java.util.BitSet set) {}
	/** Only the last few. If one is missing, everything counts as not known yet. */
	private final Shared<Carving> carvings = new Shared<>(k -> new Carving(Integer.MAX_VALUE / 2, null));
	private final Shared<Caves> caves = new Shared<>(k -> dig((int) (k >> 32), (int) k, false)), tunnels = new Shared<>(k -> dig((int) (k >> 32), (int) k, true));
	private Aquifer.Config aquifers;
	private Aquifer.FluidPicker fluids;

	/** For tests. */
	public static volatile boolean walls = true;

	/** The game keeps one per chunk. Larger ones say the same and share the slow part between neighbours. The ground and the caves below it are mostly worked out one after the other, and need the same ones. */
	private final ThreadLocal<java.util.Map<Long, Aquifer>> aquifersNear = ThreadLocal.withInitial(() -> new java.util.LinkedHashMap<>(32, .75f, true) {
		@Override protected boolean removeEldestEntry(java.util.Map.Entry<Long, Aquifer> e) { return size() > 12; }
	});

	/** What the game fills open blocks with. For one thread. */
	private final class Wells {
		private final java.util.Map<Long, Aquifer> squares = aquifersNear.get();
		private Aquifer last;
		private int lastX = Integer.MAX_VALUE, lastZ;

		int at(int x, int y, int z, float d) {
			if (x >> 6 != lastX || z >> 6 != lastZ) {
				lastX = x >> 6;
				lastZ = z >> 6;
				last = squares.computeIfAbsent(Shared.key(lastX, lastZ), k -> aquifers == null ? Aquifer.createDisabled(fluids) : aquifers.create(random.samplersWithContext(context()),
					random.getOrCreateRandomFactory(Identifier.withDefaultNamespace("aquifer")), new DensityVolume(64, height, 64, lastX * 64, minY, lastZ * 64, 1, 1, 1), fluids));
			}
			var s = last.computeSubstance(x, y, z, d);
			return s == null ? Caves.ROCK : s.isAir() ? Caves.AIR : s.is(Blocks.WATER) ? Caves.WATER : s.is(Blocks.LAVA) ? Caves.LAVA : Caves.ROCK;
		}
	}

	private final Shared<java.util.BitSet> hollows = new Shared<>(k -> hollow((int) (k >> 32) * 16, (int) k * 16));

	/** Every block of a chunk that is not rock, by height above minY, z and x. */
	private java.util.BitSet hollow(int x0, int z0) {
		var volume = new DensityVolume(16, height, 16, x0, minY, z0, 1, 1, 1);
		var out = carved(x0, z0, 16, minY + 1, minY + height - 8);
		if (out == null) out = new java.util.BitSet(256 * height);
		else out = (java.util.BitSet) out.clone();
		var buf = sampled(random.getSampler(density), volume);
		for (int y = 0; y < height; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) if (!(buf.get(volume.indexUnchecked(x, y, z)) > 0)) out.set((y * 16 + z) * 16 + x);
		buf.close();
		return out;
	}

	private Caves dig(int ax, int az, boolean deep) {
		var water = new Wells();
		var dug = new java.util.HashMap<Long, java.util.Optional<java.util.BitSet>>();
		// The game puts rock around rooms that would lie in a cave.
		var levels = deep ? dark() : null;
		var levelled = levels == null ? null : levels.level(ax * 64 - 16, az * 64 - 16, ax * 64 + 79, az * 64 + 79);
		return Caves.of(ax, az, new Caves.Rock() {
			@Override public Flora.Area area(int x, int z) { return near.area(x, z); }

			@Override public float[] brick(int cx, int cy, int cz) {
				var volume = new DensityVolume(16, 16, 16, cx * 16, minY + cy * 16, cz * 16, 1, 1, 1);
				var buf = sampled(random.getSampler(density), volume);
				var beard = levelled == null ? null : levelled.near(cx * 16, cz * 16, cx * 16 + 15, cz * 16 + 15);
				if (beard != null) add(beard, buf, volume);
				// The ground nearby was worked out just before this, together with what is dug there.
				var known = carvings.get(cx >> 2, cz >> 2);
				boolean here = known.low <= minY + cy * 16;
				if (!here && deep && cx >> 2 == ax && cz >> 2 == az) return cut(buf, volume, dug.computeIfAbsent(Long.MAX_VALUE, k -> java.util.Optional.ofNullable(carved(ax * 64, az * 64, 64, minY + 1, Math.min(known.low + 16, minY + height - 8)))).orElse(null), 64, (cx & 3) * 16, (cz & 3) * 16, cy);
				var cut = here ? known.set : dug.computeIfAbsent(Shared.key(cx, cz), k -> java.util.Optional.ofNullable(carved(cx * 16, cz * 16, 16, minY + 1, Math.min(known.low + 16, minY + height - 8)))).orElse(null);
				return cut(buf, volume, cut, here ? 64 : 16, here ? (cx & 3) * 16 : 0, here ? (cz & 3) * 16 : 0, cy);
			}

			private float[] cut(net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer buf, DensityVolume volume, java.util.BitSet cut, int n, int dx, int dz, int cy) {
				float[] out = new float[4096];
				for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
					int h = cy * 16 + y;
					float d = buf.get(volume.indexUnchecked(x, y, z));
					// Dug blocks count as density 0 in the game.
					out[y << 8 | z << 4 | x] = cut != null && cut.get((h * n + dz + z) * n + dx + x) ? 0 : d;
				}
				buf.close();
				return out;
			}

			@Override public int fill(int x, int y, int z, float d) { return water.at(x, y, z, d); }
		}, minY, height, sea, hasWater, deep);
	}

	/** For tests. */
	public String why(int x, int y, int z) {
		var fresh = SamplerContext.builder().enableCaches().build();
		var volume = new DensityVolume(16, height, 16, x & ~15, minY, z & ~15, 1, 1, 1);
		var set = carved(x & ~15, z & ~15, 16, minY + 1, minY + height - 8);
		boolean cut = set != null && set.get(((y - minY) * 16 + (z & 15)) * 16 + (x & 15));
		var known = carvings.get(x >> 6, z >> 6);
		boolean cut2 = known.set != null && y >= known.low && known.set.get(((y - minY) * 64 + (z & 63)) * 64 + (x & 63));
		float d = random.sampleBlockValueUncached(density, x, y, z);
		var id = Identifier.withDefaultNamespace("aquifer");
		String s = "";
		for (var c : new SamplerContext[]{fresh, context(), SamplerContext.EMPTY_UNCACHED}) s += " " + aquifers.create(random.samplersWithContext(c), random.getOrCreateRandomFactory(id), volume, fluids).computeSubstance(x, y, z, cut ? 0 : d);
		var w = new Wells();
		s += " with -.05: " + w.at(x, y, z, -.05f) + " with it: " + w.at(x, y, z, d) + " water " + near.area(x >> 6, z >> 6).water((z & 63) * 64 + (x & 63), sea);
		return "density " + d + " cut " + cut + " " + cut2 + " low " + known.low + s + " " + column(x, z);
	}

	private String column(int x, int z) {
		var a = near.area(x >> 6, z >> 6);
		int i = (z & 63) * 64 + (x & 63);
		var c = caves.get(x >> 6, z >> 6);
		return "ground " + a.ground()[i] + " gap " + (a.gap() == null ? "-" : a.gap()[i] + " seen " + a.seen()[(z >> 4 & 3) * 4 + (x >> 4 & 3)]) + " dry " + a.dry(i) + " pool " + (c.pools == null ? "-" : c.pools[i]);
	}

	/** For tests: open blocks below the ground of a chunk's columns, by z and x. */
	public int[][] openBlocks(int cx, int cz) { return openBlocks(cx, cz, false); }

	public int[][] openBlocks(int cx, int cz, boolean deep) {
		var c = (deep ? tunnels : caves).get(cx >> 2, cz >> 2);
		var out = new int[256][];
		if (c.open != null) for (int i = 0; i < 256; i++) out[i] = c.open[((cz & 3) * 16 + i / 16) * 64 + (cx & 3) * 16 + i % 16];
		return out;
	}

	/** Block resolution surface for placing trees. */
	@SuppressWarnings("unchecked")
	/** What stands for the ground where there is none all the way down: below the sea it is water down to the end of the world, elsewhere nothing. */
	private short bottom() { return hasWater && sea > minY + 1 ? (short) (minY + 1) : NONE; }

	private Flora.Area area(int x0, int z0, boolean exact) {
		int n = Flora.AREA;
		tools.get().pool.garbageCollect();
		short[] g = new short[n * n], uncut = exact ? new short[n * n] : g;
		// Only tells where to look for the ground, so few samples are enough.
		float[] est = slope == 0 ? null : toHeight(smooth(random.getSampler(depth), x0, z0, 1, 16, n, n));
		short[] gap = exact && holes ? new short[n * n] : null, seen = gap == null ? null : new short[16];
		var land = gap == null ? null : new java.util.BitSet(n * n);
		short[] pond = null;
		var given = density == null && exact ? new BlockState[n * n] : null;
		Distant.Land quick = null;
		if (density == null) {
			java.util.Arrays.fill(pond = new short[n * n], NONE);
			quick = distant == null || exact && !distant.near() ? null : exact ? distant.land(x0, z0, 1, n, false) : distant.rough(x0, z0, n);
			if (quick != null && buildings != null) quick = buildings.graded(quick, x0, z0, x0 + n - 1, z0 + n - 1, exact);
			columns(g, pond, given, x0, z0, 1, n, n, quick);
			uncut = g;
		} else if (exact && gap == null) {
			fine(g, est, n, n, x0, z0, 1, 4, nearSy, density);
			System.arraycopy(g, 0, uncut, 0, g.length);
		} else if (exact) pond = exact(g, uncut, gap, seen, land, est, n, x0, z0);
		else fine(g, est, n, n, x0, z0, 1, 8, sy, base);
		if (density != null && bottom() != NONE) for (int i = 0; i < g.length; i++) {
			if (g[i] == NONE) g[i] = bottom();
			if (uncut[i] == NONE) uncut[i] = bottom();
		}
		short[] at = new short[256];
		for (int i = 0; i < 256; i++) at[i] = g[(i / 16 * 4 + 2) * n + i % 16 * 4 + 2];
		var biomes = new Holder[256];
		var styles = new Surface.Style[256];
		Map<Holder<Biome>, Surface.Style> known = new IdentityHashMap<>();
		// A coarser look is a little off at borders, which is enough to give other trees.
		var lookup = biomes(x0, z0, 4, exact ? 4 : 8, 16);
		for (int i = 0; i < 256; i++) {
			biomes[i] = quick != null ? quick.biome(x0 + i % 16 * 4, z0 + i / 16 * 4) : lookup.at(i, x0 + i % 16 * 4, at[i] == NONE ? sea : at[i], z0 + i / 16 * 4);
			styles[i] = known.computeIfAbsent((Holder<Biome>) biomes[i], Surface::style);
		}
		// On quick ground only these need it: they have trees on the hills, but not on the sand below.
		boolean picky = density != null && known.values().stream().anyMatch(s -> s.top() == Blocks.COARSE_DIRT && s.trees().density() > 0);
		var covers = given != null ? given : rules != null && (exact || picky) ? new BlockState[n * n] : null;
		return new Flora.Area(g, biomes, styles, uncut, gap, seen, land, pond, covers, raise(g, uncut, styles, pond, covers, x0, z0));
	}

	/** Puts needles and icebergs on the ground. Returns the ground without them, or null if there are none. */
	private short[] raise(short[] g, short[] uncut, Surface.Style[] styles, short[] pond, BlockState[] covers, int x0, int z0) {
		boolean any = false;
		for (var s : styles) any |= s.pillars() != Pillars.NONE;
		if (!any || pillars == null) return null;
		int n = Flora.AREA;
		short[] rock = g.clone();
		var source = gen.getBiomeSource().createUncachedResolver(random);
		// Every block asks about one of the eight points around it, so most points are asked for again and again.
		var asked = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Holder<Biome>>();
		var exact = new net.minecraft.world.level.biome.BiomeManager((x, y, z) -> {
			long k = net.minecraft.core.BlockPos.asLong(x, y, z);
			var b = asked.get(k);
			if (b == null) asked.put(k, b = source.getNoiseBiome(x, y, z));
			return b;
		}, net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(seed));
		Map<Holder<Biome>, Surface.Style> known = new IdentityHashMap<>();
		for (int q = 0; q < 256; q++) {
			int qx = q % 16, qz = q / 16;
			boolean near = false, same = qx > 0 && qz > 0 && qx < 15 && qz < 15;
			for (int d = 0; d < 9; d++) {
				int nx = qx + d % 3 - 1, nz = qz + d / 3 - 1;
				if (nx < 0 || nz < 0 || nx > 15 || nz > 15) continue;
				near |= styles[nz * 16 + nx].pillars() != Pillars.NONE;
				same &= styles[nz * 16 + nx] == styles[q];
			}
			if (!near) continue;
			for (int k = 0; k < 16; k++) {
				int x = qx * 4 + k % 4, z = qz * 4 + k / 4, i = z * n + x, y = rock[i];
				if (y == NONE) continue;
				// Biome borders are ragged.
				var s = same ? styles[q] : known.computeIfAbsent(exact.getBiome(new net.minecraft.core.BlockPos(x0 + x, Math.max(y, sea), z0 + z)), Surface::style);
				if (s.pillars() == Pillars.NEEDLES) {
					if (uncut[i] < sea || pond != null && pond[i] > y) continue;
					g[i] = (short) Math.max(y, pillars.needle(x0 + x, z0 + z));
				} else if (s.pillars() == Pillars.ICEBERGS) {
					int b = pillars.berg(s.biome(), x0 + x, z0 + z, y);
					if (b == Integer.MIN_VALUE) continue;
					g[i] = (short) (b >> 1);
					if (covers != null) covers[i] = berg(b).defaultBlockState();
				} else continue;
				if (g[i] != y) uncut[i] = (short) Math.max(uncut[i], g[i]);
			}
		}
		return rock;
	}

	private static Block berg(int b) { return (b & 1) == 0 ? Blocks.PACKED_ICE : Blocks.SNOW_BLOCK; }

	/** Up to this cell size needles and icebergs are shown. Where they end, one sees an edge in the frozen sea. */
	private static final int PILLAR_STEP = 128;

	/** What decorating a single chunk adds, in the order the game places it. */
	public Voxels treesOf(int cx, int cz) { return near.chunk(cx, cz); }

	/** How many of n climates get another biome than from the game itself. */
	public int wrongBiomes(int n) {
		var dice = new java.util.Random(5);
		float[] c = new float[6];
		int wrong = 0;
		for (int i = 0; i < n; i++) {
			if (i % 50 == 0) for (int k = 0; k < 6; k++) c[k] = dice.nextFloat() * 2 - 1;
			else for (int k = 0; k < 6; k++) c[k] += (dice.nextFloat() - .5f) * .02f;
			var t = Climate.target(c[0], c[1], c[2], c[3], (dice.nextFloat() - .5f) * .1f, c[5]);
			if (climates.at(t) != ((MultiNoiseBiomeSource) gen.getBiomeSource()).getNoiseBiome(t)) wrong++;
		}
		return wrong;
	}

	/** For tests: how the shortcuts fit this world. */
	public String kind() { return "density " + (density != null) + ", water " + hasWater + ", surfaced " + surfaced + ", slope " + slope + ", bias " + bias + ", spread " + spread + ", estimate from " + estimateOnly + ", quick biomes " + quickBiomes + ", ground without caves " + (base != density) + ", boxes " + sy + "/" + nearSy + ", carved " + digs + ", sea " + sea + ", heights " + minY + "+" + height; }

	/** For tests: how many of n places get another biome near the surface than from the game. */
	public String biomesWrong(int n) {
		var r = gen.getBiomeSource().createUncachedResolver(random);
		var wrong = new java.util.TreeMap<String, Integer>();
		int count = 0, areas = Math.max(1, n / 256);
		for (int k = 0; k < areas; k++) {
			int x0 = (int) (k * 0x9E3779B1L % 3000) * 64, z0 = (int) (k * 0x85EBCA77L % 3000) * 64;
			var a = area(x0, z0, true);
			for (int i = 0; i < 256; i++) {
				int x = x0 + i % 16 * 4, z = z0 + i / 16 * 4, y = a.ground()[(i / 16 * 4 + 2) * 64 + i % 16 * 4 + 2];
				if (y == NONE) y = sea;
				var game = r.getNoiseBiome(x >> 2, (hasWater ? Math.max(y, sea) : y) >> 2, z >> 2);
				if (game == a.biomes()[i]) continue;
				count++;
				wrong.merge(game.getRegisteredName() + " as " + a.biomes()[i].getRegisteredName(), 1, Integer::sum);
			}
		}
		return count + " of " + areas * 256 + " wrong " + wrong.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(6).toList();
	}

	/** For tests: the block trees find on top of the ground. */
	public BlockState coverAt(int x, int z) { return near.cover(near.area(x >> 6, z >> 6), x, z, null, near.biomes); }

	/** For tests: works out the ground there and keeps it. */
	public void groundOf(int ax, int az) { near.area(ax, az); }

	/** The 64x64 surface trees are placed on. */
	public short[] placementGround(int x0, int z0) { return area(x0, z0, true).ground(); }

	/** Whether a mod cuts streams into this land. */
	boolean hasStreams() { return near.cuts(); }

	/** The 4x4 chunks of an area of 64 blocks as they look with the streams of a mod, null for those without. */
	Explored.Chunk[] streams(int ax, int az) {
		var out = new Explored.Chunk[16];
		TileData t = null;
		for (int c = 0; c < 16; c++) {
			int cx = ax * 4 + c % 4, cz = az * 4 + c / 4;
			var cut = near.cutOf(cx, cz);
			boolean beside = false;
			for (int i = 0; i < 9; i++) beside |= near.cutOf(cx + i % 3 - 1, cz + i / 3 - 1) != null;
			// Houses are a part of the land already, and would get lost.
			if (!beside || near.built(cx, cz)) continue;
			Voxels trees = Config.INSTANCE.trees ? near.wet(cx, cz) : new Voxels();
			// Next to a stream only the trees may be others.
			if (cut == null && (!Config.INSTANCE.trees || trees.pos.equals(near.dry(cx, cz).pos))) continue;
			if (t == null) t = tile(ax * 64, az * 64, 1, false);
			var to = out[c] = new Explored.Chunk();
			trees.plants();
			to.trees = trees;
			for (int j = 0; j < 256; j++) {
				int lx = c % 4 * 16 + j % 16, lz = c / 4 * 16 + j / 16, i = TileData.idx(lx, lz), wx = ax * 64 + lx, wz = az * 64 + lz;
				if (cut != null && cut.there().get(j)) {
					int g = cut.ground()[j];
					t.ground[i] = (short) g;
					t.water[i] = NONE;
					surface(t, i, near.styleAt(wx, wz), cut.top()[j].getBlock(), null, wx, g, wz, 0, 0, 1, cut.water()[j]);
				}
				to.ground[j] = t.ground[i]; to.water[j] = t.water[i];
				to.topLook[j] = t.topLook[i]; to.sideLook[j] = t.sideLook[i];
				to.topColor[j] = t.topColor[i]; to.sideColor[j] = t.sideColor[i];
				to.waterColor[j] = t.waterColor[i];
			}
		}
		return out;
	}

	/** Every biome in a chunk from top to bottom. */
	private Set<Holder<Biome>> all(int cx, int cz) {
		var r = gen.getBiomeSource().createUncachedResolver(random);
		Set<Holder<Biome>> out = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
		int low = level.getMinY() >> 2, high = (level.getMinY() + level.getHeight() >> 2) - 1;
		for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++) {
			int qx = (cx << 2) + x, qz = (cz << 2) + z;
			Holder<Biome> last = null;
			// No layer of caves is as thin as 16 blocks. Only where two of them meet a third one may lie in between.
			for (int y = low; ; y = Math.min(y + 4, high)) {
				var b = r.getNoiseBiome(qx, y, qz);
				out.add(b);
				if (last != null && b != last) for (int k = Math.max(low, y - 3); k < y; k++) out.add(r.getNoiseBiome(qx, k, qz));
				last = b;
				if (y == high) break;
			}
		}
		return out;
	}

	private interface BiomeLookup { Holder<Biome> at(int index, int x, int y, int z); }

	/** Biomes of an n x n grid. Samples the climate in one go where possible; g is the spacing of those samples. */
	private BiomeLookup biomes(int x0, int z0, int step, int g, int n) {
		if (quickBiomes) return quick(x0, z0, step, g, n);
		// Mods may choose in ways of their own, which has to be left to them. Asking for a block of 16 costs about as much as for one point.
		var source = gen.getBiomeSource();
		if (step > 8) {
			var r = source.createCachingResolver(random);
			return (i, x, y, z) -> r.getNoiseBiome(x >> 2, (hasWater ? Math.max(y, sea) : y) >> 2, z >> 2);
		}
		var climate = random.createClimateSampler(context());
		var blocks = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<net.minecraft.world.level.biome.NoiseBiomeResolver>();
		return (i, x, y, z) -> {
			if (hasWater) y = Math.max(y, sea);
			long key = net.minecraft.core.SectionPos.asLong(x >> 4, y >> 4, z >> 4);
			var r = blocks.get(key);
			if (r == null) blocks.put(key, r = source.createResolverForChunk(climate, x >> 4 << 2, y >> 4 << 2, z >> 4 << 2, 4, 4, 4));
			return r.getNoiseBiome(x >> 2, y >> 2, z >> 2);
		};
	}

	private BiomeLookup quick(int x0, int z0, int step, int g, int n) {
		var c = random.createClimateSampler(context());
		float[] t = smooth(c.temperature().sampler(), x0, z0, step, g, n, n), h = smooth(c.humidity().sampler(), x0, z0, step, g, n, n),
			co = smooth(c.continentalness().sampler(), x0, z0, step, g, n, n), e = smooth(c.erosion().sampler(), x0, z0, step, g, n, n),
			w = smooth(c.weirdness().sampler(), x0, z0, step, g, n, n);
		// At the surface depth is about zero by definition.
		return (i, x, y, z) -> climates.at(Climate.target(t[i], h[i], co[i], e[i], 0, w[i]));
	}

	/** The ground of a column without knowing anything about it. */
	private int sounded(int x, int z) { return sounded(x, z, sy); }

	private int sounded(int x, int z, int sy) {
		short[] y = new short[1];
		finePatch(y, null, 1, 0, 0, 1, 1, x, z, 1, 4, sy, density, false);
		return y[0];
	}

	/** Whether boxes 8 high find the same ground as looking at every block, or have to be lower. */
	private int boxes() {
		int places = 24, wrong = 0, lower = 0;
		for (int k = 0; k < places; k++) {
			int x = (int) (k * 0x9E3779B1L % 40000) & ~3, z = (int) (k * 0x85EBCA77L % 40000) & ~3, y = sounded(x, z, 8);
			// Mostly one column in a box of its own, so that only the height matters.
			int low = sounded(x, z, 4);
			if (Math.abs(y - low) <= 2) continue;
			int real = sounded(x, z, 1);
			if (Math.abs(y - real) > 2) wrong++;
			if (Math.abs(low - real) > 2) lower++;
		}
		return wrong > places / 8 && lower < wrong ? 4 : 8;
	}

	/** Whether boxes 8 high are off by a block or two where lower ones are not. Much of the End is empty, so it takes more places. */
	private boolean lowBoxes() {
		int better = 0, worse = 0;
		for (int k = 0; k < 160 && better + worse < 12; k++) {
			int x = (int) (k * 0x9E3779B1L % 40000) & ~3, z = (int) (k * 0x85EBCA77L % 40000) & ~3, high = sounded(x, z, 8), low = sounded(x, z, 4);
			if (high == low) continue;
			int real = sounded(x, z, 1);
			if (low == real) better++;
			else if (high == real) worse++;
		}
		return better > 2 && better > worse * 2;
	}

	/** Compares the quick way to biomes with the game's in a few places. */
	private boolean sameBiomes() {
		var game = gen.getBiomeSource().createUncachedResolver(random);
		// Some libraries of mods swap biomes in some places only, whatever the climate. Then the climate alone does not tell.
		var c = random.createClimateSampler(context());
		int swapped = 0;
		for (int k = 0; k < 300; k++) {
			int x = (int) (k * 0x9E3779B1L % 20000), z = (int) (k * 0x85EBCA77L % 20000), y = sea + (k & 31) >> 2;
			if (climates.at(c.sample(x, y, z)) != game.getNoiseBiome(x, y, z) && ++swapped > 1) return false;
		}
		int wrong = 0, places = 24;
		for (int k = 0; k < places; k++) {
			int x = (int) (k * 0x9E3779B1L % 60000) & ~3, z = (int) (k * 0x85EBCA77L % 60000) & ~3, y = Math.max(sea, (int) estimate(x, z, 4, 1, 1)[0]);
			if (quick(x, z, 4, 4, 1).at(0, x, y, z) != game.getNoiseBiome(x >> 2, y >> 2, z >> 2)) wrong++;
		}
		return wrong <= places / 8;
	}

	private float[] flat(DensitySampler sampler, int x0, int z0, int step, int nx, int nz) {
		var v = new DensityVolume(nx, 1, nz, x0, 0, z0, step, 1, step);
		var b = sampled(sampler, v);
		float[] out = new float[nx * nz];
		for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) out[z * nx + x] = b.get(v.indexUnchecked(x, 0, z));
		b.close();
		return out;
	}

	/** Like flat(), but for slowly changing values: samples fewer points and interpolates. */
	private float[] smooth(DensitySampler sampler, int x0, int z0, int step, int g, int nx, int nz) {
		int gx = Math.floorDiv(x0, g) * g, gz = Math.floorDiv(z0, g) * g;
		int cx = (x0 + (nx - 1) * step - gx) / g + 2, cz = (z0 + (nz - 1) * step - gz) / g + 2;
		float[] c = flat(sampler, gx, gz, g, cx, cz), out = new float[nx * nz];
		for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
			int dx = x0 + x * step - gx, dz = z0 + z * step - gz, i = dz / g * cx + dx / g;
			float fx = dx % g / (float) g, fz = dz % g / (float) g;
			out[z * nx + x] = (c[i] * (1 - fx) + c[i + 1] * fx) * (1 - fz) + (c[i + cx] * (1 - fx) + c[i + cx + 1] * fx) * fz;
		}
		return out;
	}

	/** Up to 8 blocks per cell this only tells where to look for the ground; beyond that it is the ground. */
	private float[] depth(int x0, int z0, int step, int nx, int nz) {
		return smooth(random.getSampler(depth), x0, z0, step, step < estimateOnly ? Math.max(32, step) : step * 2, nx, nz);
	}

	private float[] toHeight(float[] depthAtZero) {
		float[] out = new float[depthAtZero.length];
		for (int i = 0; i < out.length; i++) out[i] = Math.clamp(depthAtZero[i] / slope + bias, minY + 1, minY + height);
		return out;
	}

	/** Set while a thread of ours lets the game work out a structure. */
	public static final ThreadLocal<SeedTerrain> ASKS = new ThreadLocal<>();
	public static final int UNSURE = Integer.MIN_VALUE;

	/** The game's first free height of a column without anything built or dug: just the blocks around the ground instead of all of them. */
	public int free(int x, int z, net.minecraft.world.level.levelgen.Heightmap.Types type) {
		boolean surface = type == net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG;
		if (density == null || slope == 0 || !surface && type != net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG) return UNSURE;
		int guess = (int) estimate(x, z, 1, 1, 1)[0], end = minY + height, low = Math.max(minY, guess - 8 - spread), high = Math.min(end, guess + 8 + spread), top = minY;
		// Land may hang over with air below it. The game works out the corners of boxes 4 wide and 8 high, and between them it is never denser.
		int from = Math.floorDiv(high - minY, sy), layers = Math.min(16, height / sy - from);
		if (layers > 0) {
			var corners = new DensityVolume(2, layers + 1, 2, x & ~3, minY + from * sy, z & ~3, 4, sy, 4);
			var buf = sampled(random.getSampler(density), corners);
			for (int k = layers; k >= 0; k--) if (buf.get(corners.indexUnchecked(0, k, 0)) > 0 || buf.get(corners.indexUnchecked(1, k, 0)) > 0 || buf.get(corners.indexUnchecked(0, k, 1)) > 0 || buf.get(corners.indexUnchecked(1, k, 1)) > 0) {
				high = Math.min(end, minY + (from + k + 1) * sy);
				break;
			}
			buf.close();
		}
		for (boolean raised = false; ; ) {
			var buf = sampled(random.getSampler(density), new DensityVolume(1, high - low, 1, x, low, z, 1, 1, 1));
			int k = high - low - 1;
			while (k >= 0 && buf.get(k) <= 0) k--;
			buf.close();
			if (!raised && k == high - low - 1 && high < end) {
				high = Math.min(end, high + 32);
				continue;
			}
			raised = true;
			if (k >= 0) {
				top = low + k + 1;
				break;
			}
			if (low == minY) break;
			high = low;
			low = Math.max(minY, low - 32);
		}
		// Near the shore ground water puts rock on some columns, which is rare enough to leave it to the game.
		if (top < sea + 4 && walls && guess >= sea - 8) return UNSURE;
		return surface && hasWater ? Math.max(top, sea) : top;
	}

	/** Surface height estimate (top face Y) for a grid, or null if this dimension has no usable depth function. */
	public float[] estimate(int x0, int z0, int step, int nx, int nz) {
		return slope == 0 ? null : toHeight(depth(x0, z0, step, nx, nz));
	}

	/** Heights (top face Y, NONE for void) for a grid. */
	public short[] heights(int x0, int z0, int step, int nx, int nz) { return heights(estimate(x0, z0, step, nx, nz), x0, z0, step, nx, nz, false, true); }

	private short[] heights(float[] est, int x0, int z0, int step, int nx, int nz, boolean draft, boolean villages) {
		short[] out = new short[nx * nz];
		if (density == null) {
			columns(out, null, null, x0, z0, step, nx, nz, null);
		} else if (draft && est != null) {
			fine(out, est, nx, nz, x0, z0, step, 8, sy, base, villages);
		} else if (step == 1) {
			fine(out, est, nx, nz, x0, z0, 1, 4, nearSy, density);
		} else if (est == null) {
			// Every column of the End is expensive, so sample every other one. Mods stack thin islands there.
			// Looking for buildings takes longer than the ground, and mods bring many. From where none are shown nobody sees what they level.
			fine(out, null, nx, nz, x0, z0, step, Math.max(4, step * 2), step >= 16 && height <= 128 ? 2 * sy : sy, step >= 4 ? coarse : density, villages && step <= CANOPY_STEP);
		} else if (step >= estimateOnly) {
			for (int i = 0; i < out.length; i++) out[i] = (short) est[i];
		} else {
			fine(out, est, nx, nz, x0, z0, step, Math.max(4, step * 2), sy, base, villages);
		}
		return out;
	}

	/**
	 * Land that does not come from the game's noise: some mods bring a generator of their own. All of them can be asked for
	 * single columns, which is what the game itself does to place structures. water gets the top of the water where that is not
	 * the sea, tops the block on the ground where the generator says so. Both may be null.
	 */
	private void columns(short[] ground, short[] water, BlockState[] tops, int x0, int z0, int step, int nx, int nz, Distant.Land land) {
		if (land != null) {
			for (int z = 0; z < nz; z++) for (int x = 0; x < nx; x++) {
				int wx = x0 + x * step, wz = z0 + z * step, i = z * nx + x, y = land.rock(wx, wz), lake = land.water(wx, wz), wet = Math.max(y, lake);
				ground[i] = (short) (y + 1);
				if (water != null && wet != Math.max(y, sea - 1)) water[i] = (short) (wet + 1);
				if (tops != null) tops[i] = land.top(wx, wz, y, lake);
			}
			return;
		}
		for (int z = 0; z < nz; z++) {
			if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
			for (int x = 0; x < nx; x++) {
				var c = gen.getBaseColumn(x0 + x * step, z0 + z * step, level, random);
				int i = z * nx + x, y = minY + height - 1, wet = NONE;
				BlockState s = null;
				// Null is rock that nobody has given a surface yet.
				for (; y >= minY && (s = c.getBlock(y)) != null; y--) {
					if (!s.getFluidState().isEmpty()) wet = Math.max(wet, y + 1);
					else if (!s.isAir() && !s.canBeReplaced()) break;
				}
				ground[i] = y < minY ? NONE : (short) (y + 1);
				if (water != null && hasWater && y >= minY) {
					int usual = y + 1 < sea ? sea : NONE;
					if (wet != usual) water[i] = (short) (wet == NONE ? y + 1 : wet);
				}
				if (tops != null && y >= minY && surfaced) tops[i] = s;
			}
		}
	}

	/** Whether such a generator says what lies on top. Otherwise all of it is bare rock. */
	private final boolean surfaced;
	final Distant distant;

	/** Whether far land takes so long that something simpler has to stand in for it. */
	boolean slow() { return distant != null && distant.slow(); }

	private static final int FINE = 33;

	private void fine(short[] out, float[] est, int nx, int nz, int x0, int z0, int step, int g, int sy, DensityFunction f) { fine(out, est, nx, nz, x0, z0, step, g, sy, f, true); }

	/** level: with the ground levelled for villages. */
	private void fine(short[] out, float[] est, int nx, int nz, int x0, int z0, int step, int g, int sy, DensityFunction f, boolean level) {
		// Wide spacing makes few samples, and neighbouring pieces share a row of them.
		int FINE = step == 1 && g == 8 ? Flora.AREA : step < 4 ? SeedTerrain.FINE : 17;
		for (int pz = 0; pz < nz; pz += FINE) for (int px = 0; px < nx; px += FINE) finePatch(out, est, nx, px, pz, Math.min(FINE, nx - px), Math.min(FINE, nz - pz), x0, z0, step, g, sy, f, level);
	}

	/**
	 * Samples noise every g blocks and interpolates the density. The game itself does that with 4x8x4 blocks, so at block
	 * resolution this is both fast and exact.
	 */
	private void finePatch(short[] out, float[] est, int nx, int px, int pz, int w, int h, int x0, int z0, int step, int g, int sy, DensityFunction f, boolean level) {
		int bx = x0 + px * step, bz = z0 + pz * step, cx = Math.floorDiv(bx, g) * g, cz = Math.floorDiv(bz, g) * g;
		int sx = (bx + (w - 1) * step - cx) / g + 2, sz = (bz + (h - 1) * step - cz) / g + 2, a = 0, b = height / sy;
		if (est != null) {
			int[] r = range(est, nx, px, pz, w, h);
			a = r[0];
			b = r[1];
		}
		// Layers of samples are only worked out where the search for the ground gets to: from above, the lowest ones last.
		int layers = height / sy, low = est == null ? a : Math.min(b - 2, a + 1), from = b, widen = 2;
		float[][] d = new float[layers][];
		while (true) {
			sample(d, f, low, from, cx, cz, sx, sz, g, sy, level);
			int miss = 0;
			for (int z = 0; z < h; z++) for (int x = 0; x < w; x++) {
				int dx = bx + x * step - cx, dz = bz + z * step - cz, gx = dx / g, i = dz / g * sx + gx;
				float fx = dx % g / (float) g, fz = dz % g / (float) g, above = -1, v = 0;
				int k = b - 1;
				for (; k >= a; k--) {
					if (d[k] == null) {
						// The ground lies deeper than thought.
						sample(d, f, Math.max(a, k - 1), k + 1, cx, cz, sx, sz, g, sy, level);
					}
					float[] l = d[k];
					float north = l[i] * (1 - fx) + l[i + 1] * fx, south = l[i + sx] * (1 - fx) + l[i + sx + 1] * fx;
					v = north * (1 - fz) + south * fz;
					if (v > 0) break;
					above = v;
				}
				miss |= k < a ? 1 : k == b - 1 ? 2 : 0;
				out[(pz + z) * nx + px + x] = k < a ? bottom() : (short) (minY + k * sy + (int) Math.ceil(sy * v / (v - above) - 1e-3));
			}
			int a2 = (miss & 1) != 0 ? Math.max(0, a - widen) : a, b2 = (miss & 2) != 0 ? Math.min(layers, b + widen) : b;
			if (a2 == a && b2 == b) return;
			low = b;
			from = b2;
			a = a2;
			b = b2;
			widen *= 2;
		}
	}

	/** Whether land floats in the void, so that one can see its lower side. */
	final boolean floats;
	/** From bigger cells on an island is as thick as a cell, which is not far off. */
	private static final int FLOATS = 16;

	/** Looks for the lower side of islands and for further ones below, in the same samples in which their tops were found. */
	private void below(TileData t, int ox, int oz, int step) {
		int g = step == 1 ? 4 : Math.max(8, step * 2), sy = step == 1 ? nearSy : step >= 16 && height <= 128 ? 2 * this.sy : this.sy;
		var f = step == 1 ? density : step <= TREE_STEP ? base : coarse;
		int cx = Math.floorDiv(ox, g) * g, cz = Math.floorDiv(oz, g) * g, sx = (ox + (W - 1) * step - cx) / g + 2, sz = (oz + (W - 1) * step - cz) / g + 2, layers = height / sy;
		float[][] d = new float[layers][];
		java.util.Arrays.fill(t.under = new short[W * W], NONE);
		var more = new it.unimi.dsi.fastutil.shorts.ShortArrayList();
		for (int z = 0; z < W; z++) {
			if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
			for (int x = 0; x < W; x++) {
				int i = z * W + x, y = t.ground[i];
				if (y == NONE || y <= minY) continue;
				int dx = ox + x * step - cx, dz = oz + z * step - cz, at = dz / g * sx + dx / g, k = Math.min(layers - 1, (y - 1 - minY) / sy), last = y;
				float fx = dx % g / (float) g, fz = dz % g / (float) g, above = k + 1 < layers ? at(d, f, k + 1, cx, cz, sx, sz, g, sy, at, fx, fz) : -1;
				boolean solid = true;
				more.clear();
				for (; k >= 0; k--) {
					float v = at(d, f, k, cx, cz, sx, sz, g, sy, at, fx, fz);
					if (solid && v <= 0) {
						int low = above <= 0 ? last - 1 : minY + k * sy + (int) Math.floor(sy * -v / (above - v)) + 1;
						more.add((short) (last = Math.min(low, last - 1)));
						solid = false;
					} else if (!solid && v > 0) {
						int top = minY + k * sy + (int) Math.ceil(sy * v / (v - above) - 1e-3);
						if (top < last) more.add((short) (last = top));
						else more.removeShort(more.size() - 1);
						solid = true;
					}
					above = v;
				}
				if (solid) more.add((short) Math.min(minY, last - 1));
				t.under[i] = more.getShort(0);
				if (more.size() > 1) t.deeper.put(i, java.util.Arrays.copyOfRange(more.toShortArray(), 1, more.size()));
			}
		}
	}

	private float at(float[][] d, DensityFunction f, int k, int cx, int cz, int sx, int sz, int g, int sy, int i, float fx, float fz) {
		// Several layers at once cost little more than one.
		if (d[k] == null) sample(d, f, Math.max(0, k - 3), k + 1, cx, cz, sx, sz, g, sy, false);
		float[] l = d[k];
		return (l[i] * (1 - fx) + l[i + 1] * fx) * (1 - fz) + (l[i + sx] * (1 - fx) + l[i + sx + 1] * fx) * fz;
	}

	/** Fills in layers from low up to, but without, high. */
	private void sample(float[][] d, DensityFunction f, int low, int high, int cx, int cz, int sx, int sz, int g, int sy, boolean level) {
		if (high <= low) return;
		var v = new DensityVolume(sx, high - low, sz, cx, minY + low * sy, cz, g, sy, g);
		var buf = sampled(random.getSampler(f), v);
		int ex = cx + (sx - 1) * g, ez = cz + (sz - 1) * g;
		var levelled = buildings == null || !level ? null : buildings.level(cx, cz, ex, ez);
		var beard = levelled == null ? null : levelled.near(cx, cz, ex, ez);
		if (beard != null) add(beard, buf, v);
		for (int k = low; k < high; k++) {
			float[] l = d[k] = new float[sx * sz];
			for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) l[z * sx + x] = buf.get(v.indexUnchecked(x, k - low, z));
		}
		buf.close();
	}

	/** The game raises and digs the ground around villages so that it meets their houses. */
	private void add(net.minecraft.world.level.levelgen.Beardifier beard, net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer buf, DensityVolume v) {
		var more = sampled(beard, v);
		for (int i = v.sizeX() * v.sizeY() * v.sizeZ() - 1; i >= 0; i--) if (more.get(i) != 0) buf.set(i, buf.get(i) + more.get(i));
		more.close();
	}

	/** Adds what the seed builds in the chunks of a tile. */
	private void houses(TileData t, int x0, int z0, int step, int half, Flora flora, boolean withTrees) {
		if (buildings.in(x0 - step, z0 - step, x0 + (TileData.N + 1) * step - 1, z0 + (TileData.N + 1) * step - 1, flora == near).isEmpty()) return;
		buildings.thin();
		int cx0 = x0 - step >> 4, cz0 = z0 - step >> 4, cx1 = x0 + (TileData.N + 1) * step - 1 >> 4, cz1 = z0 + (TileData.N + 1) * step - 1 >> 4;
		for (int cz = cz0; cz <= cz1; cz++) for (int cx = cx0; cx <= cx1; cx++) {
			if (!flora.built(cx, cz)) continue;
			var c = flora.house(cx, cz);
			if (c == null) continue;
			int bx = cx * 16, bz = cz * 16;
			// Columns of the tile that lie in the chunk.
			for (int z = Math.max(0, Math.ceilDiv(bz - half - z0 + step, step)); z < W && z0 + (z - 1) * step + half < bz + 16; z++)
				for (int x = Math.max(0, Math.ceilDiv(bx - half - x0 + step, step)); x < W && x0 + (x - 1) * step + half < bx + 16; x++) {
					int i = z * W + x, j = (z0 + (z - 1) * step + half - bz) * 16 + x0 + (x - 1) * step + half - bx;
					if (c.waterColor[j] != -1) {
						t.water[i] = c.water[j];
						t.waterColor[i] = c.waterColor[j];
					}
					if (c.ground[j] == NONE) continue;
					t.ground[i] = c.ground[j];
					t.topLook[i] = c.topLook[j];
					t.sideLook[i] = c.sideLook[j];
					t.topColor[i] = c.topColor[j];
					t.sideColor[i] = c.sideColor[j];
					if (t.crown != null) t.crown[i] = 0;
					if (t.hollow != null) t.hollow[i] = null;
				}
			if (withTrees && step <= TREE_STEP) Flora.copy(c.trees, t.trees, bx - x0 + step, bz - z0 + step, W * step);
			if (c.build != null && cx * 16 >= x0 && cz * 16 >= z0 && cx * 16 < x0 + TileData.N * step && cz * 16 < z0 + TileData.N * step) t.builds.add(new TileData.Built(c.build, bx - x0, bz - z0));
		}
	}

	/** For tests: how much is remembered. */
	/** Now and then while nothing is to be built: lets go of what is not needed. */
	void rest() {
		near.rest();
		far.rest();
		bare.rest();
		canopies.rest();
		quick.rest();
		caves.rest();
		tunnels.rest();
		carvings.rest();
		hollows.rest();
	}

	String sizes() { return "near: " + near.sizes() + "; far: " + far.sizes() + "; bare: " + bare.sizes() + "; caves " + caves.size() + " tunnels " + tunnels.size() + " canopies " + canopies.size() + " quick " + quick.size() + " carvings " + carvings.size(); }

	/** For tests: forgets what grows, but not the ground. */
	public void regrow() { near.regrow(); }

	/** For tests: the blocks of structures in the dark below a chunk, as in houseOf. */
	public java.util.function.Function<int[], BlockState> darkOf(int cx, int cz) {
		var h = dark() == null ? null : rooms.get(cx, cz).orElse(null);
		return h == null ? null : p -> h.at(p[0], p[1], p[2]);
	}

	/** For tests: visible structures starting in a chunk, null where none can. */
	public java.util.List<String> structures(int cx, int cz) { return buildings == null || !buildings.open(cx, cz) ? null : buildings.names(cx, cz); }

	/** For tests: the exact ground at a place as distant land shows it. */
	public int shownGround(int x, int z) { return near.ground(x, z, 1, 1)[0]; }

	/** For tests: the blocks structures leave in a chunk, by x in it, y and z in it, or null if there are none. */
	public java.util.function.Function<int[], BlockState> houseOf(int cx, int cz) {
		var h = near.chunk(cx, cz).house;
		return h == null ? null : p -> h.at(p[0], p[1], p[2]);
	}

	public static boolean shown(net.minecraft.world.level.levelgen.structure.Structure s) { return Buildings.shown(s); }

	/** Sample layers that should contain the surface of part of a grid. */
	private int[] range(float[] est, int nx, int px, int pz, int w, int h) {
		float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
		for (int z = 0; z < h; z++) for (int x = 0; x < w; x++) {
			float e = est[(pz + z) * nx + px + x];
			lo = Math.min(lo, e);
			hi = Math.max(hi, e);
		}
		int a = Math.max(0, Math.floorDiv((int) lo - spread - minY, sy));
		return new int[]{a, Math.clamp(Math.floorDiv((int) hi + spread - minY, sy) + 1, a + 2, height / sy)};
	}

	/** Of the exact trees, and of those on the quick ground, a few of which are others. */
	private final Shared<Canopy> canopies = new Shared<>(k -> canopy((int) (k >> 32), (int) k, true)), quick = new Shared<>(k -> canopy((int) (k >> 32), (int) k, false));

	private Canopy canopy(int ax, int az, boolean exact) {
		if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
		return far.wooded(ax, az) ? new Canopy((exact ? near : bare).collect(ax * 64, az * 64, 64)) : Canopy.NONE;
	}

	/** Blocks of the trees this seed grows in a square, relative to its corner. */
	public Voxels trees(int x0, int z0, int size) { return trees(x0, z0, size, true); }
	public Voxels trees(int x0, int z0, int size, boolean exact) { return (exact ? near : bare).collect(x0, z0, size); }

	public TileData tile(int x0, int z0, int step, boolean withTrees) { return tile(x0, z0, step, withTrees, false, false); }

	/** draft: quick stand-in without single trees and caves. rushed: with trees, but at 2 blocks per cell on the ground of far tiles. */
	public TileData tile(int x0, int z0, int step, boolean withTrees, boolean draft, boolean rushed) { return tile(x0, z0, step, withTrees, draft, rushed, false); }

	/** deep: with the tunnels no daylight gets to. */
	public TileData tile(int x0, int z0, int step, boolean withTrees, boolean draft, boolean rushed, boolean deep) { return tile(x0, z0, step, withTrees, draft, rushed, deep, true); }

	/** learn: takes the time to look at the trees of biomes nobody has seen yet. Otherwise the tile is marked as guessed. */
	TileData tile(int x0, int z0, int step, boolean withTrees, boolean draft, boolean rushed, boolean deep, boolean learn) {
		Islands.cells(step);
		try {
			return make(x0, z0, step, withTrees, draft, rushed, deep, learn);
		} finally {
			Islands.cells(1);
		}
	}

	/** How much of the land in the End is islands, and how high they are on average. share 0: they are not the game's own. */
	private record Usual(float share, int y) {}
	private volatile Usual usual;

	/** Looks at a thousand places well inside the first ring. */
	private Usual usual() {
		if (usual != null) return usual;
		int before = Islands.asked(), n = 64, found = 0;
		long sum = 0;
		short[] h = new short[n * n];
		// In thin layers, or the edges of islands get lost.
		fine(h, null, n, n, 1 << 16, 1 << 16, Islands.COARSE, Islands.COARSE * 2, nearSy, density, false);
		int after = Islands.asked();
		// Those between are only worked out from their neighbours.
		for (int z = 0; z < n; z += 2) for (int x = 0; x < n; x += 2) if (h[z * n + x] != NONE) {
			found++;
			sum += h[z * n + x];
		}
		float share = found * 4F / (n * n);
		return usual = after < 0 || after == before || share < .1F ? new Usual(0, 0) : new Usual(share, (int) (sum / found));
	}

	private static final int SHADES = 32;

	/**
	 * Cells of the End far wider than an island. One place in each would make dots of what is an even haze of islands to the eye, so
	 * each gets how much of it lies in rings with islands, 0 to SHADES, to be shown as brightness together with the share of islands there.
	 */
	private byte[] shares(short[] h, Usual usual, int ox, int oz, int step) {
		byte[] out = new byte[W * W];
		for (int i = 0; i < out.length; i++) {
			double x = (ox + (double) (i % W) * step) / 8, z = (oz + (double) (i / W) * step) / 8;
			double v = x * x + z * z < 128 * 128 ? 0 : Islands.ring(x, z, step / 8.0);
			// Darker than the sky they would be a line around each ring.
			out[i] = v < .17 ? 0 : (byte) Math.round(v * SHADES);
			h[i] = out[i] == 0 ? NONE : (short) usual.y;
		}
		return out;
	}

	private TileData make(int x0, int z0, int step, boolean withTrees, boolean draft, boolean rushed, boolean deep, boolean learn) {
		long clock = System.nanoTime();
		var t = new TileData();
		// Cells of 4 blocks and more are sampled on the game's own noise grid; anywhere else costs four times as much.
		int half = step < 4 ? step / 2 : step / 2 & ~3, ox = x0 - step + half, oz = z0 - step + half;
		// All climate values in one go. Depth doubles as the height estimate.
		float[][] climate = null;
		boolean exact = step <= TREE_STEP && (!draft || step == TREE_STEP && !slow());
		boolean hollow = Config.INSTANCE.caves && !draft && !rushed && step <= TREE_STEP && holes;
		var flora = step <= (rushed || draft ? 1 : hollow || density == null ? TREE_STEP : 2) || exact && near.knows(ox, oz, W * step, withTrees && !draft) ? near : step > Plants.STEP ? bare : far;
		if (!exact && quickBiomes) {
			var c = random.createClimateSampler(context());
			// Biomes are hundreds of blocks wide. Very coarse cells are already near that size.
			int g = step <= 32 ? step * 4 : step * 2;
			climate = new float[][]{smooth(c.temperature().sampler(), ox, oz, step, g, W, W), smooth(c.humidity().sampler(), ox, oz, step, g, W, W),
				smooth(c.continentalness().sampler(), ox, oz, step, g, W, W), smooth(c.erosion().sampler(), ox, oz, step, g, W, W),
				depth(ox, oz, step, W, W), smooth(c.weirdness().sampler(), ox, oz, step, g, W, W)};
		}
		// All near levels read the same block exact surface, so it is computed once and they always agree.
		var islands = floats && !exact && density != null && step >= Islands.COARSE ? usual() : null;
		byte[] shares = null;
		short[] h = islands != null && islands.share > 0 ? new short[W * W] : exact ? flora.ground(ox, oz, step, W) : density == null ? new short[W * W] : heights(climate != null ? toHeight(climate[4]) : estimate(ox, oz, step, W, W), ox, oz, step, W, W, draft, !draft && !rushed);
		if (islands != null && islands.share > 0) shares = shares(h, islands, ox, oz, step);
		if (buildings != null && step >= estimateOnly && step <= CANOPY_STEP && !draft && !rushed && slope != 0) buildings.floors(h, ox, oz, step, W);
		BlockState[] given = null;
		Distant.Land land = null;
		short[] lake = null;
		if (density == null && !exact) {
			given = new BlockState[W * W];
			java.util.Arrays.fill(lake = new short[W * W], NONE);
			land = distant == null || step < 8 && !distant.near() ? null : distant.land(ox, oz, step, W, draft);
			if (land != null && buildings != null && !draft && step <= CANOPY_STEP) land = buildings.graded(land, ox, oz, ox + (W - 1) * step, oz + (W - 1) * step, false);
			columns(h, lake, given, ox, oz, step, W, W, land);
			for (int i = 0; i < lake.length; i++) if (lake[i] == NONE) lake[i] = Caves.UNKNOWN;
		}
		System.arraycopy(h, 0, t.ground, 0, h.length);
		clock = Cost.SHAPE.since(clock);
		if (floats && step <= FLOATS) below(t, ox, oz, step);
		if (hollow) lake = caves(t, ox, oz, step, deep ? tunnels : caves);
		if (hollow && deep && step == 1) cellars(t, x0, z0);
		if (hollow) clock = Cost.CAVES.since(clock);
		if (exact && !draft) lake = ponds(flora, lake, ox, oz, step);
		NoiseBiomeResolver biomes = climate != null ? null : gen.getBiomeSource().createCachingResolver(random);
		Map<Holder<Biome>, Surface.Style> styles = new IdentityHashMap<>();
		Surface.Style[] style = new Surface.Style[W * W];
		var reader = flora.new Reader();
		boolean usual = step >= USUAL_STEP;
		var skin = rules == null ? null : new Skin(materials, random, usual ? farRules : rules, filler, ox, oz);

		// All of them look the same.
		if (shares != null) java.util.Arrays.fill(style, styles.computeIfAbsent(biomes.getNoiseBiome(ox >> 2, islands.y >> 2, oz >> 2), Surface::style));
		// From coarse to fine: cells between others of one kind need no lookup.
		for (int gap = exact ? 1 : 4; gap > 0; gap /= 2) for (int z = 0; z < W; z += gap) for (int x = 0; x < W; x += gap) {
			int i = z * W + x, wx = ox + x * step, wz = oz + z * step, y = t.ground[i];
			if (y == NONE || style[i] != null) continue;
			if (!exact && gap < 4 && (style[i] = agreed(style, x, z, gap)) != null) continue;
			int by = Math.max(y, hasWater ? sea : y);
			if (exact) {
				// Close enough to see the ragged biome borders of the game.
				style[i] = step <= 2 ? styles.computeIfAbsent(reader.biomes.getBiome(wx, by, wz), Surface::style) : reader.at(wx, wz).styles()[(wz & 63) / 4 * 16 + (wx & 63) / 4];
				continue;
			}
			Holder<Biome> biome = land != null ? land.biome(wx, wz) : climate == null ? biomes.getNoiseBiome(wx >> 2, by >> 2, wz >> 2)
				: climates.at(Climate.target(climate[0][i], climate[1][i], climate[2][i], climate[3][i], climate[4][i] - (by - bias) * slope, climate[5][i]));
			style[i] = styles.computeIfAbsent(biome, Surface::style);
		}

		if (!exact && pillars != null && step <= PILLAR_STEP) for (int i = 0; i < style.length; i++) {
			if (style[i] == null || style[i].pillars() == Pillars.NONE || t.ground[i] == NONE) continue;
			int wx = ox + i % W * step, wz = oz + i / W * step, y = t.ground[i];
			if (style[i].pillars() == Pillars.ICEBERGS) t.ground[i] = (short) Math.max(y, pillars.berg(style[i].biome(), wx, wz, y) >> 1);
			else if (y >= sea) t.ground[i] = (short) Math.max(y, pillars.needle(wx, wz));
		}
		clock = Cost.BIOMES.since(clock);
		// The same for the block that covers a cell.
		boolean sparse = skin != null && step >= TREE_STEP || draft;
		Block[] tops = new Block[W * W];
		boolean[] done = new boolean[W * W], barren = new boolean[W * W];
		for (int gap = sparse ? step > TREE_STEP ? 4 : 2 : 1, widest = gap; gap > 0; gap /= 2) for (int z = 0; z < W; z += gap) for (int x = 0; x < W; x += gap) {
			int i = z * W + x, wx = ox + x * step, wz = oz + z * step;
			if (done[i]) continue;
			done[i] = true;
			t.water[i] = NONE;
			int y = t.ground[i];
			if (y == NONE) continue;
			Surface.Style s = style[i];
			// Like the game: the difference of the neighbours on both sides.
			int gx = x > 0 && x < W - 1 && t.ground[i - 1] != NONE && t.ground[i + 1] != NONE ? (t.ground[i + 1] - t.ground[i - 1]) / step : 0;
			int gz = z > 0 && z < W - 1 && t.ground[i - W] != NONE && t.ground[i + W] != NONE ? (t.ground[i + W] - t.ground[i - W]) / step : 0;
			int level = lake == null || lake[i] == Caves.UNKNOWN ? hasWater ? sea : NONE : lake[i];
			boolean under = y < level;
			Block top = null;
			if (s.pillars() == Pillars.ICEBERGS && y > sea && pillars != null && step <= PILLAR_STEP) {
				int b = pillars.berg(s.biome(), wx, wz, sea);
				if (b >> 1 == y) {
					surface(t, i, s, berg(b), null, wx, y, wz, gx, gz, step, level);
					continue;
				}
			}
			if (gap < widest && Math.max(Math.abs(gx), Math.abs(gz)) < STEEP && agreed(style, x, z, gap) == s) {
				top = agreed(tops, x, z, gap);
				// Shores differ from the ground under water.
				if (top != null && under != (t.water[z / (gap * 2) * gap * 2 * W + x / (gap * 2) * gap * 2] != NONE)) top = null;
			}
			// Trees ask for the same, so nothing is worked out twice.
			if (exact && !draft && (step <= 2 || density == null)) {
				var a = reader.at(wx, wz);
				if (a.ground()[(wz & 63) * 64 + (wx & 63)] == y && flora.cover(a, wx, wz, s.holder(), reader.biomes) instanceof BlockState c) top = c.getBlock();
			}
			if (top == null && given != null && given[i] != null) top = given[i].getBlock();
			if (top == null && usual && skin != null) top = skin.farTop(s.holder(), wx, y, wz, under ? level : Integer.MIN_VALUE, gx, gz, sea);
			if (top == null) top = skin == null ? s.top() : skin.top(s.holder(), wx, y, wz, under ? level : Integer.MIN_VALUE, gx, gz).getBlock();
			if (t.light != null && t.light[i] == (byte) 0xFF) top = Blocks.LAVA;
			barren[i] = withTrees && Surface.barren(s, top);
			// Steep cells wear rock, which must not spread.
			if (Math.max(Math.abs(gx), Math.abs(gz)) < STEEP) tops[i] = top;
			// Puddles of swamps are laid instead of the block on top.
			Block bed = top != Blocks.WATER ? null : skin == null ? Blocks.DIRT : skin.at(s.holder(), wx, y - 1, wz, 2, Integer.MIN_VALUE, gx, gz).getBlock();
			surface(t, i, s, top, bed, wx, y, wz, gx, gz, step, level);
			if (t.bands == null && skin != null && s.name().contains("badlands")) {
				t.bandsY = sea - 8;
				t.bands = new short[192];
				for (int b = 0; b < t.bands.length; b++) t.bands[b] = Looks.of(skin.band(s.holder(), wx, t.bandsY + b, wz).getBlock()).index();
			}
		}
		// Only now, as the slopes above are those before there were puddles.
		for (int i = 0; i < t.water.length; i++) if (t.water[i] != NONE && t.water[i] == t.ground[i]) t.ground[i]--;
		if (shares != null) {
			withTrees = false;
			java.util.Arrays.fill(t.under = new short[W * W], NONE);
			for (int i = 0; i < shares.length; i++) if (shares[i] != 0) {
				int grey = Math.round(shares[i] * islands.share * 255 / SHADES) * 0x10101;
				t.topColor[i] = Looks.mul(t.topColor[i], grey);
				t.sideColor[i] = Looks.mul(t.sideColor[i], grey);
				t.under[i] = (short) (t.ground[i] - 24);
			}
		}
		if (t.hollow != null) floors(t, style, ox, oz, step);
		if (t.hollow != null && !deep) beyond(t, style, ox, oz, step);
		clock = Cost.SURFACE.since(clock);
		if (withTrees) {
			if (exact && !draft) {
				t.trees = flora.collect(x0 - step, z0 - step, W * step, step <= Plants.STEP);
				soil(t, flora, step, half, ox, oz);
			}
			else {
				boolean real = !draft && !rushed && step <= CANOPY_STEP;
				var groves = real ? null : groves(t, style, step, ox, oz, learn && !draft && !rushed);
				if (step <= CROWN_STEP) crowns(t, style, barren, groves, step, ox, oz, real);
				if (!real) forestTint(t, style, barren, groves, step);
			}
			Cost.TREES.since(clock);
		}
		if (buildings != null && !draft && (step <= TREE_STEP || !rushed && step <= CANOPY_STEP)) {
			clock = System.nanoTime();
			houses(t, x0, z0, step, half, flora, withTrees);
			Cost.HOUSES.since(clock);
		}
		return t;
	}

	/** Gives a tile trees that were grown before, together with the patches and ponds that belong to them. */
	void regrow(TileData t, Voxels trees, int x0, int z0, int step) {
		t.trees = trees;
		if (trees.soil == null) return;
		int half = step < 4 ? step / 2 : step / 2 & ~3, ox = x0 - step + half, oz = z0 - step + half;
		soil(t, near.knows(ox, oz, W * step, false) ? near : far, step, half, ox, oz);
	}

	/** Lays patches and ponds into the ground. */
	private void soil(TileData t, Flora flora, int step, int half, int ox, int oz) {
		var all = t.trees.soil;
		if (all == null) return;
		for (int k = 0; k < all.size(); k++) {
			int p = all.pos.getInt(k), x = Voxels.x(p) - half, z = Voxels.z(p) - half, y = Voxels.y(p) + 1, kind = all.kind.getShort(k), wet = all.tints.getInt(kind);
			if ((x | z) < 0 || x % step != 0 || z % step != 0) continue;
			int i = z / step * W + x / step, g = t.ground[i];
			if (g == NONE || y > g || y < g - 12 || y < g && wet == NONE && y < g - 5) continue;
			var block = Looks.get(all.looks.getShort(kind)).state().getBlock();
			int level = wet != NONE && block != Blocks.LAVA ? wet : t.water[i];
			t.ground[i] = (short) y;
			t.water[i] = NONE;
			surface(t, i, flora.styleAt(ox + x, oz + z), block, null, ox + x, y, oz + z, 0, 0, step, level);
			if (block != Blocks.LAVA) continue;
			if (t.light == null) java.util.Arrays.fill(t.light = new byte[W * W], (byte) 0xF0);
			t.light[i] = (byte) 0xFF;
		}
		// Only tiles of this size keep their trees when the rest is made again.
		if (step != 4) t.trees.soil = null;
	}

	/** Adds water that stands in holes above the sea. */
	private static short[] ponds(Flora flora, short[] lake, int ox, int oz, int step) {
		Flora.Area a = null;
		int lastX = 0, lastZ = 0;
		for (int z = 0; z < W; z++) for (int x = 0; x < W; x++) {
			int wx = ox + x * step, wz = oz + z * step, ax = Math.floorDiv(wx, 64), az = Math.floorDiv(wz, 64), i = z * W + x;
			if (a == null || ax != lastX || az != lastZ) a = flora.area(lastX = ax, lastZ = az);
			if (a.pond() == null) continue;
			short y = a.pond()[(wz & 63) * 64 + (wx & 63)];
			if (y == NONE || lake != null && lake[i] != Caves.UNKNOWN) continue;
			if (lake == null) java.util.Arrays.fill(lake = new short[W * W], Caves.UNKNOWN);
			lake[i] = y;
		}
		return lake;
	}

	/** Copies the caves below the sampled columns. Returns the height of the water in each column where it is not the sea. */
	private short[] caves(TileData t, int ox, int oz, int step, Shared<Caves> caves) {
		caves.thin(caves == tunnels ? 600 : 1400);
		int ax0 = Math.floorDiv(ox, 64), az0 = Math.floorDiv(oz, 64), ax1 = Math.floorDiv(ox + (W - 1) * step, 64), az1 = Math.floorDiv(oz + (W - 1) * step, 64);
		near.prepare(ax0 - 1, az0 - 1, ax1 + 1, az1 + 1);
		caves.prepare(ax0, az0, ax1, az1);
		short[] lake = null;
		Caves c = null;
		int lastX = 0, lastZ = 0;
		for (int z = 0; z < W; z++) for (int x = 0; x < W; x++) {
			int wx = ox + x * step, wz = oz + z * step, ax = Math.floorDiv(wx, 64), az = Math.floorDiv(wz, 64), i = z * W + x, j = (wz & 63) * 64 + (wx & 63);
			if (c == null || ax != lastX || az != lastZ) c = caves.get(lastX = ax, lastZ = az);
			if (c.open != null && c.open[j] != null) {
				if (t.hollow == null) t.hollow = new int[W * W][];
				t.hollow[i] = c.open[j].clone();
			}
			if (c.pools == null || c.pools[j] == Caves.UNKNOWN || near.area(ax, az).raised(j)) continue;
			if (lake == null) java.util.Arrays.fill(lake = new short[W * W], Caves.UNKNOWN);
			lake[i] = c.pools[j];
			if (lake[i] < Caves.MOLTEN - 2048) continue;
			if (lake[i] >= Caves.RAISED - 2048) {
				t.ground[i] = (short) (lake[i] - Caves.RAISED);
				lake[i] = Caves.DRY;
				continue;
			}
			// Lava is a glowing floor.
			if (t.light == null) java.util.Arrays.fill(t.light = new byte[W * W], (byte) 0xF0);
			t.light[i] = (byte) 0xFF;
			t.ground[i] = (short) (lake[i] - Caves.MOLTEN);
			lake[i] = Caves.DRY;
		}
		return lake;
	}

	/** Puts the look of the floor into each lowest block of a cave. */
	private void floors(TileData t, Surface.Style[] style, int ox, int oz, int step) {
		Skin skin = null;
		for (int i = 0; i < t.hollow.length; i++) {
			int[] column = t.hollow[i];
			if (column == null || style[i] == null) continue;
			// Unlike for the open ground it matters here how deep below the surface this is.
			if (skin == null && rules != null) skin = caveSkin(ox, oz);
			floor(column, style[i], skin, ox + i % W * step, oz + i / W * step);
		}
	}

	private Skin caveSkin(int ox, int oz) { return new Skin(random.materialSystem(), random, rules, filler, ox, oz); }

	private void floor(int[] column, Surface.Style style, Skin skin, int wx, int wz) {
		for (int k = 0; k < column.length; k++) {
			int below = column[k] & 7;
			if (below == 0) continue;
			Block b = below == Caves.WATER ? Blocks.WATER : Blocks.LAVA;
			// Too far down for grass, sand and the like without light.
			if (below == Caves.ROCK) b = rules == null || Caves.light(column[k]) == 0 ? Caves.y(column[k]) < 4 ? Blocks.DEEPSLATE : Blocks.STONE
				: skin.top(style.holder(), wx, Caves.y(column[k]), wz, Integer.MIN_VALUE, 0, 0).getBlock();
			column[k] = column[k] & 0xFFFF0000 | Looks.of(b).index() + 1;
		}
	}

	/** Follows the caves that lead over the edge of a tile. What lies there was worked out for the edge itself already. */
	private void beyond(TileData t, Surface.Style[] style, int ox, int oz, int step) {
		int reach = TileData.Beyond.REACH / step, n = TileData.N;
		var queue = new it.unimi.dsi.fastutil.longs.LongArrayList();
		var seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		for (int a = 0; a < n; a++) for (int s = 0; s < 4; s++) {
			int in = s == 0 || s == 2 ? 0 : n - 1, out = in == 0 ? -1 : n, x = s < 2 ? in : a, z = s < 2 ? a : in, nx = s < 2 ? out : a, nz = s < 2 ? a : out;
			int[] here = t.hollow[TileData.idx(x, z)], there = t.hollow[TileData.idx(nx, nz)];
			if (here == null || there == null) continue;
			for (int k = 0, m = 0; k < here.length && m < there.length; ) {
				int d = Caves.y(here[k]) - Caves.y(there[m]);
				if (d == 0) {
					long c = (long) TileData.Beyond.key(nx, nz) << 32 | Caves.y(there[m]) + 2048;
					if (seen.add(c)) queue.add(c);
				}
				if (d <= 0) k++;
				if (d >= 0) m++;
			}
		}
		if (queue.isEmpty()) return;
		var raw = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<int[]>();
		var beyond = new TileData.Beyond();
		beyond.ground().defaultReturnValue(TileData.NONE);
		for (int q = 0; q < queue.size(); q++) {
			long c = queue.getLong(q);
			int key = (int) (c >> 32), y = (int) c - 2048, x = TileData.Beyond.x(key), z = TileData.Beyond.z(key);
			for (int d = 0; d < 6; d++) {
				int nx = x + (d == 0 ? -1 : d == 1 ? 1 : 0), nz = z + (d == 2 ? -1 : d == 3 ? 1 : 0), ny = y + (d == 4 ? -1 : d == 5 ? 1 : 0);
				if (nx >= 0 && nz >= 0 && nx < n && nz < n || nx < -reach || nz < -reach || nx >= n + reach || nz >= n + reach) continue;
				int k = TileData.Beyond.key(nx, nz), wx = ox + (nx + 1) * step, wz = oz + (nz + 1) * step;
				if (!beyond.ground().containsKey(k)) beyond.ground().put(k, near.area(wx >> 6, wz >> 6).ground()[(wz & 63) * 64 + (wx & 63)]);
				int[] column = column(raw, k, wx, wz);
				if (column == null || find(column, ny) < 0) continue;
				long to = (long) k << 32 | ny + 2048;
				if (seen.add(to)) queue.add(to);
			}
		}
		// Only what is connected, lowest first.
		long[] all = seen.toLongArray();
		java.util.Arrays.sort(all);
		Skin skin = null;
		for (int from = 0, to; from < all.length; from = to) {
			int key = (int) (all[from] >> 32), x = TileData.Beyond.x(key), z = TileData.Beyond.z(key), wx = ox + (x + 1) * step, wz = oz + (z + 1) * step;
			for (to = from + 1; to < all.length && (int) (all[to] >> 32) == key; ) to++;
			int[] whole = column(raw, key, wx, wz), column = new int[to - from];
			for (int i = from; i < to; i++) column[i - from] = whole[find(whole, (int) all[i] - 2048)];
			var by = style[TileData.idx(Math.clamp(x, -1, n), Math.clamp(z, -1, n))];
			if (by == null) by = style[TileData.idx(Math.clamp(x, 0, n - 1), Math.clamp(z, 0, n - 1))];
			if (by == null) continue;
			if (rules != null && skin == null) skin = caveSkin(ox, oz);
			floor(column, by, skin, wx, wz);
			beyond.columns().put(key, column);
		}
		if (!beyond.columns().isEmpty()) t.beyond = beyond;
	}

	private int[] column(it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<int[]> known, int key, int wx, int wz) {
		if (known.containsKey(key)) return known.get(key);
		var c = caves.get(wx >> 6, wz >> 6);
		int[] column = c.open == null ? null : c.open[(wz & 63) * 64 + (wx & 63)];
		known.put(key, column);
		return column;
	}

	/** Place of a height in a column of a cave, or below 0. */
	private static int find(int[] column, int y) {
		int lo = 0, hi = column.length - 1;
		while (lo <= hi) {
			int m = lo + hi >>> 1, at = Caves.y(column[m]);
			if (at == y) return m;
			if (at < y) lo = m + 1;
			else hi = m - 1;
		}
		return -1;
	}

	/** What the cells known from the round before, twice as far apart, agree on around a cell; null if they differ. */
	private static <T> T agreed(T[] known, int x, int z, int gap) {
		int g = gap * 2, x0 = x / g * g, z0 = z / g * g, x1 = x % g == 0 ? x0 : x0 + g, z1 = z % g == 0 ? z0 : z0 + g;
		if (x1 >= W || z1 >= W) return null;
		T s = known[z0 * W + x0];
		return s != null && s == known[z0 * W + x1] && s == known[z1 * W + x0] && s == known[z1 * W + x1] ? s : null;
	}

	/** bed is the block below if the one on top is water, else null. */
	private void surface(TileData t, int i, Surface.Style s, Block top, Block bed, int x, int y, int z, int gx, int gz, int step, int level) {
		float slope = Math.max(Math.abs(gx), Math.abs(gz)) / 2f;
		if (bed != null) {
			level = Math.max(level, y);
			top = bed;
		}
		boolean under = y < level || bed != null;
		boolean snow = !under && top != Blocks.END_STONE && top != Blocks.ICE && Surface.snowy(s, x, y, z, sea);
		if (under) {
			t.water[i] = (short) level;
			int tint = distant == null ? -1 : distant.waterTint(level - y);
			t.waterColor[i] = Looks.mul(Looks.of(Blocks.WATER).topColor(), tint == -1 ? s.water() : tint);
			if (Config.INSTANCE.waterFeatures && Surface.frozen(s, x, level - 1, z, sea)) t.waterColor[i] |= TileData.ICE;
		}
		Block under1 = top;
		if (snow && top != Blocks.SNOW_BLOCK && top != Blocks.POWDER_SNOW) {
			// A thin layer of snow. Grass below it has a white rim.
			if (top == Blocks.GRASS_BLOCK || top == Blocks.PODZOL) under1 = Blocks.SNOW;
			top = Blocks.SNOW;
		}
		t.sideLook[i] = Looks.of(under1).index();
		var look = Looks.of(top);
		int color = look.topColor(), side = Looks.of(under1 == Blocks.SNOW ? Blocks.DIRT : Looks.of(under1).below()).sideColor();
		if (top == Blocks.GRASS_BLOCK) color = Looks.mul(color, s.grass());
		if (step >= 4) {
			// A coarse wall stands for many small steps, whose tops dominate unless the slope is really steep.
			if (top == Blocks.GRASS_BLOCK || top == Blocks.PODZOL) side = Looks.mix(side, Looks.of(Blocks.STONE).sideColor(), Math.min(.8f, slope * .5f));
			side = Looks.mix(color, side, Math.clamp(slope * .6f - .3f, .1f, .8f));
		}
		t.topColor[i] = color;
		t.sideColor[i] = side;
		t.topLook[i] = look.index();
	}

	private static final int GRID = 6;
	/** Height difference over two blocks from which the game may put other blocks on a slope. */
	private static final int STEEP = 4;

	/** Up to this cell size a tree still covers a pixel or more. */
	static final int CROWN_STEP = 32;

	/** The trees of each biome, for land where nobody has worked them out yet. */
	private final Map<Holder<Biome>, Grove> groves = new java.util.concurrent.ConcurrentHashMap<>();

	/** Looks at the real trees in a few places of a biome, all of them within the tile. Null if it has none or if that would take too long. */
	private Grove grove(TileData t, Surface.Style s, Surface.Style[] style, int step, int ox, int oz, boolean learn) {
		var biome = s.holder();
		var known = groves.get(biome);
		if (known != null && known.done()) return known;
		if (slow() || !far.grows(biome)) return null;
		if (!learn) {
			t.guessed |= known == null;
			return known;
		}
		var places = new it.unimi.dsi.fastutil.longs.LongArrayList();
		// First where the biome goes on to all sides.
		for (int pass = 0; pass < 2 && places.isEmpty(); pass++) for (int k = 0; k < W * W && places.size() < Grove.PLACES; k++) {
			int i = k * 1597 % (W * W), x = i % W, z = i / W;
			if (style[i] != s || pass == 0 && (x == 0 || z == 0 || x == W - 1 || z == W - 1 || style[i - 1] != s || style[i + 1] != s || style[i - W] != s || style[i + W] != s)) continue;
			long place = Shared.key(ox + x * step >> 6, oz + z * step >> 6);
			if (!places.contains(place) && (known == null || !known.knows(place))) places.add(place);
		}
		if (places.isEmpty()) return known;
		return groves.compute(biome, (b, old) -> {
			if (old != null && old.done()) return old;
			var g = new Grove(old);
			for (int i = 0; i < places.size() && !g.done(); i++) {
				long p = places.getLong(i);
				int ax = (int) (p >> 32), az = (int) p;
				if (g.knows(p)) continue;
				if (LodManager.unwanted()) throw new java.util.concurrent.CancellationException();
				g.learn(p, bare.collect(ax * 64, az * 64, 64), far.area(ax, az), b, sea, hasWater);
			}
			return g;
		});
	}

	/** The groves of all biomes in a tile. */
	private Map<Surface.Style, Grove> groves(TileData t, Surface.Style[] style, int step, int ox, int oz, boolean learn) {
		var all = new IdentityHashMap<Surface.Style, Grove>();
		for (var s : style) if (s != null && !all.containsKey(s)) all.put(s, grove(t, s, style, step, ox, oz, learn));
		return all;
	}

	/**
	 * Boxes in place of trees. real: around those that grow there. Otherwise, where nobody has worked them out yet, such as
	 * grow elsewhere in the same biome.
	 */
	private void crowns(TileData t, Surface.Style[] style, boolean[] barren, Map<Surface.Style, Grove> groves, int step, int ox, int oz, boolean real) {
		t.crown = new int[W * W];
		t.crownMore = new int[W * W];
		t.crownTint = new int[W * W];
		t.crownLook = new short[W * W];
		// Finer cells are smaller than a crown, so only some of them get one.
		int cell = Math.max(step, 8), mask = cell / step - 1, unit = cell > 16 ? 2 : 1;
		canopies.thin(8000);
		quick.thin(8000);
		Canopy known = null;
		int lastX = 0, lastZ = 0;
		for (int z = 1; z < W - 1; z++) for (int x = 1; x < W - 1; x++) {
			if ((x - 1 & mask) != 0 || (z - 1 & mask) != 0) continue;
			int i = z * W + x, wx = ox + x * step, wz = oz + z * step;
			if (cell <= CANOPY_STEP) {
				int ax = wx >> 6, az = wz >> 6;
				if (x == 1 && z == 1 || ax != lastX || az != lastZ) {
					known = canopies.peek(lastX = ax, lastZ = az);
					if (known == null && real) known = step <= 8 ? canopies.get(ax, az) : quick.get(ax, az);
				}
				if (known != null) {
					known.put(t, i, cell, wx & 63, wz & 63);
					continue;
				}
			}
			Surface.Style s = style[i];
			var grove = groves == null || s == null ? null : groves.get(s);
			if (grove != null) {
				boolean wet = t.water[i] != NONE;
				if (t.ground[i] == NONE || barren[i] || wet && t.water[i] - t.ground[i] > Grove.SHALLOW) continue;
				if (grove.put(t, i, cell, Surface.hash(level.seed(), wx, wz), wet)) {
					if (t.crown[i] != 0 && Looks.get(t.crownLook[i]).state().getBlock() != Blocks.PACKED_ICE && Surface.snowy(s, wx, t.ground[i] + Canopy.high(t.crown[i]), wz, sea)) t.crownTint[i] |= Voxels.SNOWY;
					continue;
				}
			}
			if (s == null || t.water[i] != NONE || t.ground[i] == NONE || s.trees().density() <= 0 || barren[i] || t.ground[i] <= sea && hasWater) continue;
			var tr = s.trees();
			long h = Surface.hash(level.seed(), wx, wz);
			float chance = (h & 0xFFFF) / 65536f, count = tr.density() * cell * cell / (GRID * GRID);
			int size = 2 * tr.radius() + 1;
			boolean dense = tr.density() * size * size / (GRID * GRID) * .85f > .5f;
			// A closed forest is a rough blanket with gaps, open land has single crowns.
			if (chance >= (dense ? .93f : count)) continue;
			int w = dense && cell > 8 ? cell : (int) Math.min(cell, size * Math.sqrt(Math.max(1, count))), free = cell - w + 1;
			int high = Math.max(3, tr.height() - 1 + (int) (h >>> 16 & 3));
			int wide = Math.max(1, (w + unit / 2) / unit);
			t.crown[i] = Canopy.box(high, wide, wide, (int) ((h >>> 20 & 0xFF) % free) / unit, (int) ((h >>> 28 & 0xFF) % free) / unit)
				| Math.min(63, tr.leaves() == Blocks.PACKED_ICE ? 0 : tr.leaves() == Blocks.ACACIA_LEAVES ? high - 2 : tr.conifer() ? high / 4 : high - Math.max(3, high / 2)) << 26;
			var leaves = tr.leaves() == Blocks.RED_MUSHROOM_BLOCK && (h >>> 40 & 1) != 0 ? Blocks.BROWN_MUSHROOM_BLOCK : tr.leaves();
			t.crownLook[i] = Looks.of(leaves).index();
			t.crownTint[i] = Surface.leafTint(s, tr.leaves()) & 0xFFFFFF | (Surface.snowy(s, wx, t.ground[i] + high, wz, sea) ? Voxels.SNOWY : 0);
		}
	}

	/** Beyond tree resolution a forest is just taller, leaf coloured ground. */
	private void forestTint(TileData t, Surface.Style[] style, boolean[] barren, Map<Surface.Style, Grove> groves, int step) {
		for (int i = 0; i < style.length; i++) {
			Surface.Style s = style[i];
			var grove = groves == null || s == null ? null : groves.get(s);
			if (grove != null && grove.cover() > 0) {
				// Where there are boxes one sees the true ground between them.
				if (t.crown != null || t.water[i] != NONE || t.ground[i] == NONE || barren[i]) continue;
				float cover = grove.cover();
				if (cover > .5f) t.topLook[i] = grove.look();
				t.topColor[i] = Looks.mix(t.topColor[i], grove.leaf(), cover);
				t.sideColor[i] = Looks.mix(t.sideColor[i], grove.leaf(), cover * .8f);
				continue;
			}
			if (s == null || t.water[i] != NONE || t.ground[i] == NONE || s.trees().density() < .03f || barren[i] || t.ground[i] <= sea && hasWater) continue;
			var tr = s.trees();
			float cover = Math.min(.92f, tr.density() * (2 * tr.radius() + 1) * (2 * tr.radius() + 1) / (GRID * GRID) * .85f);
			int leaf = Looks.mul(Looks.of(tr.leaves()).topColor(), Surface.leafTint(s, tr.leaves()));
			if (cover > .5f) t.topLook[i] = Looks.of(tr.leaves()).index();
			t.topColor[i] = Looks.mix(t.topColor[i], leaf, cover);
			t.sideColor[i] = Looks.mix(t.sideColor[i], leaf, cover * .8f);
			if (t.crown == null && step <= 16) t.ground[i] += (short) (tr.height() * cover);
		}
	}
}
