package dev.seedhorizon.probe;

import com.mojang.blaze3d.platform.NativeImage;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Veil;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.opengl.GL33C;

/** The way it was drawn before and the new one in turn, at one place: how fast they are, and whether they look the same. */
public final class Speed {
	private static final double SECONDS = Double.parseDouble(System.getProperty("probe.fps", "0"));
	private static final int PAIRS = Integer.getInteger("probe.pairs", 0);
	/** old/new still twice, old/new turning, old/new flying; then pictures. */
	private static final int PHASES = Integer.getInteger("probe.phases", 8);
	/** For finding out where the time goes. */
	private static final boolean PARTS = Boolean.getBoolean("probe.parts");
	private static final String[] NAMES = {"all", "NO LAND", "no solid", "no water", "nothing but the screen passes", "no leaves", "no far land", "all"};
	private static int skip;
	static boolean on, done;
	private static String spot;
	private static int phase, n, pair, wait;
	private static long begun, before, first;
	private static final long[] took = new long[1 << 16];
	private static long[] cpu = new long[3];
	private static double x, y, z;
	private static float yaw, pitch;
	private static NativeImage a, b;
	private static int worst = -1, all, noise;
	private static long tiles, parts, drawn, quads;
	private static final int[] QUERY = new int[2];
	private static long card, cards;
	private static boolean asked, open, stands;

	/** Pictures of a flight: how many, how fast, and how long between two. */
	private static final int FILM = Integer.getInteger("probe.film", 0), FLY = Integer.getInteger("probe.fly", 25), EVERY = Integer.getInteger("probe.every", 400);
	private static final double BACK = Double.parseDouble(System.getProperty("probe.back", "0"));
	private static final double MOVE = Double.parseDouble(System.getProperty("probe.move", "1"));
	private static int shots;
	private static boolean films;
	private static final java.util.concurrent.atomic.AtomicInteger written = new java.util.concurrent.atomic.AtomicInteger();
	private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newFixedThreadPool(3);

	static boolean wanted() { return FILM > 0 || SECONDS > 0 || PAIRS > 0; }

	static void start(Minecraft mc, String at) {
		spot = at;
		on = true;
		done = false;
		var p = mc.player;
		x = p.getX();
		y = p.getY();
		z = p.getZ();
		yaw = p.getYRot();
		pitch = p.getXRot();
		phase = SECONDS > 0 ? -1 : PHASES;
		pair = all = noise = 0;
		worst = -1;
		mc.options.framerateLimit().set(SECONDS > 0 ? 260 : 60);
		films = FILM > 0;
		shots = 0;
		written.set(0);
		if (films) {
			mc.options.framerateLimit().set(60);
			way(!Boolean.getBoolean("probe.old"));
			begun = System.nanoTime();
		}
		mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
		if (phase >= 0) begin();
	}

	private static void way(boolean fresh) {
		Veil.off = !fresh;
		LodRenderer.keeps = fresh;
	}

	private static void begin() {
		n = 0;
		stands = false;
		first = 0;
		begun = System.nanoTime();
		tiles = parts = drawn = quads = card = cards = 0;
		if (phase < PHASES) way(PARTS || (phase & 1) == 1);
		if (PARTS) {
			dev.seedhorizon.gl.Painter.skip = phase < PHASES ? new int[]{0, 0, 7, 8, 15, 6, 1, 0}[phase] : 0;
			dev.seedhorizon.Config.INSTANCE.enabled = phase != 1;
		}
	}

	private static void put(Minecraft mc, double x, double y, double z, float yaw, float pitch) {
		var p = mc.player;
		p.setDeltaMovement(0, 0, 0);
		p.snapTo(x, y, z, yaw, pitch);
		p.setOldPosAndRot();
	}

	/** Before a picture is drawn. */
	public static void before(Minecraft mc) {
		if (!on || mc.player == null) return;
		if (films) {
			double t = (System.nanoTime() - begun) / 1e9;
			if (FLY == 0) return;
			// Flies for a while, then is back at once.
			if (BACK > 0) t = t < BACK ? t : Boolean.getBoolean("probe.stay") ? BACK : 0;
			if (Boolean.getBoolean("probe.side")) {
				put(mc, x + t * FLY, y, z, yaw, pitch);
				return;
			}
			put(mc, x - Math.sin(Math.toRadians(yaw)) * t * FLY, y, z + Math.cos(Math.toRadians(yaw)) * t * FLY, yaw, pitch);
			return;
		}
		if (phase < 0) {
			phase = 0;
			begin();
		}
		double t = (System.nanoTime() - begun) / 1e9;
		if (phase < PHASES) {
			boolean turns = !PARTS && phase / 2 == 2, flies = !PARTS && phase / 2 == 3;
			put(mc, x + (flies ? t * 20 : 0), y, z, turns ? yaw + (float) t * 45 : yaw, pitch);
			if (asked && GL33C.glGetQueryObjecti(QUERY[1], GL33C.GL_QUERY_RESULT_AVAILABLE) != 0) {
				if (t > 1) {
					card += GL33C.glGetQueryObjecti64(QUERY[1], GL33C.GL_QUERY_RESULT) - GL33C.glGetQueryObjecti64(QUERY[0], GL33C.GL_QUERY_RESULT);
					cards++;
				}
				asked = false;
			}
			if (QUERY[0] == 0) GL33C.glGenQueries(QUERY);
			open = !asked;
			if (open) GL33C.glQueryCounter(QUERY[0], GL33C.GL_TIMESTAMP);
		} else {
			// Flies past what is near and turns a little, then stands still for the pictures.
			stands = t >= 2;
			double go = Math.min(t, 2) - 2;
			put(mc, x + pair * 12 + go * 14 * MOVE, y + (pair % 3 - 1) * go * 2 * MOVE, z + pair * 5 + go * 9 * MOVE, yaw + pair * 47 + (float) go * 12, pitch);
		}
	}

