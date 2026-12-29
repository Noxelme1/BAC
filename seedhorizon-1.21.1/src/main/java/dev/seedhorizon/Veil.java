package dev.seedhorizon;

import net.minecraft.world.phys.Vec3;

/** Which tiles the last picture's depth hides. Not done in this version of the game, so nothing is ever hidden. */
final class Veil {
	static int tiles, parts;
	private Veil() {}
	static void begin(Vec3 cam, Object level) {}
	static int hidden(LodManager.Tile t) { return 0; }
	static void forget() {}
	static double reach() { return 0; }
}
