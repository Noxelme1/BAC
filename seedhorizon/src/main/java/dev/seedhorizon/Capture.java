package dev.seedhorizon;

import static dev.seedhorizon.TileData.NONE;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;

/**
 * A copy of a real chunk, quickly made on the render thread, and what distant terrain keeps of it, worked out by a
 * worker: natural ground as a height map, trees as blocks, and everything built as the faces of the real block models.
 */
class Capture implements BlockAndTintGetter {
	private static final int GRID = 4;
	/** Per chunk. The most that was ever seen is a tenth of it; a server could make up chunks that take all the memory. */
	static final int MOST_FACES = 100_000;
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	final int cx, cz;
	private final ClientLevel level;
	final int bx, bz;
	private final int low, count, sea, minY;
	private final PalettedContainer<BlockState>[] states;
	private final DataLayer[] sky, lamp;
	final short[] heights = new short[256];
	/** The mod that made the land, if it is one with ways of its own. */
	Distant distant;
	/** Rooms no light gets to are shown as well. */
	boolean dark;
	/** Every 4 blocks; the game blends them anyway. */
	private final Map<ColorResolver, int[]> tints = new IdentityHashMap<>();

	/** For a copy that comes from elsewhere: it answers at(), light() and getBlockTint() itself. Heights are left to fill in. */
	Capture(int cx, int cz, int low, int count, int sea, int minY) {
		level = Minecraft.getInstance().level;
		this.cx = cx;
		this.cz = cz;
		bx = cx << 4;
		bz = cz << 4;
		this.low = low;
		this.count = count;
		this.sea = sea;
		this.minY = minY;
		states = null;
		sky = lamp = null;
	}

	/** Render thread. */
	@SuppressWarnings("unchecked")
	Capture(LevelChunk chunk) {
		level = (ClientLevel) chunk.getLevel();
		cx = chunk.getPos().x();
		cz = chunk.getPos().z();
		bx = cx << 4;
		bz = cz << 4;
		sea = level.getSeaLevel();
		minY = level.getMinY();
		int least = 64;
		for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) least = Math.min(least, heights[z * 16 + x] = (short) chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
		int top = level.getMinY() >> 4, l = Math.max(top, least - 40 >> 4);
		// Under a platform wider than the chunk there is daylight again, and the real ground further down.
		if (sea <= minY) l = top; // islands: how far down they go, and what lies below
		else if (open(chunk, l)) {
			while (l > top && open(chunk, l)) l--;
			l = Math.max(top, l - 2);
		}
		// Down to the bottom of deep water, or the sky would show through it.
		while (l > top && wet(chunk, l << 4)) l--;
		low = l;
		var sections = chunk.getSections();
		int n = 0;
		for (int i = 0; i < sections.length; i++) if (!sections[i].hasOnlyAir()) n = top + i + 1 - low;
		count = Math.max(1, n + 1);
		states = new PalettedContainer[count];
		sky = new DataLayer[count];
		lamp = new DataLayer[count];
		var engine = level.getLightEngine();
		for (int i = 0; i < count; i++) {
			int s = low + i - top;
			if (s < sections.length && !sections[s].hasOnlyAir()) states[i] = sections[s].getStates().copy();
			var pos = SectionPos.of(cx, low + i, cz);
			sky[i] = light(engine, LightLayer.SKY, pos);
			lamp[i] = light(engine, LightLayer.BLOCK, pos);
		}
		// The game blends colours across the border. Where the next chunk is missing it would mix in the default biome.
		int blend = Minecraft.getInstance().options.biomeBlendRadius().get();
		int west = there(-1, 0) ? 0 : blend, east = there(1, 0) ? 15 : 15 - blend, north = there(0, -1) ? 0 : blend, south = there(0, 1) ? 15 : 15 - blend;
		if (!(there(-1, -1) && there(1, -1) && there(-1, 1) && there(1, 1))) {
			// A missing corner matters only to the outermost points, which move along one side.
			west = Math.max(west, blend);
			east = Math.min(east, 15 - blend);
		}
		var pos = new BlockPos.MutableBlockPos();
		for (var r : new ColorResolver[]{BiomeColors.GRASS_COLOR_RESOLVER, BiomeColors.FOLIAGE_COLOR_RESOLVER, BiomeColors.WATER_COLOR_RESOLVER}) {
			int[] c = new int[16];
			for (int i = 0; i < 16; i++) {
				int x = Math.clamp(i % GRID * 4 + 2, Math.min(west, 7), Math.max(east, 8)), z = Math.clamp(i / GRID * 4 + 2, Math.min(north, 7), Math.max(south, 8));
				c[i] = level.getBlockTint(pos.set(bx + x, heights[z * 16 + x], bz + z), r);
			}
			tints.put(r, c);
		}
	}

