package dev.seedhorizon.df;

public final class ScopedDensityBuffer implements AutoCloseable {
	public final float[] values;

	ScopedDensityBuffer(float[] values) { this.values = values; }

	public float get(int i) { return values[i]; }
	public void set(int i, float v) { values[i] = v; }
	@Override public void close() {}
}
