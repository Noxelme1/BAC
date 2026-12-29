package dev.seedhorizon;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

/** What a shader pack is told about the camera while it draws the world behind a portal. Render thread. */
public final class FarView {
	/** Whether that is happening right now. Everything below only counts then. */
	public static boolean drawing;
	public static Camera camera;
	public static PortalLevel level;
	static double range;
	/** Colour, start and end of the fog. */
	public static float[] fog = new float[5];
	private static long tick;

	/** Puts the camera there, and lets colours of sky and fog go on like in the game. */
	static void look(Portals.Link l, Vec3 pos, float yaw, float pitch) {
		var mc = Minecraft.getInstance();
		boolean fresh = level == null || level.link != l;
		if (fresh) {
			level = new PortalLevel(mc, l);
			camera = new Camera();
			camera.setLevel(level);
			camera.setEntity(mc.player);
		}
		camera.setPosition(pos);
		camera.setRotation(yaw, pitch);
		var a = l.air;
		level.setRainLevel(a.rain());
		level.setThunderLevel(a.thunder());
		long now = mc.level.getGameTime();
		if (!fresh && now == tick) return;
		tick = now;
		level.getLevelData().setGameTime(now);
		camera.attributeProbe().tick(level, pos);
	}

	static void forget() {
		level = null;
		camera = null;
	}

	public static BlockPos at() { return BlockPos.containing(camera.position()); }
	public static int light(LightLayer type) { return level.getBrightness(type, at()); }
}