	private boolean there(int x, int z) { return level.getChunkSource().getChunkNow(cx + x, cz + z) != null; }

	private static boolean wet(LevelChunk chunk, int y) {
		var s = chunk.getSection(chunk.getSectionIndex(y));
		if (s.hasOnlyAir()) return false;
		for (int i = 0; i < 256; i++) if (s.getFluidState(i & 15, y & 15, i >> 4).is(FluidTags.WATER)) return true;
		return false;
	}

	/** Caves are never this large above the sea, but it can be dark in the middle under a platform. */
	private boolean open(LevelChunk chunk, int section) {
		return section << 4 >= level.getSeaLevel() && chunk.getSection(section - (level.getMinY() >> 4)).hasOnlyAir() || daylight(section);
	}

	private boolean daylight(int section) {
		var sky = level.getLightEngine().getLayerListener(LightLayer.SKY);
		var pos = new BlockPos.MutableBlockPos();
		for (int i = 0; i < 64; i++) if (sky.getLightValue(pos.set(bx + (i & 3) * 5, (section << 4) + (i >> 4) * 5, bz + (i >> 2 & 3) * 5)) > 0) return true;
		return false;
	}

	private static DataLayer light(LevelLightEngine e, LightLayer type, SectionPos pos) {
		var l = e.getLayerListener(type);
		var d = l.getDataLayerData(pos);
		return d != null ? d.copy() : new DataLayer(l.getLightValue(pos.center()));
	}

	// ---- what the game's own colour and shape functions ask for

	@Override public CardinalLighting cardinalLighting() { return level.cardinalLighting(); }
	@Override public LevelLightEngine getLightEngine() { return level.getLightEngine(); }
	@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
	@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
	@Override public int getHeight() { return level.getHeight(); }
	@Override public int getMinY() { return minY; }
	@Override public BlockState getBlockState(BlockPos p) { return at(p.getX() - bx, p.getY(), p.getZ() - bz); }
	@Override public int getBlockTint(BlockPos p, ColorResolver r) {
		int[] c = tints.get(r);
		return c == null ? level.getBlockTint(p, r) : c[(p.getZ() & 15) / 4 * GRID + (p.getX() & 15) / 4];
	}

	BlockState at(int x, int y, int z) {
		if ((x | z) >>> 4 != 0) return beside(x, y, z);
		int s = (y >> 4) - low;
		var c = s < 0 || s >= count ? null : states[s];
		return c == null ? AIR : c.get(x, y & 15, z);
	}

	/** Neighbours are only asked whether they hide a face, so a rare wrong answer while they change does no harm. */
	private BlockState beside(int x, int y, int z) {
		try {
			var c = level.getChunkSource().getChunkNow(bx + x >> 4, bz + z >> 4);
			return c == null ? AIR : c.getBlockState(new BlockPos(bx + x, y, bz + z));
		} catch (RuntimeException e) {
			return AIR;
		}
	}

	/** Sky light << 4 | block light. */
	int light(int x, int y, int z) {
		int s = (y >> 4) - low;
		if (s < 0) return 0;
		if (s >= count) return 0xF0;
		if ((x | z) >>> 4 != 0) return lightBeside(x, y, z);
		return sky[s].get(x, y & 15, z) << 4 | lamp[s].get(x, y & 15, z);
	}

	/** Walls on the edge of a chunk are lit from the next one. */
	private int lightBeside(int x, int y, int z) {
		try {
			if (level.getChunkSource().getChunkNow(bx + x >> 4, bz + z >> 4) == null) return 0xF0;
			var pos = new BlockPos(bx + x, y, bz + z);
			var e = level.getLightEngine();
			return e.getLayerListener(LightLayer.SKY).getLightValue(pos) << 4 | e.getLayerListener(LightLayer.BLOCK).getLightValue(pos);
		} catch (RuntimeException e) {
			return 0xF0;
		}
	}

	// ---- sorting blocks

	private static boolean leafy(BlockState s) {
		return s.is(BlockTags.LEAVES) || s.getBlock() instanceof HugeMushroomBlock || s.is(Blocks.CHORUS_PLANT) || s.is(Blocks.CHORUS_FLOWER);
	}

