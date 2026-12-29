package dev.seedhorizon;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.Noise;

/** What the game puts on top of the terrain in two kinds of biomes, with the same numbers: the needles of eroded badlands and the big icebergs of frozen oceans. */
final class Pillars {
	static final int NONE = 0, NEEDLES = 1, ICEBERGS = 2;

	private final Noise needle, needleRoof, needleSurface, berg, bergRoof, bergSurface;
	private final PositionalRandomFactory dice;
	private final int sea;

	Pillars(RandomState random, int sea) {
		this.sea = sea;
		dice = random.random;
		needle = random.getOrCreateNoise(Noises.BADLANDS_PILLAR);
		needleRoof = random.getOrCreateNoise(Noises.BADLANDS_PILLAR_ROOF);
		needleSurface = random.getOrCreateNoise(Noises.BADLANDS_SURFACE);
		berg = random.getOrCreateNoise(Noises.ICEBERG_PILLAR);
		bergRoof = random.getOrCreateNoise(Noises.ICEBERG_PILLAR_ROOF);
		bergSurface = random.getOrCreateNoise(Noises.ICEBERG_SURFACE);
	}

	/** Top face of the needle in a column, or MIN_VALUE. */
	int needle(int x, int z) {
		double d = Math.min(Math.abs(needleSurface.get(x, 0, z) * 8.25), needle.get(x * .2, 0, z * .2) * 15f);
		if (d <= 0) return Integer.MIN_VALUE;
		double roof = Math.abs(needleRoof.get(x * .75, 0, z * .75) * 1.5);
		return (int) Math.floor(64 + Math.min(d * d * 2.5, Math.ceil(roof * 50) + 24)) + 1;
	}

	/** Top face of the iceberg in a column, times two, plus one if it is of snow and not of ice; MIN_VALUE for none. ground: what it stands on, if that is above the sea. */
	int berg(Biome biome, int x, int z, int ground) {
		double d = Math.min(Math.abs(bergSurface.get(x, 0, z) * 8.25), berg.get(x * 1.28, 0, z * 1.28) * 15f);
		if (d <= 1.8) return Integer.MIN_VALUE;
		double roof = Math.abs(bergRoof.get(x * 1.17, 0, z * 1.17) * 1.5), high = Math.min(d * d * 1.2, Math.ceil(roof * 40) + 14);
		if (biome.shouldMeltFrozenOceanIcebergSlightly(new BlockPos(x, sea, z), sea)) high -= 2;
		if (high <= 2) return Integer.MIN_VALUE;
		var r = dice.at(x, 0, z);
		r.nextInt(4);
		int white = sea + 18 + r.nextInt(10);
		// Every hundredth block is left out.
		for (int y = (int) (high + sea) - 1; y >= Math.max(ground, sea); y--) if (r.nextDouble() > .01) return (y + 1) * 2 + (y > white ? 1 : 0);
		return Integer.MIN_VALUE;
	}
}
