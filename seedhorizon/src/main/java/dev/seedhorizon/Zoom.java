package dev.seedhorizon;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** Zoom without steps: holding the key goes in, and the wheel goes on from there. */
public final class Zoom {
	/** At this point the smallest turn of the mouse already moves the picture by a few pixels. */
	public static final double MOST = 100_000;
	/** NOTCH: one click of the wheel. PULL: how fast it follows, about 5 / PULL seconds until it is there. */
	private static final double START = Math.log(4), NOTCH = Math.log(1.35), PULL = 14;
	private static final KeyMapping KEY = new KeyMapping("key.seedhorizon.zoom", InputConstants.KEY_Z, KeyMapping.Category.MISC);

	/** All as logarithms, so that every doubling takes equally long. */
	private static double aim = START, at, speed;
	/** Seconds per frame lately. A single slow frame would be seen as a jump, so the zoom rather falls a little behind. */
	private static double usual = .01;
	private static long last;

	private Zoom() {}

	static void init() { KeyMappingHelper.registerKeyMapping(KEY); }

	public static KeyMapping key() { return KEY; }

	/** How many times bigger things look. */
	public static double factor() { return Math.exp(at); }

	private static boolean held() { return KEY.isDown() && Minecraft.getInstance().gui.screen() == null; }

	/** Returns whether the wheel belongs to the zoom right now. */
	public static boolean wheel(double clicks) {
		if (!held()) return false;
		aim = Math.clamp(aim + clicks * NOTCH, 0, Math.log(MOST));
		return true;
	}

	/** Called for every frame. A spring that never overshoots: it neither starts nor stops with a jerk, at any frame rate. */
	public static float fov(float fov) {
		long now = System.nanoTime();
		double real = Math.min(.1, (now - last) / 1e9), dt = Math.min(.025, Math.min(real, usual * 1.5)), to = held() ? aim : 0;
		usual += (real - usual) * .1;
		last = now;
		if (!held()) aim = START;
		double off = at - to, push = (speed + PULL * off) * dt, fade = Math.exp(-PULL * dt);
		speed = (speed - PULL * push) * fade;
		at = Math.max(0, to + (off + push) * fade);
		if (Math.abs(at - to) < 1e-4 && Math.abs(speed) < 1e-3) {
			at = to;
			speed = 0;
		}
		return at == 0 ? fov : (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(fov) / 2) / factor()));
	}
}