	private static final Map<Block, Boolean> NATURAL = new java.util.concurrent.ConcurrentHashMap<>();

	/** Blocks landscapes are made of. */
	static boolean natural(BlockState s) {
		return NATURAL.computeIfAbsent(s.getBlock(), b -> {
			if (s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.BASE_STONE_NETHER) 
				|| s.is(BlockTags.ICE) || s.is(BlockTags.SNOW) || s.is(BlockTags.GRASS_BLOCKS) || s.is(BlockTags.MOSS_BLOCKS) || s.is(BlockTags.MUD) || s.is(BlockTags.SUBSTRATE_OVERWORLD)) return true;
			String n = BuiltInRegistries.BLOCK.getKey(b).getPath();
			return n.endsWith("_ore") || switch (n) {
				case "gravel", "clay", "sandstone", "red_sandstone", "calcite", "smooth_basalt", "dripstone_block", "pointed_dripstone", "end_stone", "obsidian", "magma_block",
					"bedrock", "powder_snow", "lava", "farmland", "dirt_path", "mycelium", "podzol", "terracotta", "white_terracotta", "orange_terracotta", "yellow_terracotta", "brown_terracotta", "red_terracotta", "light_gray_terracotta", "suspicious_sand", "suspicious_gravel", "amethyst_block", "raw_iron_block", "raw_copper_block" -> true;
				default -> false;
			};
		});
	}

	private boolean empty(BlockState s) { return s.isAir() || !s.getFluidState().isEmpty() && s.getCollisionShape(this, BlockPos.ZERO).isEmpty(); }

	/** Whether natural ground goes on below, instead of floating with daylight or a lot of air somewhere under it. Dark rooms in between do not count. */
	private boolean grounded(int x, int y, int z) {
		for (int b = y - 1, solid = 0, air = 0; b >= low << 4 && solid < 24; b--) {
			BlockState s = at(x, b, z);
			if (!empty(s)) {
				// What towers and bridges are built of proves nothing. In the badlands there is rock under the terracotta soon enough.
				if (natural(s) && !s.is(BlockTags.TERRACOTTA) && !s.is(Blocks.DRIPSTONE_BLOCK)) solid++;
				air = 0;
			} else if (solid >= 6 && distant != null && distant.caverns()) return true;
			else if (light(x, b, z) >> 4 > 0 || ++air >= 20 && b >= sea) return false;
			else solid = 0;
		}
		return true;
	}

	/** The faces of everything where the given blocks are, for rooms in the dark. */
	int[] rooms(House.Blocks blocks) {
		var scratch = SCRATCH.get();
		base = low << 4;
		layers = count * 16;
		int cells = 256 * layers;
		if (scratch.built.length < cells) {
			scratch.built = new BlockState[cells];
			scratch.leaves = new boolean[cells];
			scratch.wood = new boolean[cells];
		} else java.util.Arrays.fill(scratch.built, 0, cells, null);
		built = scratch.built;
		for (int c = 0; c < cells; c++) {
			BlockState s = blocks.at(c & 15, base + (c >> 8), c >> 4 & 15);
			if (s == null || s.isAir() || s.getCollisionShape(this, BlockPos.ZERO).isEmpty() && s.getLightEmission() == 0 && !(s.getBlock() instanceof EntityBlock)) continue;
			built[c] = s;
		}
		int[] out = faces(Minecraft.getInstance().getBlockColors(), scratch.full);
		built = null;
		return out.length == 0 ? null : out;
	}

	private BlockState[] built;
	private int base, layers;

	/** Worker thread. */
	/** Big arrays that every chunk needs for a moment. A thread keeps its own, or the garbage collector would have to stop the game for them all the time. */
	private static final class Scratch {
		BlockState[] built = {};
		boolean[] leaves = {}, wood = {};
		final long[][] full = new long[6][0];
	}
	private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

	Explored.Chunk work() {
		var scratch = SCRATCH.get();
		var out = new Explored.Chunk();
		out.trees.plants();
		var colors = Minecraft.getInstance().getBlockColors();
		var pos = new BlockPos.MutableBlockPos();
		base = low << 4;
		layers = count * 16;
		int cells = 256 * layers;
		if (scratch.built.length < cells) {
			scratch.built = new BlockState[cells];
			scratch.leaves = new boolean[cells];
			scratch.wood = new boolean[cells];
		} else {
			java.util.Arrays.fill(scratch.built, 0, cells, null);
			java.util.Arrays.fill(scratch.leaves, 0, cells, false);
			java.util.Arrays.fill(scratch.wood, 0, cells, false);
		}
		built = scratch.built;
		boolean[] leaves = scratch.leaves;
		var logs = new IntArrayList();
		boolean any = false, floats = states != null && sea <= minY;
		var spans = new it.unimi.dsi.fastutil.shorts.ShortArrayList();
		for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
			int i = z * 16 + x;
			out.ground[i] = out.water[i] = NONE;
			int pool = -1;
			boolean hollow = false;
			spans.clear();
			int last = NONE;
			for (int y = Math.min(heights[i], base + layers - 1); y >= base; y--) {
				BlockState s = at(x, y, z);
				if (s.isAir()) {
					// Below the sea these are caves, which are full of air for a moment after the game has made them.
					hollow |= pool >= sea;
					continue;
				}
				pos.set(bx + x, y, bz + z);
				int c = (y - base) * 256 + i;
				if (leafy(s)) {
					boolean white = at(x, y + 1, z).is(Blocks.SNOW);
					out.trees.add(x, y, z, out.trees.kindOf(Looks.of(s.getBlock()).index(), tint(colors, s, 0, pos) & 0xFCFCFC | (white ? Voxels.SNOWY : 0) | (s.is(Blocks.CHORUS_FLOWER) && s.getValue(net.minecraft.world.level.block.ChorusFlowerBlock.AGE) < 5 ? Voxels.LIVE : 0)));
					leaves[c] = true;
					continue;
				}
				if (s.is(BlockTags.LOGS)) {
					logs.add(c);
					continue;
				}
				// Frozen water is drawn like water, as one can look through it.
				if (s.is(Blocks.ICE) && out.water[i] == NONE && at(x, y - 1, z).getFluidState().is(FluidTags.WATER)) {
					pool = y;
					out.water[i] = (short) (y + 1);
					out.waterColor[i] = Looks.mul(Looks.of(Blocks.WATER).topColor(), getBlockTint(pos, BiomeColors.WATER_COLOR_RESOLVER) & 0xFFFFFF) | TileData.ICE;
					continue;
				}
				boolean dry = s.getFluidState().isEmpty();
				if (!dry && s.getFluidState().is(FluidTags.WATER)) {
					// Waterfalls are too thin to be a water level.
					if (out.water[i] == NONE && s.getFluidState().isSource()) {
						pool = y;
						out.water[i] = (short) (y + 1);
						out.waterColor[i] = Looks.mul(Looks.of(Blocks.WATER).topColor(), getBlockTint(pos, BiomeColors.WATER_COLOR_RESOLVER) & 0xFFFFFF);
					}
				}
				boolean snow = s.is(Blocks.SNOW), lava = s.getFluidState().is(FluidTags.LAVA);
				BlockState under = at(x, y - 1, z);
				if (snow && (leafy(under) || under.is(BlockTags.LOGS))) continue;
				if (!snow && Plants.of(s) instanceof Plants.Kind plant && (!s.is(Blocks.LILY_PAD) || out.water[i] == y)) {
					if (pool < 0 || y >= pool) {
						var list = out.trees.plants();
						list.add(x, y, z, list.kindOf(plant.sprite(), plant.tint(tint(colors, s, plant.tint(), pos))));
					}
					continue;
				}
				if (!snow && !lava && !s.is(Blocks.POWDER_SNOW) && s.getCollisionShape(this, pos).isEmpty() && s.getLightEmission() == 0 && !(s.getBlock() instanceof EntityBlock)) continue;
				if (!(snow ? natural(under) && grounded(x, y - 1, z) : natural(s) && (floats || pool >= 0 && y < sea || grounded(x, y, z)))) {
					built[c] = s;
					any = true;
					continue;
				}
				if (floats) {
					if (last != y + 1) {
						if (last != NONE) spans.add((short) last);
						spans.add((short) (y + 1));
					}
					last = y;
					if (spans.size() > 1 || spans.getShort(0) != y + 1) continue;
				}
				Block b = s.getBlock();
				var l = Looks.of(b);
				int color = Looks.mul(l.topColor(), tint(colors, s, 0, pos));
				out.ground[i] = (short) (snow ? y : y + 1);
				out.topLook[i] = out.sideLook[i] = l.index();
				if (snow && under.getBlock() != Blocks.GRASS_BLOCK && under.getBlock() != Blocks.PODZOL) out.sideLook[i] = Looks.of(under.getBlock()).index();
				out.topColor[i] = color;
				out.sideColor[i] = b == Blocks.GRASS_BLOCK ? Looks.mix(color, Looks.of(Blocks.DIRT).sideColor(), .5f) : snow ? Looks.of(Blocks.DIRT).topColor() : l.sideColor();
				out.light[i] = (byte) light(x, snow ? y : y + 1, z);
				if (lava) out.light[i] |= 15;
				if (!floats) break;
			}
			if (last != NONE) {
				if (out.under == null) java.util.Arrays.fill(out.under = new short[256], NONE);
				spans.add((short) last);
				out.under[i] = spans.getShort(1);
				if (spans.size() > 2) {
					if (out.deeper == null) out.deeper = new short[256][];
					out.deeper[i] = java.util.Arrays.copyOfRange(spans.toShortArray(), 2, spans.size());
				}
			}
			if (distant != null && out.water[i] != NONE && out.ground[i] != NONE && (out.waterColor[i] & TileData.ICE) == 0) {
				int tint = distant.waterTint(out.water[i] - out.ground[i]);
				if (tint != -1) out.waterColor[i] = Looks.mul(Looks.of(Blocks.WATER).topColor(), tint);
			}
			// Air below: this is a basin somebody built, not the surface of the sea.
			if (hollow) {
				out.water[i] = NONE;
				for (int y = pool; y >= base; y--) {
					BlockState s = at(x, y, z);
					if (s.isAir()) break;
					if (s.getBlock() instanceof LiquidBlock) built[(y - base) * 256 + i] = s;
				}
				any = true;
			}
		}
		// Logs belong to a tree if there are leaves around them or around the logs above. They come from the top down.
		boolean[] wood = scratch.wood;
		logs.sort((a, b) -> Integer.compare(b, a));
		for (int c : logs) {
			int x = c & 15, z = c >> 4 & 15, y = c >> 8;
			BlockState s = at(x, y + base, z);
			if (wood[c] = y + 1 < layers && wood[c + 256] || near(leaves, x, y, z)) out.trees.add(x, y + base, z, out.trees.kindOf(Looks.of(s.getBlock()).index(), 0xFCFCFC));
			else {
				built[c] = s;
				any = true;
			}
		}
		if (any) out.build = faces(colors, scratch.full);
		built = null;
		return out;
	}

	private boolean near(boolean[] leaves, int x, int y, int z) {
		for (int l = Math.max(0, y - 2); l <= Math.min(layers - 1, y + 3); l++) for (int b = Math.max(0, z - 3); b <= Math.min(15, z + 3); b++) for (int a = Math.max(0, x - 3); a <= Math.min(15, x + 3); a++)
			if (leaves[l * 256 + b * 16 + a]) return true;
		return false;
	}

	private int tint(net.minecraft.client.color.block.BlockColors colors, BlockState s, int index, BlockPos pos) {
		var src = index < 0 ? null : colors.getTintSource(s, index);
		return src == null ? 0xFFFFFF : src.colorInWorld(s, this, pos) & 0xFFFFFF;
	}

	// ---- faces of buildings

	private static final Direction[] DIRECTIONS = {Direction.WEST, Direction.NORTH, Direction.UP, Direction.EAST, Direction.SOUTH, Direction.DOWN};

	/** Light in front of a face, or -1 where nobody can look at it: behind a solid block or in a dark room. */
	private int open(int x, int y, int z, BlockState s, int side) {
		var d = DIRECTIONS[side];
		int nx = x + d.getStepX(), ny = y + d.getStepY(), nz = z + d.getStepZ();
		BlockState n = at(nx, ny, nz);
		if (n.isSolidRender() || s.skipRendering(n, d)) return -1;
		int l = light(nx, ny, nz), glow = s.getLightEmission();
		// Few steps of light keep walls in one piece.
		int day = l >> 4, lit = Math.max(l & 15, glow);
		if (day == 0 && lit == 0 && !dark) {
			// Deep water is dark without being a room.
			if (!n.getFluidState().isEmpty()) return 0;
			if (side != Mesher.DOWN || !at(nx, ny - 3, nz).isAir()) return -1;
			day = 1;
		}
		return (day >= 13 ? 15 : day == 0 && dark ? 0 : day | 1) << 4 | (lit == 0 ? 0 : lit | 1);
	}

	/** Five numbers per face, see Mesher.built. Equal faces of full blocks are joined. */
	private int[] faces(net.minecraft.client.color.block.BlockColors colors, long[][] full) {
		var out = new IntArrayList();
		var pos = new BlockPos.MutableBlockPos();
		int lo = layers, hi = -1, cells = 256 * layers, used = 0;
		for (int c = 0; c < cells; c++) {
			BlockState s = built[c];
			if (s == null) continue;
			int x = c & 15, z = c >> 4 & 15, l = c >> 8, y = l + base;
			pos.set(bx + x, y, bz + z);
			Form f = Form.of(s);
			if (f.full()) {
				lo = Math.min(lo, l);
				hi = l;
				for (int side = 0; side < 6; side++) {
					int light = open(x, y, z, s, side);
					if (light < 0) continue;
					var face = f.faces()[side];
					if ((used >> side & 1) == 0) {
						used |= 1 << side;
						// Joining the faces leaves only zeros behind.
						if (full[side].length < cells) full[side] = new long[cells];
					}
					full[side][c] = 1L << 62 | (long) face.flags() << 56 | (long) light << 48 | (long) tint(colors, s, face.tint(), pos) << 16 | face.sprite() & 0xFFFF;
				}
				continue;
			}
			int inside = light(x, y, z), own = Math.max(inside & 15, s.getLightEmission()), here = (inside >> 4 >= 13 ? 15 : inside >> 4 == 0 && dark ? 0 : inside >> 4 | 1) << 4 | (own == 0 ? 0 : own | 1);
			if (inside >> 4 == 0 && own == 0 && !dark) continue;
			for (var face : f.faces()) {
				int light = face.cull() ? open(x, y, z, s, face.side()) : here;
				if (light >= 0) add(out, face.side(), x * 16 + face.x0(), y * 16 + face.y0(), z * 16 + face.z0(), x * 16 + face.x1(), y * 16 + face.y1(), z * 16 + face.z1(),
					face.flags(), light, face.sprite(), s.getBlock() instanceof LiquidBlock && face.flags() != 0 ? getBlockTint(pos, BiomeColors.WATER_COLOR_RESOLVER) & 0xFFFFFF : Looks.mul(tint(colors, s, face.tint(), pos), face.color()));
			}
		}
		for (int side = 0; side < 6; side++) {
			long[] f = full[side];
			if ((used >> side & 1) == 0) continue;
			boolean flat = side == Mesher.UP || side == Mesher.DOWN, alongZ = side == Mesher.WEST || side == Mesher.EAST;
			int da = alongZ ? 16 : 1, db = flat ? 16 : 256;
			for (int c = lo * 256; c < (hi + 1) * 256; c++) {
				long k = f[c];
				if (k == 0) continue;
				int x = c & 15, z = c >> 4 & 15, l = c >> 8, maxA = 16 - (alongZ ? z : x), maxB = flat ? 16 - z : hi + 1 - l, a = 1, b = 1;
				while (a < maxA && f[c + a * da] == k) a++;
				grow:
				while (b < maxB) {
					for (int i = 0; i < a; i++) if (f[c + b * db + i * da] != k) break grow;
					b++;
				}
				for (int j = 0; j < b; j++) for (int i = 0; i < a; i++) f[c + j * db + i * da] = 0;
				int y = l + base, x1 = x + (alongZ ? 1 : a), z1 = z + (alongZ ? a : flat ? b : 1), y1 = y + (flat ? 1 : b);
				// A face is a flat box on its side of the blocks.
				if (side == Mesher.WEST) x1 = x;
				if (side == Mesher.EAST) x = x1;
				if (side == Mesher.NORTH) z1 = z;
				if (side == Mesher.SOUTH) z = z1;
				if (side == Mesher.UP) y = y1;
				if (side == Mesher.DOWN) y1 = y;
				add(out, side, x * 16, y * 16, z * 16, x1 * 16, y1 * 16, z1 * 16, (int) (k >> 56 & 3), (int) (k >> 48 & 255), (short) k, (int) (k >> 16 & 0xFFFFFF));
			}
		}
		return out.toIntArray();
	}

	static void add(IntArrayList out, int side, int x0, int y0, int z0, int x1, int y1, int z1, int flags, int light, short sprite, int tint) {
		if (out.size() >= MOST_FACES * 5) return;
		out.add(x0 | z0 << 9 | side << 18 | flags << 21 | light << 24);
		out.add(x1 | z1 << 9);
		out.add(y0 + 32768 | y1 + 32768 << 16);
		out.add(sprite & 0xFFFF);
		out.add(tint);
	}
}
