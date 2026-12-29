package dev.seedhorizon.compat;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;

/** Only loaded when Sodium is installed. */
public final class SodiumCompat {
	public static boolean ready(int x, int y, int z) {
		var r = SodiumWorldRenderer.instanceNullable();
		return r != null && r.isSectionReady(x, y, z);
	}
}
