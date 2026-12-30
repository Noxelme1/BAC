package dev.seedhorizon;

/** Sampled columns of one tile, including a one-cell border so neighbouring tiles line up. */
public final class TileData {
	public static final int N = 64, W = N + 2;
	public static final short NONE = Short.MIN_VALUE;

	/** Y of the top face of each layer, or NONE. */
	public final short[] ground = new short[W * W], water = new short[W * W];
	public final int[] topColor = new int[W * W], sideColor = new int[W * W], waterColor = new int[W * W];
	/** Marks the colour of water under a layer of ice. */
	public static final int ICE = 0xFF000000;
	/** Index into Looks. They differ where a layer of snow covers another block. */
	public final short[] topLook = new short[W * W], sideLook = new short[W * W];
	/** Looks of the coloured layers of badlands, bottom up from bandsY, or null. */
	public short[] bands;
	public int bandsY;
	/** Single blocks of trees, relative to the outer corner of the border. */
	public Voxels trees = new Voxels();
	/** From afar a cell holds at most one box, standing for all its trees: as in Canopy, 0 for none. Null without crowns. */
	public int[] crown, crownMore, crownTint;
	public short[] crownLook;
	/** Whether some of the trees are only what is usual, because nobody has looked at their biome yet. */
	boolean guessed;

	/** Only what the player has seen, without a seed. Such land has no caves, and nothing around it that would hide what lies below. */
	public boolean alone;
	/** Lit caves below the ground, as in Caves.open but with the look of the floor + 1 in the lowest 16 bits, or null. */
	public int[][] hollow;

	/**
	 * Where caves lead over the edge of the tile: how they go on there, by column as in hollow, and how high the ground is around them. The tile next to it
	 * may be built without caves so far, and one would look out below the land. Null if there are none.
	 */
	public record Beyond(it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<int[]> columns, it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap ground) {
		public Beyond() { this(new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(), new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap()); }
		/** Counted in cells from the corner of the tile, from -REACH on. */
		static int key(int x, int z) { return x + REACH << 8 | z + REACH; }
		static int x(int key) { return (key >> 8) - REACH; }
		static int z(int key) { return (key & 255) - REACH; }
		/** So many blocks: daylight does not get further. */
		static final int REACH = 32;
	}
	public Beyond beyond;

	/** Height the big blocks are stacked from, so that no shore moves. */
	public int sea = 63;
	/** There are no caves in this world that could open below its land. */
	public boolean solid;

	/** Where islands float: the lowest block below each cell of ground, or NONE where nobody knows. Null in worlds that have ground everywhere. */
	public short[] under;
	/** What lies below that: top face and lowest block of each further layer, from the top down, by cell. */
	public final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<short[]> deeper = new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>(0);

	/** Whether there is land at this height, for a cell below whose ground it lies. */
	boolean filled(int i, int y) {
		if (under == null || under[i] == NONE || y >= under[i]) return true;
		short[] more = deeper.get(i);
		if (more != null) for (int k = 0; k < more.length; k += 2) if (y < more[k] && y >= more[k + 1]) return true;
		return false;
	}

	/** Whether nothing of a layer lies open at the height of a cell. */
	boolean filled(int i, int from, int to) { return ground[i] != NONE && to <= ground[i] && filled(i, from) && filled(i, to - 1); }

	/** The ground is another one now. seen: how far down it goes, or NONE, more: what lies below that. */
	void lies(int i, int seen, short[] more) {
		if (seen != NONE) {
			if (under == null) java.util.Arrays.fill(under = new short[W * W], NONE);
			under[i] = (short) seen;
			if (more == null) deeper.remove(i);
			else deeper.put(i, more.clone());
			return;
		}
		if (under == null || ground[i] != NONE && under[i] < ground[i]) return;
		// Lower than the first layer: the next one that goes further down is the first now.
		short[] old = deeper.remove(i);
		int k = 0;
		while (old != null && k < old.length && old[k + 1] >= ground[i]) k += 2;
		if (ground[i] == NONE) under[i] = NONE;
		else if (old == null || k >= old.length) under[i] = (short) (ground[i] - 1);
		else {
			under[i] = old[k + 1];
			if (k + 2 < old.length) deeper.put(i, java.util.Arrays.copyOfRange(old, k + 2, old.length));
		}
	}

	/** Sky light << 4 | block light above the ground where it is known, or null. */
	public byte[] light;
	/** Faces of buildings in one chunk, and where the chunk lies in the tile. dark: below the ground, where nobody notes down what has been seen. */
	public record Built(int[] faces, int x, int z, boolean dark) {
		public Built(int[] faces, int x, int z) { this(faces, x, z, false); }
	}
	public final java.util.List<Built> builds = new java.util.ArrayList<>();