	/** After it. */
	public static void after(Minecraft mc) {
		if (!on || mc.player == null) return;
		long now = System.nanoTime();
		if (films) {
			if (shots >= FILM) {
				if (written.get() < FILM) return;
				films = false;
				end(mc);
				return;
			}
			if (now - begun < BACK * 1e9 + (shots + 1) * EVERY * 1_000_000L) return;
			int k = shots++;
			var l = SeedHorizon.lods();
			Probe.say("film " + k + " " + l.waiting() + ", chunks " + mc.level.getChunkSource().getLoadedChunksCount() + ", veiled " + Veil.tiles + "+" + Veil.parts);
			grab(mc, i -> WRITER.execute(() -> {
				try (i) {
					i.writeToFile(mc.gameDirectory.toPath().resolve("screenshots/film-" + k + ".png"));
				} catch (IOException e) {
					Probe.say("cannot save " + e);
				}
				written.incrementAndGet();
			}));
			return;
		}
		if (phase >= 0 && phase < PHASES) {
			if (open) {
				GL33C.glQueryCounter(QUERY[1], GL33C.GL_TIMESTAMP);
				asked = true;
				open = false;
			}
			// The first second is for the lists and the processor to settle.
			if (now - begun < 1e9) {
				before = now;
				cpu = SeedHorizon.CPU.clone();
				return;
			}
			if (first == 0) first = before;
			if (n < took.length) took[n++] = now - before;
			before = now;
			tiles += Veil.tiles;
			parts += Veil.parts;
			drawn += LodRenderer.drawn;
			quads += LodRenderer.quads;
			if (now - begun < (1 + SECONDS) * 1e9) return;
			Arrays.sort(took, 0, n);
			Probe.say("fps %s %s %s: %.0f fps, middle %.2f ms, worst hundredth %.1f, card %.2f ms, own CPU ms pick %.2f prepare %.2f draw %.2f (listen %.2f ask %.2f), %,d quads, %d tiles drawn, veiled %d + %d parts".formatted(spot, PARTS ? NAMES[phase] : new String[]{"still", "still", "turning", "flying"}[phase / 2],
				PARTS ? "" : (phase & 1) == 1 ? "NEW" : "old", n / ((now - first) / 1e9), took[n / 2] / 1e6, took[n - 1 - n / 100] / 1e6, card / 1e6 / Math.max(1, cards),
				(SeedHorizon.CPU[0] - cpu[0]) / 1e6 / n, (SeedHorizon.CPU[1] - cpu[1]) / 1e6 / n, (SeedHorizon.CPU[2] - cpu[2]) / 1e6 / n, (SeedHorizon.CPU[3] - cpu[3]) / 1e6 / n, (SeedHorizon.CPU[4] - cpu[4]) / 1e6 / n, quads / n, drawn / n, tiles / n, parts / n));
			phase++;
			if (phase == PHASES && PAIRS == 0) end(mc);
			else begin();
			if (phase == PHASES) {
				mc.options.framerateLimit().set(60);
				way(true);
			}
			return;
		}
		if (phase < PHASES || !stands) return;
		// Three pictures from the same place: new, old, and old once more to see what moves by itself.
		if (n == 0) {
			tiles = Veil.tiles;
			parts = Veil.parts;
			n = 1;
			grab(mc, i -> a = i);
			way(false);
			wait = 2;
		} else if (n == 1 && a != null && --wait <= 0) {
			n = 2;
			grab(mc, i -> b = i);
			way(true);
			wait = 20;
		} else if (n == 2 && b != null && --wait <= 0) {
			n = 3;
			grab(mc, c -> {
				int d = differ(a, b, c), own = differ(a, c, null);
				Probe.say("pair " + spot + " " + pair + ": " + d + " pixels only in the old one, " + own + " by themselves, veiled " + tiles + " + " + parts + " parts");
				all += d;
				noise += own;
				if (d > worst) {
					worst = d;
					try {
						a.writeToFile(mc.gameDirectory.toPath().resolve("screenshots/pair-new.png"));
						b.writeToFile(mc.gameDirectory.toPath().resolve("screenshots/pair-old.png"));
					} catch (IOException e) {
						Probe.say("cannot save " + e);
					}
				}
				a.close();
				b.close();
				c.close();
				a = b = null;
				way(true);
				if (++pair >= PAIRS) end(mc);
				else begin();
			});
		}
	}

	private static void end(Minecraft mc) {
		if (PAIRS > 0) Probe.say("pairs " + spot + ": " + all + " pixels differ, " + noise + " by themselves, worst " + worst);
		way(true);
		on = false;
		done = true;
		mc.options.framerateLimit().set(Integer.getInteger("probe.cap", 30));
	}

	private static void grab(Minecraft mc, Consumer<NativeImage> to) { Screenshot.takeScreenshot(mc.getMainRenderTarget(), to::accept); }

	private static int differ(NativeImage a, NativeImage b, NativeImage c) {
		int n = 0;
		for (int y = 0; y < a.getHeight(); y++) for (int x = 0; x < a.getWidth(); x++) {
			int p = a.getPixel(x, y), q = b.getPixel(x, y);
			if (c != null && c.getPixel(x, y) != p) continue;
			if (Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255)) > 24) n++;
		}
		return n;
	}
}
