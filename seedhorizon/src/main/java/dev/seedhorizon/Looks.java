package dev.seedhorizon;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Average colours and atlas positions of blocks. Safe to use from any thread. */
public final class Looks {
	/** log2: size in pixels. turns: how the game lays the texture anew for every block, see below. */
	public record Sprite(float u0, float v0, float u1, float v1, int average, int log2, int turns) {}
	/** Not at all; its top by a quarter each time (grass, sand); mirrored, its top also by half a turn (stone). */
	public static final int STILL = 0, QUARTERS = 1, MIRRORED = 2;
	/** below: what lies under one such block, deep: what lies under four. */
	public record Look(short index, BlockState state, Sprite top, Sprite side, Block below, Block deep) {
		public int topColor() { return top.average; }
		public int sideColor() { return side.average; }
	}
	/** Atlas corner of the tinted layer on the sides of grass blocks. */
	public static float overlayU, overlayV;

	private static final ConcurrentHashMap<Block, Look> BY_BLOCK = new ConcurrentHashMap<>();
	private static volatile List<Look> all = new ArrayList<>();
	/** Atlas position of an almost white texel, used for flat colours, and that texel's colour. */
	public static float whiteU, whiteV;
	/** One of our own texture, which is as grey and as clear as water on average. Packs treat the colours of texture and biome differently. */
	public static float wetU, wetV;
	private static final int WET = 178;
	private static int whiteTexel = 0xFFFFFF;
	private static TextureAtlasSprite builtFor;

