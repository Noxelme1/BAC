package dev.seedhorizon;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import net.minecraft.client.Minecraft;

/** Lowers the detail of distant terrain while the game runs below 60 fps, and raises it again when there is room. */
public final class Pace {
	private static final double LOWEST = .4;
	/** Factor on the detail setting. */
	public static double scale = 1;
	private static final long FIRST_REST = 30_000_000_000L, LONGEST_REST = 480_000_000_000L;
	private static long since, frames, holdUntil;
	/** After a cut the detail stays down for a while, longer each time, or it would go up and down for ever and the land with it. */
	private static long calmUntil, rest = FIRST_REST;
	private static double before;

	private Pace() {}

	/** Once per frame. settled: no tiles are being built, so the frame rate is not disturbed by loading. */
	static void frame(boolean settled, boolean roomy) {
		refine(settled, roomy);
		var mc = Minecraft.getInstance();
		long now = System.nanoTime();
		if (!Config.INSTANCE.auto) scale = 1;
		// In the background the game limits itself; that says nothing about the computer.
		if (!Config.INSTANCE.auto || !mc.isWindowActive() || mc.getFramerateLimitTracker().getThrottleReason() != FramerateLimitTracker.FramerateThrottleReason.NONE || !settled) {
			since = 0;
			return;
		}
		if (since == 0) {
			since = now;
			frames = 0;
			return;
		}
		frames++;
		double seconds = (now - since) / 1e9;
		if (seconds < 2) return;
		double fps = frames / seconds;
		since = now;
		frames = 0;
		scale = next(scale, fps, Math.min(60, mc.options.framerateLimit().get()), now);
	}

	/** On top of that, for whoever stands still: down to columns of one pixel, while the frame rate stays above what is asked for. */
	public static double finer = 1;
	private static final double SMOOTH = 150, STEP = 1.2;
	/** Times the goal: from where on there is room for more, and what has to stay. Players look at the number, too, so only what is really left over is spent. A step makes for up to 1.44 times the work. */
	private static final double MORE = 2.4, LESS = 1.6;
	private static long from, count, enoughUntil;
	/** Test windows never have the focus. */
	private static final boolean TEST = Boolean.getBoolean("lodtest.refine");

	private static void refine(boolean settled, boolean roomy) {
		var mc = Minecraft.getInstance();
		if (!Config.INSTANCE.refine || scale < 1) finer = 1;
		long now = System.nanoTime();
		if (!Config.INSTANCE.refine || !mc.isWindowActive() && !TEST || mc.getFramerateLimitTracker().getThrottleReason() != FramerateLimitTracker.FramerateThrottleReason.NONE || from == 0) {
			from = now;
			count = 0;
			return;
		}
		count++;
		double seconds = (now - from) / 1e9;
		if (seconds < 1) return;
		double fps = count / seconds;
		from = now;
		count = 0;
		double was = finer;
		var screen = mc.getWindow().findBestMonitor();
		double shown = screen == null || screen.currentMode().getRefreshRate() < 30 ? 60 : screen.currentMode().getRefreshRate(), limit = mc.options.framerateLimit().get();
		// The slider ends at 260, which means without a limit.
		if (limit >= 260) limit = 1e9;
		if (mc.options.enableVsync().get()) limit = Math.min(limit, shown);
		finer = finer(finer, fps, Math.max(SMOOTH, shown), limit, settled && roomy && scale == 1 && now >= enoughUntil, Config.INSTANCE.thrifty ? Config.INSTANCE.pixels / LodManager.SEEN : Config.INSTANCE.pixels);
		// It was one step too much here. Trying again and again would make the land go to and fro.
		if (finer < was) enoughUntil = now + 60_000_000_000L;
	}

	/** For the problem report: what keeps the land from getting finer for whoever stands still. */
	static java.util.List<String> why(boolean roomy) {
		var mc = Minecraft.getInstance();
		var out = new java.util.ArrayList<String>();
		if (!Config.INSTANCE.refine) out.add("refining is switched off");
		if (!mc.isWindowActive()) out.add("window in the background");
		if (mc.getFramerateLimitTracker().getThrottleReason() != FramerateLimitTracker.FramerateThrottleReason.NONE) out.add("the game limits itself: " + mc.getFramerateLimitTracker().getThrottleReason());
		if (System.nanoTime() < enoughUntil) out.add("the last step was too much, next try in " + (enoughUntil - System.nanoTime()) / 1_000_000_000L + " s");
		if (!roomy) out.add("no memory left for finer land");
		if (finer < Config.INSTANCE.pixels && needed > 0 && reached < needed) out.add(Journal.line("%.0f fps, finer land from %.0f on", reached, needed));
		return out;
	}
	/** Frame rate of the last second, and the one it takes for the next step. */
	private static double reached, needed;

	/** limit: what the game allows itself; no more can be seen then, so all of it has to be reached. */
	public static double finer(double finer, double fps, double goal, double limit, boolean more, double most) {
		boolean capped = limit < goal * MORE;
		double up = capped ? limit * .97 : goal * MORE, down = capped ? limit * .9 : goal * LESS;
		reached = fps;
		needed = up;
		if (fps < down) return Math.max(1, finer / STEP);
		return more && fps >= up ? Math.min(Math.max(1, most), finer * STEP) : finer;
	}

	public static double next(double scale, double fps, double goal, long now) {
		if (before > 0) {
			// The last cut brought nothing, so the slowdown comes from elsewhere. Undo it and wait a while.
			boolean useless = fps < before * 1.04;
			before = 0;
			if (useless) {
				holdUntil = now + 60_000_000_000L;
				calmUntil = 0;
				return Math.min(1, scale / .8);
			}
		}
		if (fps < goal * .9 && scale > LOWEST && now >= holdUntil) {
			before = fps;
			calmUntil = now + rest;
			rest = Math.min(LONGEST_REST, rest * 2);
			return Math.max(LOWEST, scale * .8);
		}
		return fps > goal * 1.3 && now >= calmUntil ? Math.min(1, scale * 1.05) : scale;
	}
}
