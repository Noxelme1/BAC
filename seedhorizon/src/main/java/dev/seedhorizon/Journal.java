package dev.seedhorizon;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * What happened in the last minutes, for whoever wants to report a problem: one line for every second, and all complaints of this mod.
 * Nothing is written until the player asks for it, and then to a file in their own logs folder. Seeds, server addresses and names stay out of it.
 */
public final class Journal {
	private static final int SECONDS = 1200, MOST_ERRORS = 60;
	private static final ArrayDeque<String> LINES = new ArrayDeque<>(), ERRORS = new ArrayDeque<>();
	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static long second, last, worst;
	private static int frames, slow;
	private static String where = "";
	/** The fog of the last picture, where it begins and ends. */
	public static float fogStart, fogEnd;

	private Journal() {}

	static void init() {
		var listener = new AbstractAppender("SeedHorizon journal", null, null, true, Property.EMPTY_ARRAY) {
			@Override public void append(LogEvent e) {
				if (!e.getLevel().isMoreSpecificThan(org.apache.logging.log4j.Level.WARN)) return;
				var out = new StringWriter();
				out.append(LocalDateTime.now().format(CLOCK)).append(' ').append(e.getLevel().name()).append(' ').append(e.getMessage().getFormattedMessage());
				if (e.getThrown() != null) {
					out.append('\n');
					e.getThrown().printStackTrace(new PrintWriter(out));
				}
				String text = out.toString();
				synchronized (ERRORS) {
					ERRORS.add(text.length() > 6000 ? text.substring(0, 6000) + " ..." : text);
					if (ERRORS.size() > MOST_ERRORS) ERRORS.removeFirst();
				}
			}
		};
		listener.start();
		// Only a help. A game with another logger goes without.
		if (LogManager.getLogger("SeedHorizon") instanceof org.apache.logging.log4j.core.Logger l) l.addAppender(listener);
	}

	/** For every picture. lods: null where there is no distant land. */
	static void frame(LodManager lods, Vec3 cam) {
		long now = System.nanoTime(), took = now - last;
		last = now;
		frames++;
		if (took < 60_000_000_000L) worst = Math.max(worst, took);
		if (took > 50_000_000) slow++;
		if (now - second < 1_000_000_000L) return;
		var mc = Minecraft.getInstance();
		double seconds = (now - second) / 1e9;
		second = now;
		var out = new StringBuilder(LocalDateTime.now().format(CLOCK));
		String here = mc.level == null ? "" : mc.level.dimension().toString();
		if (!here.equals(where)) out.append(" ENTERED ").append(where = here);
		out.append(line(" at %.0f %.0f %.0f look %.0f %.0f | fps %.0f worst %.0f ms slow %d", cam.x, cam.y, cam.z, mc.player == null ? 0 : net.minecraft.util.Mth.wrapDegrees(mc.player.getYRot()), mc.player == null ? 0 : mc.player.getXRot(),
			frames / seconds, worst / 1e6, slow));
		frames = slow = 0;
		worst = 0;
		if (lods == null) out.append(" | no distant land");
		else out.append(line(" | range %.0f fog %.0f to %.0f | %s | %d drawn %.2fM quads, behind hills %d, hidden %d | real chunks %s | %s", lods.range, fogStart, fogEnd, lods.report(), LodRenderer.drawn, LodRenderer.quads / 1e6, LodRenderer.behindHills, LodRenderer.veiled(), LodRenderer.border(), lods.why()));
		synchronized (LINES) {
			LINES.add(out.toString());
			if (LINES.size() > SECONDS) LINES.removeFirst();
		}
	}

	static String line(String how, Object... v) { return String.format(Locale.ROOT, how, v); }