	static final Block ORANGE_TERRACOTTA = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("orange_terracotta"));

	private static final Block[] WORLDGEN = {
		Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.SAND, Blocks.SANDSTONE, Blocks.RED_SAND, Blocks.TERRACOTTA, ORANGE_TERRACOTTA,
		Blocks.SNOW_BLOCK, Blocks.GRAVEL, Blocks.MYCELIUM, Blocks.PODZOL, Blocks.MUD, Blocks.ICE, Blocks.PACKED_ICE, Blocks.CALCITE, Blocks.END_STONE,
		Blocks.COARSE_DIRT, Blocks.PALE_MOSS_BLOCK, Blocks.WATER, Blocks.OAK_LEAVES, Blocks.BIRCH_LEAVES, Blocks.SPRUCE_LEAVES, Blocks.JUNGLE_LEAVES,
		Blocks.ACACIA_LEAVES, Blocks.DARK_OAK_LEAVES, Blocks.MANGROVE_LEAVES, Blocks.CHERRY_LEAVES, Blocks.PALE_OAK_LEAVES, Blocks.ORANGE_POPLAR_LEAVES
	};

	/** Render thread. Returns true if looks were rebuilt, e.g. after a resource reload, so tiles must be too. */
	public static boolean ensure() {
		// Every frame: must not wait for a worker that is just adding a look.
		return atlas().getSprite(Identifier.withDefaultNamespace("block/snow")) != builtFor && rebuild();
	}

	private static synchronized boolean rebuild() {
		TextureAtlasSprite probe = atlas().getSprite(Identifier.withDefaultNamespace("block/snow"));
		builtFor = probe;
		whiteU = (probe.getU0() + probe.getU1()) / 2;
		whiteV = (probe.getV0() + probe.getV1()) / 2;
		var wet = atlas().getSprite(SeedHorizon.id("block/far_water"));
		wetU = (wet.getU0() + wet.getU1()) / 2;
		wetV = (wet.getV0() + wet.getV1()) / 2;
		var img = probe.contents().originalImage;
		whiteTexel = img.getPixel(probe.contents().width() / 2, probe.contents().height() / 2) & 0xFFFFFF;
		var overlay = atlas().getSprite(Identifier.withDefaultNamespace("block/grass_block_side_overlay"));
		overlayU = overlay.getU0();
		overlayV = overlay.getV0();
		List<Block> known = all.stream().map(l -> l.state.getBlock()).toList();
		BY_BLOCK.clear();
		all = new ArrayList<>();
		// Keep old indices stable: explored chunks already refer to them.
		for (Block b : known) of(b);
		for (Block b : WORLDGEN) of(b);
		sprites = spriteNames.stream().map(n -> convert(atlas().getSprite(n))).toArray(Sprite[]::new);
		Form.forget();
		Plants.forget();
		return true;
	}

	private static TextureAtlas atlas() {
		return Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS);
	}

	// Sprites of buildings, by number. Names survive a resource reload and a restart, places in the atlas do not.
	private static final ConcurrentHashMap<Identifier, Short> SPRITE_IDS = new ConcurrentHashMap<>();
	private static volatile List<Identifier> spriteNames = new ArrayList<>();
	private static volatile Sprite[] sprites = {};

	public static short sprite(TextureAtlasSprite s) { return sprite(s.contents().name()); }

	public static short sprite(Identifier name) {
		Short i = SPRITE_IDS.get(name);
		return i != null ? i : addSprite(name);
	}

	private static synchronized short addSprite(Identifier name) {
		Short i = SPRITE_IDS.get(name);
		if (i != null) return i;
		var names = new ArrayList<>(spriteNames);
		names.add(name);
		var next = java.util.Arrays.copyOf(sprites, names.size());
		next[names.size() - 1] = convert(atlas().getSprite(name));
		spriteNames = names;
		sprites = next;
		SPRITE_IDS.put(name, i = (short) (names.size() - 1));
		return i;
	}

	public static Sprite sprite(int index) { return sprites[index]; }
	public static Identifier spriteName(int index) { return spriteNames.get(index); }

	public static int count() { return all.size(); }
	public static int spriteCount() { return spriteNames.size(); }
	public static Look get(int index) { return all.get(index); }

	private static final ConcurrentHashMap<Block, Block> TRUNKS = new ConcurrentHashMap<>();

	/** What the tree with these leaves stands on. */
	static Look trunk(Look leaves) {
		return of(TRUNKS.computeIfAbsent(leaves.state().getBlock(), b -> {
			if (b == Blocks.RED_MUSHROOM_BLOCK || b == Blocks.BROWN_MUSHROOM_BLOCK) return Blocks.MUSHROOM_STEM;
			var id = BuiltInRegistries.BLOCK.getKey(b);
			// "orange_poplar_leaves" grow on a "poplar_log".
			for (String name = id.getPath(); name.endsWith("_leaves"); name = name.substring(name.indexOf('_') + 1)) {
				var log = BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath(id.getNamespace(), name.replace("_leaves", "_log")));
				if (log.isPresent()) return log.get();
			}
			return Blocks.OAK_LOG;
		}));
	}

	public static Look of(Block block) {
		Look l = BY_BLOCK.get(block);
		return l != null ? l : create(block);
	}

	private static synchronized Look create(Block block) {
		Look l = BY_BLOCK.get(block);
		if (l != null) return l;
		var id = BuiltInRegistries.BLOCK.getKey(block);
		TextureAtlasSprite top = sprite(block, id, "_top", "", "_still"), side = sprite(block, id, "_side", "", "_still");
		if (block instanceof RotatedPillarBlock) side = sprite(block, id, "", "_side");
		// A layer of snow stands for snow on grass.
		if (block == Blocks.SNOW) side = atlas().getSprite(Identifier.withDefaultNamespace("block/grass_block_snow"));
		if (block == Blocks.SNOW || block == Blocks.WATER) top = atlas().getSprite(Identifier.withDefaultNamespace(block == Blocks.SNOW ? "block/snow" : "block/water_still"));
		// Fields have become wet by the time somebody sees them.
		if (block == Blocks.FARMLAND) top = atlas().getSprite(Identifier.withDefaultNamespace("block/farmland_moist"));
		List<Look> next = new ArrayList<>(all);
		int turns = block == Blocks.SNOW || block == Blocks.WATER ? STILL : turns(block);
		l = new Look((short) next.size(), block.defaultBlockState(), convert(top, turns == QUARTERS || turns == MIRRORED ? turns : STILL), convert(side, turns == MIRRORED ? turns : STILL), below(block), deep(block));
		next.add(l);
		all = next;
		BY_BLOCK.put(block, l);
		return l;
	}

	private static Sprite convert(TextureAtlasSprite s) { return convert(s, STILL); }

	private static Sprite convert(TextureAtlasSprite s, int turns) {
		return new Sprite(s.getU0(), s.getV0(), s.getU1(), s.getV1(), average(s), 31 - Integer.numberOfLeadingZeros(Math.max(1, s.contents().width())), turns);
	}

	/** Asks the model itself, as resource packs may change that. */
	private static int turns(Block block) {
		try {
			var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(block.defaultBlockState());
			int[] tops = {-1, -1, -1, -1}, sides = {-1, -1, -1, -1};
			// Numbers close to each other nearly all begin alike.
			long seed = 1;
			for (int found = 0, tries = 0; found != 15 && tries < 200; tries++) {
				seed *= 0x9E3779B97F4A7C15L;
				int k = RandomSource.create(seed).nextInt(4);
				if ((found >> k & 1) != 0) continue;
				found |= 1 << k;
				var parts = new ArrayList<BlockStateModelPart>();
				model.collectParts(RandomSource.create(seed), parts);
				if (parts.isEmpty()) return STILL;
				tops[k] = lies(parts.getFirst().getQuads(Direction.UP));
				sides[k] = lies(parts.getFirst().getQuads(Direction.SOUTH));
			}
			if (java.util.Arrays.equals(tops, new int[]{0, 1, 2, 3})) return QUARTERS;
			return java.util.Arrays.equals(tops, new int[]{0, 4, 2, 6}) && java.util.Arrays.equals(sides, new int[]{0, 4, 0, 4}) ? MIRRORED : STILL;
		} catch (RuntimeException e) {
			SeedHorizon.LOG.debug("No model for {}", block, e);
			return STILL;
		}
	}

	/** How often a face's texture is turned by a quarter, clockwise seen from outside, and 4 if it is mirrored before that; -1 for anything else. */
	private static int lies(List<BakedQuad> quads) {
		if (quads.isEmpty()) return -1;
		var q = quads.getFirst();
		boolean up = q.direction() == Direction.UP;
		float u0 = 9, v0 = 9, u1 = -9, v1 = -9;
		for (int i = 0; i < 4; i++) {
			float u = UVPair.unpackU(q.packedUV(i)), v = UVPair.unpackV(q.packedUV(i));
			u0 = Math.min(u0, u);
			v0 = Math.min(v0, v);
			u1 = Math.max(u1, u);
			v1 = Math.max(v1, v);
		}
		// What is shown in the two corners that lie at the texture's top left and top right when nothing is turned.
		int[] at = new int[2];
		for (int i = 0; i < 4; i++) {
			var p = q.position(i);
			boolean right = p.x() > .5f, low = up ? p.z() > .5f : p.y() < .5f;
			int shown = (UVPair.unpackU(q.packedUV(i)) > (u0 + u1) / 2 ? 1 : 0) | (UVPair.unpackV(q.packedUV(i)) > (v0 + v1) / 2 ? 2 : 0);
			if (!low) at[right ? 1 : 0] = shown;
		}
		return switch (at[0] << 2 | at[1]) {
			case 0b0001 -> 0;
			case 0b1000 -> 1;
			case 0b1110 -> 2;
			case 0b0111 -> 3;
			case 0b0100 -> 4;
			case 0b1011 -> 6;
			default -> -1;
		};
	}

	private static Block below(Block b) {
		if (b == Blocks.GRASS_BLOCK || b == Blocks.MYCELIUM || b == Blocks.PODZOL || b == Blocks.COARSE_DIRT || b == Blocks.SNOW || b == Blocks.MUD) return Blocks.DIRT;
		if (b == Blocks.RED_SAND) return ORANGE_TERRACOTTA;
		if (b == Blocks.ICE) return Blocks.STONE;
		return b;
	}

	private static Block deep(Block b) {
		if (b == Blocks.SAND) return Blocks.SANDSTONE;
		if (b == Blocks.RED_SAND || BuiltInRegistries.BLOCK.getKey(b).getPath().endsWith("terracotta")) return Blocks.TERRACOTTA;
		if (below(b) == Blocks.DIRT || b == Blocks.DIRT || b == Blocks.GRAVEL || b == Blocks.SNOW_BLOCK || b == Blocks.ICE || b == Blocks.PALE_MOSS_BLOCK) return Blocks.STONE;
		return b;
	}

	private static TextureAtlasSprite sprite(Block block, Identifier id, String... suffixes) {
		TextureAtlas atlas = atlas();
		for (String s : suffixes) {
			var sp = atlas.getSprite(Identifier.fromNamespaceAndPath(id.getNamespace(), "block/" + id.getPath() + s));
			if (sp != atlas.missingSprite()) return sp;
		}
		return Minecraft.getInstance().getModelManager().getBlockStateModelSet().getParticleMaterial(block.defaultBlockState()).sprite();
	}

	private static int average(TextureAtlasSprite s) { return average(s, s.getU0(), s.getV0(), s.getU1(), s.getV1()); }

	/** Average colour of a part of a sprite. Of an animated one, the whole strip counts if all of it is asked for. */
	static int average(TextureAtlasSprite sprite, float u0, float v0, float u1, float v1) {
		var c = sprite.contents();
		float w = c.width() / (sprite.getU1() - sprite.getU0()), h = c.height() / (sprite.getV1() - sprite.getV0());
		int x0 = Math.clamp(Math.round((u0 - sprite.getU0()) * w), 0, c.width() - 1), y0 = Math.clamp(Math.round((v0 - sprite.getV0()) * h), 0, c.height() - 1);
		int x1 = Math.clamp(Math.round((u1 - sprite.getU0()) * w), x0 + 1, c.width()), y1 = Math.clamp(Math.round((v1 - sprite.getV0()) * h), y0 + 1, c.height());
		long r = 0, g = 0, b = 0, n = 0;
		for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
			int p = c.originalImage.getPixel(x, y);
			if ((p >>> 24) < 128) continue;
			r += p >> 16 & 255; g += p >> 8 & 255; b += p & 255; n++;
		}
		if (n == 0) return average0(c.originalImage.getPixel(0, 0));
		return (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
	}

	private static int average0(int p) { return p & 0xFFFFFF; }

	public static int mul(int a, int b) {
		return (a >> 16 & 255) * (b >> 16 & 255) / 255 << 16 | (a >> 8 & 255) * (b >> 8 & 255) / 255 << 8 | (a & 255) * (b & 255) / 255;
	}

	public static int mix(int a, int b, float t) {
		int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t), g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
		return r << 16 | g << 8 | (int) ((a & 255) * (1 - t) + (b & 255) * t);
	}

	/** Colour for our own water texture, which other textures of water may differ from. */
	public static int overWet(int c) {
		return Math.min(255, (c >> 16 & 255) * 255 / WET) << 16 | Math.min(255, (c >> 8 & 255) * 255 / WET) << 8 | Math.min(255, (c & 255) * 255 / WET);
	}

	/** Compensates for the white texel not being perfectly white. */
	public static int overWhite(int c) {
		int r = Math.min(255, (c >> 16 & 255) * 255 / Math.max(1, whiteTexel >> 16 & 255));
		int g = Math.min(255, (c >> 8 & 255) * 255 / Math.max(1, whiteTexel >> 8 & 255));
		return r << 16 | g << 8 | Math.min(255, (c & 255) * 255 / Math.max(1, whiteTexel & 255));
	}
}