	/**
	 * How many blocks are about half a pixel where cells of this size are shown. On a screen 1440 pixels high one block at a
	 * distance of 1000 blocks is one pixel, and a cell is first shown at N * step * quality blocks.
	 */
	static float halfPixel(int step) { return step * Config.INSTANCE.quality() * finer(step) / 32; }

	/** So far the land is shown with columns of a few pixels, however large the setting allows them to be, as hills and trees can still be made out there against the sky. Beyond that they grow to the setting. */
	private static final float CLEAR = 3000, GROWS = .35f;
	/** Those few pixels. Every face costs several times as much with a shader pack, which also draws it into its shadows. */
	static final float FINE = 2.5f, FINE_PACKS = 5;
	static volatile float fine = FINE;

	/** How many times as far cells of this size reach because of that. */
	static float finer(int step) {
		if (step == 1) return 1;
		float most = Config.INSTANCE.pixels / fine;
		return Math.max(1, Math.min(most, (float) Math.pow(most * Math.pow(CLEAR / (Config.INSTANCE.quality() * N * step), GROWS), 1 / (1 + GROWS))));
	}

	/** The least that is left of the detail of land seen from the side. */
	static double upright(int step) { return Math.clamp(Math.sqrt(CLEAR / (Config.INSTANCE.quality() * finer(step) * N * step)), .5, 1); }

	/** From here on a cell is shown as one big block with the picture of what lies on top there. */
	static final int BLOCKS = 8;
	/** Bigger cells keep this height, or mountains far away would be flat. */
	private static final int TALLEST = 64;
	static boolean blocks(int step) { return step >= BLOCKS && Config.INSTANCE.blocks; }

	/** Steps of ground smaller than half a pixel cannot be seen, but each of them costs faces. Counted from sea level, so that no shore moves. */
	static int terrace(int step) { return step < 4 ? 1 : Math.max(blocks(step) ? Math.min(step, TALLEST) : 1, Math.clamp(Integer.highestOneBit((int) halfPixel(step)), 1, 128)); }

	/**
	 * Single blocks have soft shadows where they meet: at every step of a slope, and all over the crown of a tree. Coarser
	 * cells have no such corners, and without this they would be brighter, with a visible ring where one becomes the other.
	 * By level: how much a slope of one block per block takes away, what is left of a wall, and what is left of leaves.
	 */
	private static final float[] SLOPE = {0, .09f, .13f, .17f}, WALL = {1, .98f, .97f, .965f}, LEAF = {1, .975f, .95f, .95f};

	private static int grey(float f) { return (int) (f * 255) * 0x10101; }
	private static float of(float[] by, int step) { return by[Math.min(by.length - 1, Integer.numberOfTrailingZeros(step))]; }
	static int wall(int step) { return grey(of(WALL, step)); }
	static int leaf(int step) { return grey(of(LEAF, step)); }

	void shade(int step) {
		if (step == 1) return;
		float k = of(SLOPE, step);
		int wall = wall(step);
		for (int z = 1; z < W - 1; z++) for (int x = 1; x < W - 1; x++) {
			int i = z * W + x;
			if (ground[i] == NONE) continue;
			if (step >= 4) sideColor[i] = Looks.mul(sideColor[i], wall);
			// In a few tones, so that what lies next to each other can still be one face.
			int tone = Math.round(k * (slope(i, 1, step) + slope(i, W, step)) * 20);
			if (tone > 0) topColor[i] = Looks.mul(topColor[i], grey(1 - tone / 20f));
		}
	}

	private float slope(int i, int next, int step) {
		int a = ground[i - next], b = ground[i + next];
		return a == NONE || b == NONE ? 0 : Math.min(1, Math.abs(b - a) / (2f * step));
	}

	void terraces(int size, int step) {
		if (size <= 1) return;
		// Buildings must neither sink into the ground nor float above it.
		var keep = new java.util.BitSet();
		for (var b : builds) for (int z = 0; z <= 16 / step; z++) for (int x = 0; x <= 16 / step; x++) keep.set(idx(Math.min(N, b.x() * 16 / step + x), Math.min(N, b.z() * 16 / step + z)));
		for (int i = 0; i < ground.length; i++) {
			int y = ground[i];
			if (y == NONE || keep.get(i)) continue;
			// Where one sees the bottom, big steps would show as edges in the brightness of the water.
			int by = water[i] != NONE ? Math.min(size, 4) : size;
			int to = sea + Math.floorDiv(y - sea + by / 2, by) * by;
			// Land stays land, and water keeps its depth.
			ground[i] = (short) (water[i] != NONE ? Math.min(to, water[i] - 1) : y > sea ? Math.max(to, sea + 1) : to);
			if (under == null || under[i] == NONE) continue;
			// Nobody sees half a cell from where cells are drawn this big, and even heights join.
			int even = Math.max(by, step), last = under[i] = (short) Math.min(sea + Math.floorDiv(under[i] - sea + even / 2, even) * even, ground[i] - by);
			short[] more = deeper.get(i);
			for (int k = 0; more != null && k < more.length; k += 2) {
				int a = sea + Math.floorDiv(more[k] - sea + even / 2, even) * even, b = Math.min(sea + Math.floorDiv(more[k + 1] - sea + even / 2, even) * even, a - by);
				if (a >= last) {
					// Too close to tell them apart.
					deeper.remove(i);
					break;
				}
				more[k] = (short) a;
				more[k + 1] = (short) (last = b);
			}
		}
	}