	/** Writes all of it down and returns where. note: what the player says about it, or null. */
	public static Path save(String note) throws java.io.IOException {
		var mc = Minecraft.getInstance();
		var folder = mc.gameDirectory.toPath().toAbsolutePath().normalize().resolve("logs");
		Files.createDirectories(folder);
		var out = new StringBuilder("BigAhhhChunks problem report, ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
		if (note != null) out.append("\n== What the player says ==\n").append(note).append('\n');
		var lods = SeedHorizon.lods();
		out.append("\n== Now ==\n").append(SeedHorizon.status()).append('\n');
		if (lods != null) out.append(lods.why()).append('\n').append(lods.waiting()).append('\n').append(lods.state()).append('\n').append(lods.shown()).append('\n').append(lods.memoryUse()).append('\n')
			.append("Real chunks: ").append(LodRenderer.border()).append('\n').append(LodRenderer.map()).append("Tiles that wait or show nothing:\n").append(lods.troubles());
		var run = Runtime.getRuntime();
		out.append("\n== Computer ==\n").append(SeedHorizon.card()).append('\n').append(line("Java %s, %d of %d MB in use, %d threads, %s", System.getProperty("java.version"), run.totalMemory() - run.freeMemory() >> 20, run.maxMemory() >> 20, run.availableProcessors(), System.getProperty("os.name"))).append('\n');
		var o = mc.options;
		out.append(line("Window %d x %d, render distance %d, simulation %d, fps limit %d, vsync %s, field of view %d, cutout leaves %s, shaders %s", mc.getWindow().getWidth(), mc.getWindow().getHeight(), o.getEffectiveRenderDistance(), o.simulationDistance().get(), o.framerateLimit().get(), o.enableVsync().get(), o.fov().get(), o.cutoutLeaves().get(), SeedHorizon.shadersActive())).append('\n');
		out.append("World: ").append(mc.getSingleplayerServer() != null ? "own" : mc.level != null ? "server" : "none").append('\n');
		out.append("\n== Settings ==\n").append(Config.INSTANCE.text()).append('\n');
		out.append("\n== Mods ==\n").append(SeedHorizon.mods()).append('\n');
		out.append("\n== Where the time went ==\n");
		for (var c : Cost.values()) out.append(line("%s: %d times, %.1f s%n", c, c.times.sum(), c.nanos.sum() / 1e9));
		for (int i = 0; i < Cost.LEVEL_TIMES.length; i++) if (Cost.LEVEL_TIMES[i].sum() > 0) out.append(line("step %d%s: %d tiles, %.1f ms each%n", 1L << i / 2, i % 2 == 0 ? " drafts" : "", Cost.LEVEL_TIMES[i].sum(), Cost.LEVEL_NANOS[i].sum() / 1e6 / Cost.LEVEL_TIMES[i].sum()));
		out.append("\n== What the threads are doing ==\n");
		int idle = 0;
		for (var e : Thread.getAllStackTraces().entrySet()) {
			String name = e.getKey().getName();
			var stack = e.getValue();
			if (!name.startsWith("SeedHorizon") && !name.equals("Server thread") || stack.length == 0) continue;
			// Waiting for something to do.
			if (java.util.Arrays.stream(stack).anyMatch(s -> s.getMethodName().equals("getTask"))) {
				idle++;
				continue;
			}
			out.append(name).append(' ').append(e.getKey().getState()).append('\n');
			for (int i = 0; i < Math.min(24, stack.length); i++) out.append("    ").append(stack[i]).append('\n');
		}
		out.append(idle).append(" with nothing to do\n");
		out.append("\n== Warnings and errors of this mod ==\n");
		synchronized (ERRORS) {
			if (ERRORS.isEmpty()) out.append("none\n");
			for (String e : ERRORS) out.append(e.replaceAll("(?<![0-9.])[0-9]{1,3}([.][0-9]{1,3}){3}(:[0-9]+)?(?![0-9.])", "ADDRESS")).append('\n');
		}
		out.append("\n== Second by second ==\n");
		synchronized (LINES) {
			for (String l : LINES) out.append(l).append('\n');
		}
		var file = folder.resolve("bigahhhchunks-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HH-mm-ss")) + ".txt");
		Files.writeString(file, clean(out.toString()));
		return file;
	}

	/** Whatever a message of another mod or of Java may have brought in. */
	static String clean(String s) {
		var mc = Minecraft.getInstance();
		String home = System.getProperty("user.home", ""), user = System.getProperty("user.name", ""), player = mc.getUser() == null ? "" : mc.getUser().getName();
		for (String h : new String[]{home, home.replace('\\', '/'), home.replace("\\", "\\\\")}) if (h.length() > 3) s = s.replace(h, "HOME");
		for (String n : new String[]{user, player}) if (n.length() > 2) s = s.replaceAll("(?i)(?<![A-Za-z0-9])" + java.util.regex.Pattern.quote(n) + "(?![A-Za-z0-9])", "USER");
		var server = mc.getCurrentServer();
		if (server != null) for (String n : new String[]{server.ip, server.name}) if (n != null && n.length() > 2) s = s.replace(n, "SERVER");
		// Of the player's own world too. A seed of a few digits could be any other number, so it only goes where it stands alone.
		for (var seed : new Long[]{ServerSeed.seed(), mc.getSingleplayerServer() == null ? null : (Long) mc.getSingleplayerServer().overworld().getSeed()}) if (seed != null && Math.abs(seed) > 9999) s = s.replaceAll("(?<![0-9])" + seed + "(?![0-9])", "SEED");
		return s.replaceAll("-?(?<![0-9])[0-9]{15,20}(?![0-9])", "NUMBER");
	}
}
