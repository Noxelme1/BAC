package dev.seedhorizon;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

/** There is no Flashback for NeoForge, so nothing is ever played back here. */
final class Replays {
	private Replays() {}

	static boolean watching() { return false; }

	/** The server of the player's own world, if there is one. */
	static IntegratedServer own() { return SeedHorizon.pretendRemote ? null : Minecraft.getInstance().getSingleplayerServer(); }
}
