package kaptainwutax.seedcrackerX.util;

import net.minecraft.util.Util;

/** Opens a page like newer versions of the game do. */
public final class Browser {
	private Browser() {}

	public static void openUri(java.net.URI uri) { Util.getPlatform().openUri(uri); }
}
