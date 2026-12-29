package dev.seedhorizon.df;

import net.minecraft.world.level.levelgen.DensityFunction;

/** A density function with the noise of a world in it, ready to be asked. Any thread. */
public record DensitySampler(DensityFunction f) {
	public ScopedDensityBuffer sample(DensityVolume v) {
		float[] out = new float[v.size()];
		int i = 0;
		for (int z = 0; z < v.nz; z++) for (int x = 0; x < v.nx; x++) for (int y = 0; y < v.ny; y++) out[i++] = (float) f.compute(v.at(x, y, z));
		return new ScopedDensityBuffer(out);
	}

	public float at(int x, int y, int z) { return (float) f.compute(new DensityFunction.SinglePointContext(x, y, z)); }
}
