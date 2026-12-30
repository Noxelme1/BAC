package dev.seedhorizon.probe;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.level.levelgen.Heightmap;

/** Digs a hole into the edge of an island of the End, where most columns have no ground: with distant land and without it the picture must be the same. */
final class Hole {
	private static int at;
	private static int[] p;

	/** Returns false when it is over. */
	static boolean tick(Minecraft mc) {
		int t = at++;
		var l = mc.level;
		if (t == 0) {
			int cx = mc.player.blockPosition().getX(), cz = mc.player.blockPosition().getZ();
			for (int r = 0; r < 90 && p == null; r++) for (int i = -r; i <= r && p == null; i++) for (int k = 0; k < 4 && p == null; k++) {
				int x = cx + (k == 0 ? r : k == 1 ? -r : i), z = cz + (k == 2 ? r : k == 3 ? -r : i), y = l.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				if (y < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, (x & -16) + 15, z) > 0 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x + 3, z) < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x - 3, z) < 20 || l.getHeight(Heightmap.Types.WORLD_SURFACE, x, z + 3) < 20) continue;
				p = new int[]{x, y, z};
			}
			Probe.say("hole at " + java.util.Arrays.toString(p));
			if (p == null) return false;
			run(mc, "tp @a %d.5 %d %d.5 180 55".formatted(p[0], p[1] + 7, p[2] + 6));
		}
		if (t == 100) {
			shot(mc, 0);
			run(mc, "fill %d %d %d %d %d %d air".formatted(p[0] - 1, p[1] - 3, p[2] - 1, p[0] + 1, p[1] + 1, p[2] + 1));
		}
		if (t == 180) {
			shot(mc, 1);
			SeedHorizon.report("from the test");
		}
		if (t == 185) Config.INSTANCE.enabled = false;
		if (t == 210) shot(mc, 2);
		if (t == 215) Config.INSTANCE.enabled = true;
		return t < 215;
	}

	private static void shot(Minecraft mc, int n) { Screenshot.grab(mc.gameDirectory, "probe-hole-" + n + ".png", mc.getMainRenderTarget(), 1, c -> {}); }

	private static void run(Minecraft mc, String c) {
		var s = mc.getSingleplayerServer();
		s.execute(() -> s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(), "execute in minecraft:the_end run " + c));
	}
}