	/** Where a big block is wider than any tree, a wood is a block of leaves and not a flat plate on the ground. */
	void woods(int step) {
		if (crown == null || !blocks(step) || step < 32) return;
		short white = Looks.of(net.minecraft.world.level.block.Blocks.SNOW).index();
		for (int i = 0; i < crown.length; i++) {
			if (crown[i] == 0 || ground[i] == NONE || water[i] != NONE) continue;
			var look = Looks.get(crownLook[i]);
			// A single tree in the open does not turn all of the ground around it into leaves, and a wood has gaps. In a few tones, so that faces can still be joined.
			float part = Math.round(Canopy.width(crown[i]) * Canopy.depth(crown[i]) / 32f) / 8f;
			int bare = topColor[i];
			if (part < .5f) {
				int leaf = Looks.mul(look.topColor(), crownTint[i] & 0xFFFFFF);
				topColor[i] = Looks.mix(bare, leaf, part);
				sideColor[i] = Looks.mix(sideColor[i], leaf, part);
				continue;
			}
			ground[i] += Canopy.high(crown[i]) + Canopy.peak(crownMore[i]);
			boolean snow = (crownTint[i] & Voxels.SNOWY) != 0;
			sideLook[i] = topLook[i] = snow ? white : crownLook[i];
			int leaf = Looks.mul(look.topColor(), crownTint[i] & 0xFFFFFF);
			// Between snowy trees one sees their dark sides.
			int all = snow ? Looks.mix(Looks.get(white).topColor(), leaf, .35f) : leaf;
			topColor[i] = Looks.mix(bare, all, part);
			sideColor[i] = all;
		}
		crown = null;
	}

	/** How many levels of light so much water swallows: one per block. Coarser steps in the deep keep areas mergeable. */
	static int dark(int depth) { return depth < 6 ? depth : depth / 3 * 3; }

	/** How bright the game shows a level of light by day: never quite black, and brighter with the player's setting. */
	private static float lit(int level) {
		float l = level / 15f, k = .96f * l / (4 - 3 * l) + .03f, b = 1 - k, more = net.minecraft.client.Minecraft.getInstance().options.gamma().get().floatValue();
		return Math.min(1, .96f * (k + (1 - b * b * b * b - k) * more) + .03f);
	}

	/** How deep the water was that is solid now. Next to it one may still see down to the bottom, so the edges of the tile have to go down as far. */
	int deepest;

	/** From afar the bottom of a lake is only a tone in the colour of the water, so both become one surface. */
	void solidWater() {
		short wet = Looks.of(net.minecraft.world.level.block.Blocks.WATER).index(), ice = Looks.of(net.minecraft.world.level.block.Blocks.ICE).index();
		float[] lit = new float[16];
		for (int l = 0; l < 16; l++) lit[l] = lit(l);
		for (int i = 0; i < ground.length; i++) {
			if (water[i] == NONE) continue;
			// What rises out of the water stays as it is.
			if (ground[i] > water[i]) {
				water[i] = NONE;
				continue;
			}
			deepest = Math.max(deepest, water[i] - ground[i]);
			float k = lit[Math.max(0, 15 - dark(water[i] - ground[i]))];
			topColor[i] = sideColor[i] = Looks.mix(Looks.mul(topColor[i], (int) (k * 255) * 0x10101), waterColor[i] & 0xFFFFFF, .7f);
			if ((waterColor[i] & ICE) != 0) topColor[i] = sideColor[i] = Looks.mix(topColor[i], Looks.get(ice).topColor(), .65f);
			topLook[i] = sideLook[i] = (waterColor[i] & ICE) != 0 ? ice : wet;
			ground[i] = water[i];
			water[i] = NONE;
			if (light != null) light[i] = (byte) (light[i] & 15 | 0xF0);
		}
	}

	/** What trees stand on: the ground, or the water above it. */
	int floor(int i) { return Math.max(ground[i], water[i]); }

	public static int idx(int x, int z) { return (z + 1) * W + x + 1; }
}
