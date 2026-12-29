package dev.seedhorizon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Picks surface blocks and trees from the biome. Works on names, so modded biomes get a sensible look too. */
public final class Surface {
	/** density: chance of a tree per 6x6 block area. */
	public record Trees(float density, Block leaves, int height, int radius, boolean conifer) {}
	public record Style(Holder<Biome> holder, Biome biome, String name, Block top, Trees trees, int grass, int foliage, int water, int pillars, int frost) {}

	private static final Trees NO_TREES = new Trees(0, Blocks.OAK_LEAVES, 0, 0, false);

	static Style style(Holder<Biome> holder) {
		Biome b = holder.value();
		String n = holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("plains");
		return new Style(holder, b, n, top(n), trees(n), b.getGrassColor(0, 0) & 0xFFFFFF, b.getFoliageColor() & 0xFFFFFF, b.getWaterColor() & 0xFFFFFF,
			holder.is(Biomes.ERODED_BADLANDS) ? Pillars.NEEDLES : Config.INSTANCE.waterFeatures && (holder.is(Biomes.FROZEN_OCEAN) || holder.is(Biomes.DEEP_FROZEN_OCEAN)) ? Pillars.ICEBERGS : Pillars.NONE,
			b.climateSettings.temperatureModifier() != Biome.TemperatureModifier.NONE ? 0 : b.getBaseTemperature() < .15f ? 1 : -1);
	}

	private static Block top(String n) {
		if (n.contains("end") && !n.contains("legend") || n.equals("small_end_islands")) return Blocks.END_STONE;
		if (n.contains("badlands")) return n.contains("wooded") ? Blocks.COARSE_DIRT : Blocks.RED_SAND;
		if (n.contains("desert") || n.contains("beach") || n.contains("dune")) return Blocks.SAND;
		if (n.contains("mushroom")) return Blocks.MYCELIUM;
		if (n.contains("old_growth") && n.contains("taiga")) return Blocks.PODZOL;
		if (n.contains("mangrove")) return Blocks.MUD;
		if (n.contains("frozen_peaks") || n.contains("ice_spikes")) return Blocks.SNOW_BLOCK;
		if (n.contains("stony_peaks")) return Blocks.CALCITE;
		if (n.contains("stony") || n.contains("jagged")) return Blocks.STONE;
		if (n.contains("gravelly")) return Blocks.GRAVEL;
		if (n.contains("snowy_slopes") || n.contains("grove") && !n.contains("cherry")) return Blocks.SNOW_BLOCK;
		if (n.contains("ocean")) return n.contains("warm") ? Blocks.SAND : Blocks.GRAVEL;
		return Blocks.GRASS_BLOCK;
	}

	private static Trees trees(String n) {
		if (n.contains("dark_forest")) return new Trees(.95f, Blocks.DARK_OAK_LEAVES, 8, 3, false);
		if (n.contains("pale_garden")) return new Trees(.9f, Blocks.PALE_OAK_LEAVES, 8, 3, false);
		if (n.contains("mangrove")) return new Trees(.8f, Blocks.MANGROVE_LEAVES, 9, 3, false);
		if (n.contains("cherry")) return new Trees(.3f, Blocks.CHERRY_LEAVES, 8, 4, false);
		if (n.contains("dappled")) return new Trees(.6f, Blocks.ORANGE_POPLAR_LEAVES, 10, 2, false);
		if (n.contains("birch")) return new Trees(.6f, Blocks.BIRCH_LEAVES, n.contains("old") ? 11 : 7, 2, false);
		if (n.contains("old_growth")) return new Trees(.6f, Blocks.SPRUCE_LEAVES, 20, 3, true);
		if (n.contains("taiga") || n.equals("grove")) return new Trees(.55f, Blocks.SPRUCE_LEAVES, 9, 2, true);
		if (n.contains("jungle")) return n.contains("sparse") ? new Trees(.12f, Blocks.JUNGLE_LEAVES, 8, 2, false) : new Trees(.9f, Blocks.JUNGLE_LEAVES, 13, 3, false);
		if (n.contains("savanna")) return new Trees(.07f, Blocks.ACACIA_LEAVES, 6, 3, false);
		if (n.contains("windswept_forest")) return new Trees(.3f, Blocks.SPRUCE_LEAVES, 8, 2, true);
		if (n.contains("windswept")) return new Trees(.02f, Blocks.SPRUCE_LEAVES, 8, 2, true);
		if (n.contains("wooded")) return new Trees(.35f, Blocks.OAK_LEAVES, 5, 2, false);
		if (n.contains("swamp")) return new Trees(.2f, Blocks.OAK_LEAVES, 7, 3, false);
		if (n.contains("forest") || n.contains("wood")) return new Trees(.65f, Blocks.OAK_LEAVES, 6, 2, false);
		if (n.contains("snowy_plains")) return new Trees(.01f, Blocks.SPRUCE_LEAVES, 8, 2, true);
		if (n.contains("plains") || n.contains("meadow")) return new Trees(.008f, Blocks.OAK_LEAVES, 6, 2, false);
		// Not trees, but they stand around like them.
		if (n.contains("mushroom")) return new Trees(.12f, Blocks.RED_MUSHROOM_BLOCK, 6, 2, false);
		if (n.contains("ice_spikes")) return new Trees(.35f, Blocks.PACKED_ICE, 8, 1, true);
		return NO_TREES;
	}

	static boolean snowy(Style s, int x, int y, int z, int sea) { return s.biome.hasPrecipitation() && frozen(s, x, y, z, sea); }

	/** Up to this far above the sea the cold depends on nothing but the biome. frost is 1 for cold ones, -1 for warm ones and 0 where that differs from place to place. */
	private static final int LOWLAND = 17;

	/** Water that has turned to ice. y is that of the block. */
	static boolean frozen(Style s, int x, int y, int z, int sea) {
		return s.frost != 0 && y <= sea + LOWLAND ? s.frost > 0 : s.biome.coldEnoughToSnow(new BlockPos(x, y, z), sea);
	}

	/** Whether this ground is one the trees of a biome do not take root in, as the red sand at the foot of wooded badlands. */
	static boolean barren(Style s, Block ground) {
		return ground != s.top && s.trees.density > 0 && (ground == Blocks.RED_SAND || ground == Blocks.SAND || ground == Blocks.GRAVEL || ground == Blocks.STONE
			|| net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(ground).getPath().endsWith("terracotta"));
	}

	static int leafTint(Style s, Block leaves) {
		if (leaves == Blocks.PACKED_ICE || leaves == Blocks.RED_MUSHROOM_BLOCK || leaves == Blocks.BROWN_MUSHROOM_BLOCK) return 0xFFFFFF;
		if (leaves == Blocks.SPRUCE_LEAVES) return 0x619961;
		if (leaves == Blocks.BIRCH_LEAVES) return 0x80A755;
		if (leaves == Blocks.CHERRY_LEAVES || leaves == Blocks.PALE_OAK_LEAVES || leaves == Blocks.ORANGE_POPLAR_LEAVES || leaves == Blocks.RED_POPLAR_LEAVES || leaves == Blocks.YELLOW_POPLAR_LEAVES || leaves == Blocks.AZALEA_LEAVES || leaves == Blocks.FLOWERING_AZALEA_LEAVES) return 0xFFFFFF;
		return s.foliage;
	}

	static long hash(long seed, long x, long z) {
		long h = seed ^ x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
		h = (h ^ h >>> 32) * 0xD6E8FEB86659FD93L;
		return (h ^ h >>> 32) * 0xD6E8FEB86659FD93L;
	}
}
