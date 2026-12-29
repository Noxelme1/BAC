package dev.seedhorizon.look;

public final class UVPair {
	private UVPair() {}

	public static float unpackU(long uv) { return Float.intBitsToFloat((int) (uv >> 32)); }
	public static float unpackV(long uv) { return Float.intBitsToFloat((int) uv); }
}
