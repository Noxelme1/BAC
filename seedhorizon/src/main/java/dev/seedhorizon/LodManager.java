package dev.seedhorizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import java.lang.ref.SoftReference;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Quadtree of tiles around the camera. All methods run on the render thread unless noted. */
public final class LodManager implements AutoCloseable {
	private static final int N = TileData.N;
	/** Megabytes sent to the graphics card in one frame. */
	public static final int USUAL_UPLOAD = 24;
	/** Nine times as far as the border of the world, so that sums still fit into a number. */
	private static final int WORLD_LIMIT = Config.FARTHEST * 16;
	/** Explored chunks are still visible at this cell size. */
	private static final int EXPLORED_MAX_STEP = 32;

	private static final SoftReference<TileData> NOTHING = new SoftReference<>(null);

	public static final class Tile {
		final int level, tx, tz;
		public final int step, size, x0, z0;
		/** Kept to build the mesh again, but given up when memory runs short. */
		SoftReference<TileData> data = NOTHING;
		public Slab.Span opaque, water;
		public Mesher.Mesh mesh;
		boolean ready, pending, dirty;
		/** Built quickly without single trees, to fill the view before the slow work starts. */
		public boolean draft;
		/** Complete, but its ground will be replaced by the exact one when there is time. */
		boolean rushed;
		/** Trees to take over when it is built again. */
		Voxels grown;
		/** Radius of the planet its skirts were made for. */
		double planet;
		/** Setting its smallest details were chosen for. */
		float quality;
		/** Shown as four finer tiles. */
		boolean split;
		/** Parts, as in the mesh, in whose place finer tiles are drawn already. */
		int replaced;
		private Job job;
		/** Nothing here is higher, as far as is known: from its own mesh, or that of a bigger tile around it. */
		int top = UNKNOWN;
		/** Shows dark tunnels too. */
		boolean deep;
		long usedAt, builtAt;
		/** Parts on screen since the last choice, and before it. */
		private int shown, was;
		/** Parts at the edges, four for each side as in Mesher.SIDES, where the land next to it does not show how the caves of this tile go on. */
		int lone;
		/** Parts that are just appearing in place of other tiles, and since when. */
		int fadeParts;
		long fadeAt;
		/** Distance to the camera this frame. */
		double sortKey;
		/** Where it lies on the ball, and whether it is on screen: as FrustumIntersection says. */
		org.joml.Matrix4d place;
		int inside;
		/** Place in the list of visible tiles after the last choice. */
		private int at;
		/** Which parts are hidden behind something: see Veil. For two pictures in turn, their number in the upper half. */
		final long[] veil = new long[2];
		final LodRenderer.Runs land = new LodRenderer.Runs(), wet = new LodRenderer.Runs();
		/** What was drawn when that was found out. */
		final Mesher.Mesh[] veiled = new Mesher.Mesh[2];

		Tile(int level, int tx, int tz) {
			this.level = level;
			this.tx = tx;
			this.tz = tz;
			step = 1 << level;
			size = N << level;
			x0 = tx * size;
			z0 = tz * size;
		}

		public boolean empty() { return opaque == null && water == null; }

		void freeGpu() {
			veiled[0] = veiled[1] = null;
			if (opaque != null) opaque.close();
			if (water != null) water.close();
			opaque = water = null;
			memory -= bytes;
			bytes = 0;
		}
		long bytes;

		/** How far those parts have appeared, from 0 to 1. */
		float faded(long now) { return fadeParts == 0 ? 1 : Math.clamp((now - fadeAt) / FADE, 0, 1); }
	}

	private static final int UNKNOWN = Integer.MAX_VALUE;

	/** A new tile. Until it is built, it is about as high as what is shown in its place. */
	private Tile make(int level, int tx, int tz) {
		var t = new Tile(level, tx, tz);
		var around = tiles.get(key(level + 1, tx >> 1, tz >> 1));
		// Bigger cells may have missed a peak.
		if (around != null && around.top != UNKNOWN) t.top = around.top + (around.mesh == null ? 0 : Math.min(48, around.step * 2));
		return t;
	}

	/** Blocks from the camera down to the highest thing in a tile. */
	private double above(Tile t) { return view.above(t.top); }

	/** Parts of a tile that just gave way to others. own: its mesh is used by nobody else any more. */
	record Ghost(Tile tile, int parts, long since, boolean own) {}
	/** While one tile takes the place of another, every pixel shows exactly one of both, and more and more of them the new one. */
	static final float FADE = 1e8f;
	/** Pixels that may stay empty cost the graphics card more. When everything changes at once, nobody can follow it anyway. */
	private static final int MOST_GHOSTS = 160;
	final List<Ghost> ghosts = new ArrayList<>();
	private final List<Tile> before = new ArrayList<>();
	private final it.unimi.dsi.fastutil.longs.LongOpenHashSet above = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(), under = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

	/** Another number whenever something in the list of visible tiles is no longer as it was. */
	long version;
	private long looksBefore;

	private void dropGhosts(boolean all) {
		// Without the old ones the sky would show through what has only half appeared.
		if (all) for (Tile t : visible) t.fadeParts = 0;
		for (int i = ghosts.size() - 1; i >= 0; i--) {
			var g = ghosts.get(i);
			if (!all && now - g.since < FADE) continue;
			if (g.own) g.tile.freeGpu();
			ghosts.set(i, ghosts.getLast());
			ghosts.removeLast();
		}
	}

	/** Compares the new choice with the last one and lets what changed fade over. */
	private void changes(boolean atOnce) {
		for (Tile t : before) {
			t.was = t.shown;
			t.shown = 0;
		}
		for (Tile t : visible) t.shown = ~t.replaced & 0xFFFF;
		int gone = 0;
		if (!atOnce) {
			above.clear();
			under.clear();
			for (Tile t : before) if ((t.was & ~t.shown) != 0) {
				gone++;
				up(under, t);
			}
			if (gone > 0) for (Tile t : visible) if ((t.shown & ~t.was) != 0) up(above, t);
		}
		if (gone > 0 && gone + ghosts.size() <= MOST_GHOSTS) {
			// Only where something else takes its place. Next to real chunks LodRenderer has its own way.
			for (Tile t : before) if ((t.was & ~t.shown) != 0 && t.opaque != null && meets(above, t, false)) {
				ghosts.add(new Ghost(t, t.was & ~t.shown, now, false));
				t.usedAt = now;
			}
			fading(now);
			for (Tile t : visible) if ((t.shown & ~t.was) != 0) {
				t.fadeParts = meets(under, t, true) ? behind(t, t.shown & ~t.was) : 0;
				t.fadeAt = now;
			}
		} else for (Tile t : visible) if ((t.shown & ~t.was) != 0) t.fadeParts = 0;
		for (Tile t : visible) t.lone = t.mesh == null || !t.mesh.beyond() ? 0 : lone(t);
		for (Tile t : before) t.was = 0;
		before.clear();
		before.addAll(visible);
	}

	/** Which parts of which tiles are just fading away, and on which levels. */
	private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap leaving = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
	private int leavingLevels;

	/** Notes the ghosts that will still be there for as long as something that begins to appear now. */
	private void fading(long since) {
		leaving.clear();
		leavingLevels = 0;
		for (var g : ghosts) if (g.since >= since) {
			long k = key(g.tile.level, g.tile.tx, g.tile.tz);
			leaving.put(k, leaving.get(k) | g.parts);
			leavingLevels |= 1 << g.tile.level;
		}
	}

	/** Those of some parts of a tile that have ghosts everywhere behind them. The others must be there at once, or one would look through them into the sky. */
	private int behind(Tile t, int parts) {
		int all = 0, part = t.size / Mesher.PARTS;
		next:
		for (int left = parts; left != 0; left &= left - 1) {
			int p = Integer.numberOfTrailingZeros(left);
			for (int i = 0; i < 4; i++) {
				int x = t.x0 + p % Mesher.PARTS * part + ((i & 1) * 2 + 1) * part / 4, z = t.z0 + p / Mesher.PARTS * part + ((i >> 1) * 2 + 1) * part / 4;
				boolean there = false;
				for (int levels = leavingLevels; levels != 0 && !there; levels &= levels - 1) {
					int l = Integer.numberOfTrailingZeros(levels), size = N << l, tx = Math.floorDiv(x, size), tz = Math.floorDiv(z, size), of = size / Mesher.PARTS;
					there = (leaving.get(key(l, tx, tz)) >> (z - tz * size) / of * Mesher.PARTS + (x - tx * size) / of & 1) != 0;
				}
				if (!there) continue next;
			}
			all |= 1 << p;
		}
		return all;
	}

	private int lone(Tile t) {
		int all = 0, part = t.size / Mesher.PARTS;
		for (int s = 0; s < 4; s++) for (int a = 0; a < Mesher.PARTS * 2; a++) {
			int along = a * part / 2 + part / 4, x = t.x0 + (s == 0 ? -1 : s == 2 ? t.size : along), z = t.z0 + (s == 1 ? -1 : s == 3 ? t.size : along);
			var next = shown(x, z);
			// Real chunks have their own caves. What has only half appeared does not hide anything yet.
			if (next != null && (next.draft || next.rushed || next.step > SeedTerrain.TREE_STEP || next.faded(now) < 1)) all |= 1 << s * Mesher.PARTS + a / 2;
		}
		return all;
	}

	/** The tile that is shown at a place, or null. */
	private Tile shown(int x, int z) {
		for (int l = 0; l <= topLevel; l++) {
			int size = N << l, tx = Math.floorDiv(x, size), tz = Math.floorDiv(z, size), of = size / Mesher.PARTS;
			var t = tiles.get(key(l, tx, tz));
			if (t != null && (t.shown >> (z - t.z0) / of * Mesher.PARTS + (x - t.x0) / of & 1) != 0) return t;
		}
		return null;
	}

	/** For tests: what is shown at a place. */
	public String shownAt(double x, double z) {
		for (Tile t : visible) {
			int px = (int) Math.floor((x - t.x0) * Mesher.PARTS / t.size), pz = (int) Math.floor((z - t.z0) * Mesher.PARTS / t.size);
			if (px < 0 || pz < 0 || px >= Mesher.PARTS || pz >= Mesher.PARTS || (t.shown >> pz * Mesher.PARTS + px & 1) == 0) continue;
			var d = t.data.get();
			int cx = (int) Math.floor((x - t.x0) / t.step) + 1, cz = (int) Math.floor((z - t.z0) / t.step) + 1;
			return "step " + t.step + (t.draft ? " draft" : "") + (t.rushed ? " rushed" : "") + (d == null ? "" : (d.hollow == null ? " no caves" : d.hollow[cz * TileData.W + cx] == null ? " solid" : " HOLLOW") + " ground " + d.ground[cz * TileData.W + cx]) + " cell " + cx + "," + cz;
		}
		return "nothing";
	}

	/** For tests: parts one can look through into the sky, as they have only half appeared with nothing behind them. */
	public int seeThrough() {
		int n = 0;
		for (Tile t : visible) {
			if (t.faded(now) == 1) continue;
			fading(t.fadeAt);
			n += Integer.bitCount(t.fadeParts & ~behind(t, t.fadeParts));
		}
		return n;
	}

	/** For tests: parts that are just appearing, and those that swap at once in the last choice. */
	public int appearing() {
		int n = 0;
		for (Tile t : visible) if (t.faded(now) < 1) n += Integer.bitCount(t.fadeParts);
		return n;
	}

	/** Marks a tile and all that contain it. */
	private void up(it.unimi.dsi.fastutil.longs.LongOpenHashSet in, Tile t) {
		for (int l = t.level; l <= topLevel && in.add(key(l, t.tx >> l - t.level, t.tz >> l - t.level)); l++) ;
	}

	/** Whether one of the other tiles is a part of this one or contains it. */
	private boolean meets(it.unimi.dsi.fastutil.longs.LongOpenHashSet others, Tile t, boolean old) {
		if (others.contains(key(t.level, t.tx, t.tz))) return true;
		for (int l = t.level + 1; l <= topLevel; l++) {
			Tile o = tiles.get(key(l, t.tx >> l - t.level, t.tz >> l - t.level));
			if (o != null && (old ? o.was & ~o.shown : o.shown & ~o.was) != 0) return true;
		}
		return false;
	}

	private static long key(int level, int x, int z) { return (long) level << 58 | (x & 0x1FFFFFFFL) << 29 | z & 0x1FFFFFFFL; }
	/** A tile to build, chosen again every frame, so that turning or moving changes the order at once. */
	private record Want(Tile tile, int priority, boolean seen, boolean refine, boolean rough, boolean extra) {}
	private record Built(Tile tile, TileData data, Mesher.Mesh mesh, int epoch, boolean draft, boolean rushed, boolean deep, double planet, float quality) {}
	/** fresh: what to keep on disk, or null. */
	private record Sample(TileData data, boolean draft, boolean rushed, byte[] fresh) {}
	private record Job(Tile tile, int priority, long order, boolean polish, boolean dirty, Runnable body) implements Runnable, Comparable<Job> {
		@Override public void run() { body.run(); }
		@Override public int compareTo(Job o) { return priority != o.priority ? Integer.compare(priority, o.priority) : Long.compare(order, o.order); }
	}

	private final SeedTerrain terrain;
	private final Explored explored;
	/** Null without a seed. */
	private final TileCache cache;
	/** Null unless a mod makes some. */
	private final Rivers rivers;
	private boolean streams = Config.INSTANCE.streams;
	private final Long2ObjectOpenHashMap<Tile> tiles = new Long2ObjectOpenHashMap<>();
	private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
	/** Bytes in there. */
	private final java.util.concurrent.atomic.AtomicLong waiting = new java.util.concurrent.atomic.AtomicLong();
	private static final long MOST_WAITING = 256 << 20;

	private void taken(Built b) { if (b.mesh != null) waiting.addAndGet(-size(b.mesh.opaque) - size(b.mesh.water)); }

	private final ThreadPoolExecutor pool;
	private final AtomicInteger epoch = new AtomicInteger();
	private Mesher.Layout layout;
	private long frame, order, now;
	/** When and for what the visible tiles were chosen last. */
	private long pickedAt, pickedFor, pickTook;
	private double zoomBefore = 1;
	/** Nothing is left to do here, so looking again now and then is enough. */
	private boolean still;
	private double pickedX, pickedZ, pickedRange;
	/** Tiles were uploaded since the last choice. */
	private boolean fresh;
	public long picks;
	private int topLevel;
	private volatile boolean closed;

	public final List<Tile> visible = new ArrayList<>();
	/** Horizontal distance up to which tiles are drawn, already limited by the horizon. */
	public double range;
	private double camX, camZ;
	/** What the player sees of a square area (block coordinates and size). */
	public interface View {
		/** Real chunks already show all of it. */
		boolean covered(int x0, int z0, int size);
		boolean onScreen(int x0, int z0, int size);
		/** Zoomed in: nearer hills hide everything there below this height. */
		default boolean hidden(int x0, int z0, int size, int top) { return false; }
		/** Zoomed in: how far from the middle of the picture it is, 1 is the edge. */
		default double aside(int x0, int z0, int size) { return 0; }
		/** How much bigger things appear than with the normal field of view, at least 1. */
		double zoom();
		/** Radius in blocks within which real chunks are drawn. */
		double real();
		/** Height in blocks of what can be seen of the landscape from the side. */
		double rise();
		/** How far the camera is above this height; for UNKNOWN above the highest mountains there may be. */
		default double above(int top) { return Math.max(0, rise() - 456); }
		/** Changes with everything but the position that the choice of tiles depends on. */
		default long state() { return System.nanoTime(); }
		/** The hollow ball the land lies in, if it does. */
		default Globe inside() { return null; }
		/** Changes with the direction the player looks. */
		default long look() { return 0; }
		/** Whether the camera is below the ground, with no daylight around it. */
		default boolean below() { return false; }
	}
	private View view;
	/** The player is below the ground, where one can look along tunnels no daylight gets to. */
	public boolean below;
	private double deepReach;
	/** So far beyond the real chunks tunnels are shown. */
	private static final int TUNNELS = 256;
	/** Until the first view of a world is complete, which mostly happens behind the loading screen. */
	private boolean opening = true;
	private final List<Want> wanted = new ArrayList<>();
	/** Up to this distance every block is shown, but not before the view is complete, so that it never delays that. */
	public double reach;
	/** How many of the tiles for that are still to come. */
	public int extra;
	/** Up to this distance everything has all of its detail: all around, and of what is on screen. */
	public double exact, exactSeen;
	private double nearest, nearestSeen;
	/** Set while looking at a square that is only divided for that. */
	private boolean more;

	/** How far reach may go. */
	public double fullReach() {
		if (forced >= 0) return 0;
		// With a shader pack every block needs a face of its own, in a format several times as big.
		return Config.INSTANCE.thrifty ? Math.min(asked(), eye() * (view == null ? 1 : view.zoom())) : asked();
	}

	private double asked() { return Config.INSTANCE.sharp * 16 * (layout == null || layout.compact() ? 1 : .5) * Pace.scale * room; }

	/** Nobody can tell blocks of this size on screen, in pixels, from pairs of them. For tests it can be changed. */
	public static double tiny = 1.5;
	/** Down to columns of this size, in pixels, refining can still be seen. */
	static final double SEEN = 2;

	/** From this distance on single blocks are tiny without zoom. */
	private static double eye() {
		var c = Config.INSTANCE;
		return c.quality() * 64 * c.pixels / Math.min(tiny, c.pixels);
	}

	/** Tiles on screen that still wait for more detail, and those of them that lack even the quick version. */
	public int unfinished, missing;
	/** Of the biggest tiles, how many show nothing at all yet. */
	public int empty;
	/** Nothing was missing in the last frame. Slow work waits for that. */
	private boolean filled;
	/** All tiles around are built. */
	private boolean idle;

	/** Knows when nobody wants its work any more. */
	private final class Worker extends Thread {
		Worker(Runnable r) { super(r, "SeedHorizon worker"); }
		boolean unwanted() { return closed; }
	}

	/** Long work asks this in between. */
	static boolean unwanted() { return Thread.currentThread() instanceof Worker w && w.unwanted(); }

	Distant distant() { return terrain == null ? null : terrain.distant; }

	/** terrain may be null (multiplayer): then only explored chunks are shown. */
	LodManager(SeedTerrain terrain, Explored explored, TileCache cache) {
		this.cache = cache;
		this.terrain = terrain;
		this.explored = explored;
		rivers = Rivers.READY && terrain != null && cache != null && terrain.hasStreams() ? new Rivers(terrain, explored.beside("streams"), cache.id()) : null;
		int n = Config.INSTANCE.workers();
		pool = new ThreadPoolExecutor(n, n, 5, TimeUnit.SECONDS, new Line(), r -> {
			var t = new Worker(r);
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
	}

	/** Nothing in sight is missing. What is left can wait, so half of the threads will do and the processor stays cooler. */
	private boolean calm;
	private long busyAt;

	private void pace() {
		if (unfinished > 0 || missing > 0 || opening) busyAt = now;
		boolean c = now - busyAt > 300_000_000L;
		if (c == calm) return;
		calm = c;
		threads();
	}

	/** Takes over a changed number of threads. */
	void threads() {
		int n = calm ? (Config.INSTANCE.workers() + 1) / 2 : Config.INSTANCE.workers();
		if (n > pool.getMaximumPoolSize()) pool.setMaximumPoolSize(n);
		pool.setCorePoolSize(n);
		pool.setMaximumPoolSize(n);
	}

	/** For tests: what is still to be built. */
	public String waiting() {
		int dirty = 0, refine = 0, fresh = 0;
		for (Want w : wanted) {
			if (!w.tile.ready) fresh++;
			else if (w.refine) refine++;
			else dirty++;
		}
		return "missing " + missing + " unfinished " + unfinished + " queue " + pool.getQueue().size() + " active " + pool.getActiveCount() + " wanted new " + fresh + " finer " + refine + " renewed " + dirty + " later " + unpolished + " polishing " + polishing.get() + " reach " + (int) reach + " extra " + extra;
	}

	/** For tests: what is kept besides the land on the card. */
	public String memoryUse() {
		int data = 0;
		for (Tile t : tiles.values()) if (t.data.get() != null) data++;
		return tiles.size() + " tiles, " + data + " with data; " + (terrain == null ? "" : terrain.sizes());
	}

	/** For tests: what is drawn, per level. */
	public String shown() {
		var out = new StringBuilder();
		long sum = 0;
		for (int l = 0; l < 12; l++) {
			int n = 0;
			long bytes = 0;
			for (Tile t : visible) if (t.level == l) {
				n++;
				bytes += t.bytes;
			}
			sum += bytes;
			if (n > 0) out.append("step ").append(1 << l).append(": ").append(n).append(" tiles ").append(bytes / n >> 10).append(" KB each, ");
		}
		return out + "all " + (sum >> 20) + " MB, on the card " + (memory >> 20) + " MB";
	}

	/** For the problem report, once a second. */
	String report() {
		if (view == null) return "not begun";
		return Journal.line("zoom %.1f speed %.0f | in picture %d beside %d | missing %d unfinished %d extra %d to improve %d, queue %d + %d wanted, %d at work, %d uploads waiting | reach %.0f of %.0f, strip %.2f, detail x%.2f x%.2f, room %.2f | %d tiles, %d chosen, %d MB on the card, %d MB free there",
			zoom(), speed, inPicture, atEdge, missing, unfinished, extra, unpolished(), pool.getQueue().size(), wanted.size(), pool.getActiveCount(), built.size(), reach, fullReach(), strip, Pace.scale, Pace.finer, room, tiles.size(), visible.size(), memory >> 20, free >> 20);
	}

	/** What keeps the land from getting better right now. */
	String why() {
		if (view == null) return "not begun";
		var out = new ArrayList<String>();
		if (missing + unfinished > 0) out.add("still building what is in the picture");
		if (extra > 0) out.add("still building single blocks nearby");
		if (built.size() > 20) out.add("finished tiles wait for their upload");
		if (speed > FAST * high()) out.add("moving too fast for improvements");
		if (tight) out.add("graphics memory is short");
		if (room < 1) out.add("less detail because of graphics memory");
		if (Pace.scale < 1) out.add("less detail because of the frame rate");
		if (zoom() == 1) out.addAll(Pace.why(roomy()));
		else {
			if (strip < 1) out.add("less detail as there is too much in the zoomed picture");
			if (!quick()) out.add("frame rate too low for more detail while zoomed");
		}
		if (tiles.size() >= most) out.add("as many tiles as allowed");
		return out.isEmpty() ? "as good as it gets" : String.join(", ", out);
	}

	/** For the problem report: tiles in the picture that show nothing, less than they should, or have waited for long. */
	String troubles() {
		if (view == null) return "";
		var out = new StringBuilder();
		int n = 0;
		var all = new ArrayList<>(tiles.values());
		// Of what is there only what is looked at just now.
		all.removeIf(t -> t.usedAt < now - 3_000_000_000L || !view.onScreen(t.x0, t.z0, t.size) || t.ready && t.mesh != null && (!t.draft && !t.rushed && !t.dirty || t.at >= visible.size() || visible.get(t.at) != t));
		all.sort(java.util.Comparator.<Tile>comparingInt(t -> t.ready && t.mesh != null ? 1 : 0).thenComparingDouble(t -> distance(t.level, t.tx, t.tz)));
		for (Tile t : all) {
			if (n++ == 60) break;
			out.append(Journal.line("  step %d, %.0f blocks away, %d/%d:%s%s%s%s%s%s%s%n", t.step, distance(t.level, t.tx, t.tz), t.x0, t.z0, t.ready ? " there" : " not there", t.draft ? " draft" : "", t.rushed ? " quick version" : "", t.pending ? t.job != null && pool.getQueue().contains(t.job) ? " in line" : " being built" : "", t.dirty ? " to be renewed" : "", t.ready && t.mesh == null ? " FAILED" : "", t.ready && t.empty() ? " empty" : ""));
		}
		return out + "  " + all.size() + " in all\n";
	}

	/** Tiles on screen that still wait for their real trees. */
	public int inSight() { return inSight; }
	public int unpolished() { return unpolished + polishing.get(); }
	public int tileCount() { return tiles.size(); }
	/** How large columns really are on screen now, with everything that makes them finer or coarser than the setting. */
	double pixels() { return Config.INSTANCE.pixels / (Pace.scale * Pace.finer * room); }
	/** Whether something is being built that the player would see at once. */
	public boolean busy() { return pool.getQueue().size() + Math.max(0, pool.getActiveCount() - polishing.get()) + wanted.size() + inSight > 0; }

	public int queued() { return pool.getQueue().size() + pool.getActiveCount() + wanted.size() + unpolished; }

	/** Bytes per face in shared buffers, or 0. */
	int face() { return layout != null && layout.shared() ? layout.face() : 0; }

	/** Throws away meshes but keeps sampled data, e.g. when a shader pack changes the vertex format. */
	public void setLayout(Mesher.Layout l) {
		if (l.equals(layout)) return;
		TileData.fine = l.joins() ? TileData.FINE : TileData.FINE_PACKS;
		// Without a pack far water is drawn solid.
		if (layout != null && layout.compact() != l.compact()) for (Tile t : tiles.values()) if (t.step >= SOLID_WATER) t.data = NOTHING;
		layout = l;
		rebuild(false);
	}

	public void rebuild(boolean resample) {
		if (resample && cache != null) cache.check();
		if (resample && terrain != null) terrain.structures();
		visible.clear();
		before.clear();
		dropGhosts(true);
		epoch.incrementAndGet();
		for (Tile t : tiles.values()) {
			t.shown = t.fadeParts = 0;
			t.freeGpu();
			t.ready = t.pending = false;
			if (resample) t.data = NOTHING;
		}
		if (resample) tiles.clear();
	}

	public void update(double x, double z, double range, View view) {
		this.view = view;
		filled = missing == 0;
		below = terrain != null && Config.INSTANCE.caves && view.below();
		deepReach = below ? view.real() + TUNNELS : 0;
		frame++;
		long before = now;
		now = System.nanoTime();
		double way = Math.hypot(x - camX, z - camZ);
		if (way > JUMP * high()) {
			forget();
			reach = 0;
		}
		// Averaged, as the camera moves unevenly from frame to frame.
		speed += (way / Math.max(1e-4, (now - before) / 1e9) - speed) * Math.min(1, (now - before) / 5e8);
		camX = x;
		camZ = z;
		this.range = range;
		dropGhosts(way > JUMP * high());
		pace();
		boolean news = upload();
		if (rivers != null) rivers();
		ahead();
		long state = view.state();
		// Between two frames mostly nothing changes that would lead to another choice. While land is being built it does all the time, but nobody sees 10 ms.
		fresh |= news;
		// Once all of the picture is there, what still comes in is land behind the player or in reserve, which can wait for a moment.
		boolean calm = unfinished == 0 && missing == 0 && reach >= fullReach();
		double moved = Math.hypot(x - pickedX, z - pickedZ);
		if (!visible.isEmpty() && state == pickedFor && now - pickedAt < (!calm ? 10_000_000L : still && !fresh ? 1_000_000_000L : 50_000_000L)
			&& moved < Math.max(1, high() / 8) && Math.abs(range - pickedRange) < range * .01) return;
		// With very many tiles the choice takes milliseconds. Without zoom it is the same for all directions, so it can wait until it is a small part of the time again.
		if (!visible.isEmpty() && view.zoom() == 1 && zoomBefore == 1 && now - pickedAt < Math.min(pickTook * 12, 150_000_000L) && moved < 16 * high()) return;
		zoomBefore = view.zoom();
		fresh = false;
		still = false;
		pickedFor = state;
		pickedAt = now;
		pickedX = x;
		pickedZ = z;
		pickedRange = range;
		picks++;
		// Work without hurry fills the line, and what this picture needs would have to wait until there is room.
		if (view.zoom() > 1 && !sharp()) {
			int least = missing > 0 ? 200_000 : BEHIND;
			takeBack(j -> j.priority >= least);
		}
		unfinished = missing = empty = extra = inPicture = atEdge = 0;
		visible.clear();
		wanted.clear();
		nearest = nearestSeen = Double.MAX_VALUE;
		unpolished = inSight = 0;
		best = null;
		most = tiles.size() + 4000;
		bestPriority = Integer.MAX_VALUE;
		if (layout == null) {
			version++;
			return;
		}
		boolean atOnce = opening || way > JUMP * high();
		int top = 0;
		while (top < 21 && (double) (N << top) < range / 2) top++;
		topLevel = top;
		int size = N << top;
		int x0 = (int) Math.floor((x - range) / size), x1 = (int) Math.floor((x + range) / size);
		int z0 = (int) Math.floor((z - range) / size), z1 = (int) Math.floor((z + range) / size);
		for (int tz = z0; tz <= z1; tz++) for (int tx = x0; tx <= x1; tx++) if (!visit(top, tx, tz, true, true)) empty++;
		changes(atOnce);
		// Looking far along the ground with a strong zoom, there can be more to see than any computer draws smoothly. Counted before anything is built.
		sharpest = true;
		if (view.zoom() == 1) {
			strip = edge = 1;
			scarce = false;
		} else {
			skipped();
			// Giving up the reserve was not enough.
			scarce |= tightFor > 2;
			double most = (layout.compact() ? 2000 : 1000) * (scarce ? .6 : 1);
			if (atEdge > most) edge = Math.max(.02, edge * Math.max(.5, Math.sqrt(most / atEdge)));
			else if (atEdge < most * .6 && edge < 1) edge = Math.min(1, edge * 1.1);
			if (inPicture > most) strip = Math.max(.2, strip * Math.max(.7, Math.sqrt(most / inPicture)));
			else if (inPicture < most * .6 && strip < 1) strip = Math.min(1, strip * 1.1);
			else if (view.zoom() >= 2) {
				// Little land in the picture: go on until there are single blocks. One step after the other, so there is always something to see.
				double end = Math.pow(view.zoom(), .12) * Math.max(1, Config.INSTANCE.pixels / FINEST);
				// Steps get smaller where a big one would be too much.
				double by = inPicture * 2.25 < most * .8 ? 1.5 : inPicture * 1.44 < most * .8 ? 1.2 : 1;
				if (strip < end && by > 1 && quick()) {
					sharpest = false;
					if (missing == 0 && unfinished == 0) {
						strip = Math.min(end, strip * by);
						fresh = true;
					}
				}
			} else strip = Math.min(1, strip);
		}
		if (unfinished == 0 && !visible.isEmpty()) opening = false;
		exact = Math.min(nearest, reach);
		exactSeen = Math.min(nearestSeen, reach);
		double full = fullReach();
		if (reach > full) reach = full;
		// The list is worked off from near to far and from right ahead to behind, so there is no need to go in rings and wait for the last tile of each.
		else if (missing == 0 && !visible.isEmpty()) reach = full;
		long looks = visible.size();
		if (outlines.length < visible.size() * OUTLINE) outlines = new int[visible.size() * OUTLINE * 5 / 4];
		for (int i = 0; i < visible.size(); i++) {
			var t = visible.get(i);
			t.at = i;
			outline(t);
			looks = (looks ^ key(t.level, t.tx, t.tz) ^ (long) t.replaced << 44 ^ (long) t.lone << 28 ^ (long) t.fadeParts << 12 ^ (t.fadeParts == 0 ? 0 : t.fadeAt)) * 0x9E3779B97F4A7C15L;
			looks ^= looks >>> 29;
		}
		// Mostly the choice is the same as the last one.
		if (looks != looksBefore) version++;
		looksBefore = looks;
		boolean looked = idle;
		idle = wanted.isEmpty() && (idle || pool.getQueue().isEmpty() && pool.getActiveCount() == 0);
		start();
		if (best != null && speed <= FAST * high() && polishing.get() < Math.max(1, Config.INSTANCE.workers() / (view.zoom() > 1 ? 2 : best.step >= 8 && bestPriority < BEHIND * 2 ? 4 : 8)) && wanted.isEmpty()) polish(best);
		// What is to be improved is only looked for when idle.
		still = looked && wanted.isEmpty() && unpolished == 0 && extra == 0;
		if (!still) restedAt = now;
		else if (now - restedAt > REST && terrain != null) {
			restedAt = now;
			terrain.rest();
		}
		pickTook = System.nanoTime() - pickedAt;
		if (picks % (memory > limit || tight || overFor > 0 || zoomedFull() ? 20 : 120) == 0) evict();
	}

	/** So long nothing has to be done until what was computed for it and is not in use is given up, a half at a time. */
	private static final long REST = 10_000_000_000L;
	private long restedAt;

	/** West and north edge, size, lowest and highest block of each visible tile, side by side: walking through thousands of tiles and their meshes takes the processor much longer. */
	int[] outlines = {};
	static final int OUTLINE = 5;

	private void outline(Tile t) {
		if (t.at >= visible.size() || visible.get(t.at) != t || t.mesh == null) return;
		int i = t.at * OUTLINE;
		outlines[i] = t.x0;
		outlines[i + 1] = t.z0;
		outlines[i + 2] = t.size;
		outlines[i + 3] = t.mesh.minY;
		outlines[i + 4] = t.mesh.maxY;
	}

	/** Refining must leave some of the memory for what the player is going to see next. */
	boolean roomy() {
		look();
		if (room < 1 || limit < PLENTY || Config.INSTANCE.memory > 0 && memory > (long) Config.INSTANCE.memory * 700_000) return false;
		return (free < 0 || free > 2_000_000_000L) && memory < (free < 0 || !SeedHorizon.openGl() ? 2_500_000_000L : 6_000_000_000L);
	}

	private long askedAt, free = -1;
	/** So little is left on the card that the system starts to move things out into the slow main memory. */
	private boolean tight;
	private int tightFor, roomFor, overFor;
	/** Below this, giving up the reserve was not enough, and the land gets coarser. */
	private static final long SPARE = 700_000_000;

	private void look() {
		if (now - askedAt < 1_000_000_000L) return;
		askedAt = now;
		free = free();
		boolean before = tight;
		tight = free >= 0 && free < (tight ? 1_600_000_000L : 1_100_000_000L) && memory > 500_000_000L;
		tightFor = tight ? tightFor + 1 : 0;
		long own = Config.INSTANCE.memory > 0 ? (long) Config.INSTANCE.memory << 20 : Long.MAX_VALUE;
		boolean over = memory > own;
		if (tight && !before || over) evict();
		// Something else has let go of its memory, or the player looks at less land now.
		roomFor = room < 1 && limit == PLENTY && (free < 0 ? own < Long.MAX_VALUE : free > SPARE * 4) && memory < own * .6 ? roomFor + 1 : 0;
		if (roomFor > 20) {
			room = Math.min(1, room / .85);
			if (room > .99) room = 1;
			roomFor = 0;
		}
		overFor = over ? overFor + 1 : 0;
		if (overFor > 3 && room > .05) {
			room *= .85;
			overFor = 0;
		}
		// What is held in reserve is gone, and it was not enough.
		// Nearly nothing left at all: the game would start to swap, so do not wait and see.
		if ((tightFor > 8 && free < SPARE || tight && free < SPARE / 2) && room > .3) {
			if (room == 1) SeedHorizon.LOG.warn("The graphics card has only {} MB left with {} MB of distant land. Less detail until there is more.", free >> 20, memory >> 20);
			room *= .85;
			tightFor = 0;
		}
	}

	/** Bytes nobody uses on the graphics card, or -1 where the driver does not tell. */
	private static long free() {
		if (!SeedHorizon.openGl()) return CardMemory.free();
		var has = org.lwjgl.opengl.GL.getCapabilities();
		if (has.GL_NVX_gpu_memory_info) return org.lwjgl.opengl.GL11C.glGetInteger(org.lwjgl.opengl.NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) * 1024L;
		if (!has.GL_ATI_meminfo) return -1;
		int[] kb = new int[4];
		org.lwjgl.opengl.GL11C.glGetIntegerv(org.lwjgl.opengl.ATIMeminfo.GL_VBO_FREE_MEMORY_ATI, kb);
		return kb[0] * 1024L;
	}
	/** For tests. */
	public long freeOnCard() { return free; }

	public double zoom() { return view == null ? 1 : view.zoom(); }

	/** Improving what is already there must never be felt, so it gets few threads, and none while the player travels fast. */
	private final AtomicInteger polishing = new AtomicInteger();
	private double speed;
	/** The most important tile that could be improved, and how many there are. */
	private Tile best;
	private int bestPriority, unpolished, inSight;
	private static final double FAST = 15;
	/** From far up the land goes by as slowly as it is far away, so there one has to be this many times as quick for the same. */
	private double high() { return Math.max(1, view.rise() / 400); }
	/** One frame with a senseless picture, as while a world opens, must not ask for a million tiles. */
	private int most;
	/** What is only prepared for later must not use up the share of what is on screen, or that would fall back to the coarsest tile. */
	private boolean affordable() { return tiles.size() < (more ? most : most + 4000); }

	private static final int SOLID_WATER = 16;
	private static final double JUMP = 512;

	/** Work nobody has begun with is not done after all: the tile must look as if it had never been asked for, or it stays a draft for good. */
	private void giveBack(Job j) {
		if (j.tile == null) return;
		j.tile.pending = false;
		j.tile.job = null;
		j.tile.dirty |= j.dirty;
		if (j.polish) polishing.decrementAndGet();
	}

	/** After a teleport nobody waits for the tiles of the old place any more. */
	private void forget() {
		var jobs = new ArrayList<Runnable>();
		pool.getQueue().drainTo(jobs);
		for (var j : jobs) {
			giveBack((Job) j);
		}
	}

	/** Hands the most important tiles to the workers, just enough to keep them busy until the next frames. */
	private void start() {
		// The game itself may stand still for a second after a teleport. The workers must not run out of work then.
		int room = pool.getCorePoolSize() * (unfinished > 0 ? 60 : 10) - pool.getQueue().size();
		if (room <= 0 || wanted.isEmpty()) return;
		wanted.sort(java.util.Comparator.comparingInt(Want::priority));
		var now = wanted.subList(0, Math.min(room, wanted.size()));
		for (Want w : now) {
			Tile t = w.tile;
			t.pending = true;
			// What the tile shows until then stays as it is.
			boolean deep = t.deep || below && t.level == 0 && distance(0, t.tx, t.tz) < deepReach, draft = t.draft, rushed = t.rushed, dirty = t.dirty;
			if (t.dirty || deep != t.deep || w.refine || t.ready && t.quality != Config.INSTANCE.quality()) t.data = NOTHING;
			t.dirty = false;
			// Behind the player there is time to do it right at once.
			if (t.data.get() == null) draft = w.seen && terrain != null && !deep && (t.step <= SeedTerrain.TREE_STEP ? Config.INSTANCE.trees : terrain.slow()) && !w.refine && (t.draft || !t.ready && w.rough);
			if (t.data.get() == null) rushed = terrain != null && !draft && !deep && (t.step >= 8 ? rushes(t.step) : !w.extra && (rushes(t.step) && (Config.INSTANCE.caves || t.rushed || !idle)));
			submit(t, draft, rushed, deep, dirty, w.priority, false, opening || w.seen && !w.refine && missing > 100);
		}
		now.clear();
	}

	/** Whether a tile of this cell size is built on the quick ground first. */
	private static boolean rushes(int step) { return step >= 8 ? step <= SeedTerrain.CANOPY_STEP && Config.INSTANCE.trees : Config.INSTANCE.caves ? step <= 4 : step == 2; }

	/** What the player would see when zooming in, worked out while nothing else is to be done. It only goes to disk, so it costs the graphics card nothing. */
	private static final double AHEAD_ZOOM = 4;
	private static final int MOST_AHEAD = 1200;
	private final AtomicInteger aheadRound = new AtomicInteger();
	private long aheadLook, aheadSince;
	private double aheadX, aheadZ;
	private boolean aheadDone;

	private void ahead() {
		long look = view.look();
		if (look != aheadLook || away(camX - aheadX, camZ - aheadZ) > 1 || view.zoom() > 1 || !idle || missing + unfinished > 0) {
			aheadLook = look;
			aheadX = camX;
			aheadZ = camZ;
			aheadSince = now;
			aheadDone = false;
			aheadRound.incrementAndGet();
			return;
		}
		if (aheadDone || now - aheadSince < 700_000_000L || cache == null || terrain == null || terrain.slow() || below || forced >= 0) return;
		aheadDone = true;
		var list = new ArrayList<Tile>();
		int size = N << topLevel;
		for (int tz = (int) Math.floor((camZ - range) / size); tz <= (int) Math.floor((camZ + range) / size); tz++)
			for (int tx = (int) Math.floor((camX - range) / size); tx <= (int) Math.floor((camX + range) / size); tx++) ahead(list, topLevel, tx, tz);
		// The middle first. Worked out once for each.
		var order = new it.unimi.dsi.fastutil.objects.Reference2DoubleOpenHashMap<Tile>();
		for (Tile t : list) order.put(t, view.aside(t.x0, t.z0, t.size));
		list.sort(java.util.Comparator.comparingDouble(order::getDouble));
		var work = new ConcurrentLinkedQueue<>(list.subList(0, Math.min(MOST_AHEAD, list.size())));
		int round = aheadRound.get(), e = epoch.get();
		for (int i = Math.max(1, Config.INSTANCE.workers() / 3); i > 0; i--) pool.execute(new Job(null, Integer.MAX_VALUE, this.order++, false, false, () -> {
			Thread.currentThread().setPriority(Thread.MIN_PRIORITY);
			Tile t;
			while (!closed && round == aheadRound.get() && e == epoch.get() && (t = work.poll()) != null) try {
				if (cache.has(t.level, t.tx, t.tz)) continue;
				boolean rushed = rushes(t.step);
				cache.save(t.level, t.tx, t.tz, TileCache.write(terrain.tile(t.x0, t.z0, t.step, Config.INSTANCE.trees, false, rushed, false)), rushed);
			} catch (java.util.concurrent.CancellationException stop) {
				return;
			} catch (RuntimeException ex) {
				// Whoever needs it will find out as well, and say so.
				return;
			}
		}));
	}

	private void ahead(List<Tile> out, int level, int tx, int tz) {
		if (out.size() >= MOST_AHEAD * 8 || !relevant(level, tx, tz) || covered(level, tx, tz)) return;
		Tile t = tiles.get(key(level, tx, tz));
		if (t == null) t = make(level, tx, tz);
		if (view.aside(t.x0, t.z0, t.size) > 1 / AHEAD_ZOOM || !view.onScreen(t.x0, t.z0, t.size)) return;
		if (level > 0 && (inReach(t, Config.INSTANCE.thrifty ? Math.min(asked(), eye() * AHEAD_ZOOM) : reach) || coarse(t, 1, AHEAD_ZOOM, 1, LEAST))) for (int c = 0; c < 4; c++) ahead(out, level - 1, tx * 2 + (c & 1), tz * 2 + (c >> 1));
		else if (!t.ready || t.draft) out.add(t);
	}

	private void polish(Tile t) {
		polishing.incrementAndGet();
		var known = t.data.get();
		t.grown = t.step == 4 && known != null ? known.trees : null;
		t.data = NOTHING;
		t.pending = true;
		boolean dirty = t.dirty;
		t.dirty = false;
		submit(t, t.draft, false, t.deep, dirty, bestPriority, true, false);
	}

	private static double axis(double c, double lo, double size) { return c < lo ? lo - c : Math.max(0, c - lo - size); }

	private double distance(int level, int tx, int tz) {
		double s = N << level, x = axis(camX, tx * s, s), z = axis(camZ, tz * s, s);
		return Math.sqrt(x * x + z * z);
	}

	/** Math.hypot is made for the last digit and takes ten times as long. */
	private static double away(double a, double b) { return Math.sqrt(a * a + b * b); }

	private double farthest(Tile t) {
		return away(Math.max(Math.abs(t.x0 - camX), Math.abs(t.x0 + t.size - camX)), Math.max(Math.abs(t.z0 - camZ), Math.abs(t.z0 + t.size - camZ)));
	}

	private boolean relevant(int level, int tx, int tz) {
		long s = N << level;
		return distance(level, tx, tz) <= range && tx * s < WORLD_LIMIT && tz * s < WORLD_LIMIT && (tx + 1) * s > -WORLD_LIMIT && (tz + 1) * s > -WORLD_LIMIT;
	}

	private boolean covered(int level, int tx, int tz) { return level <= 2 && view.covered(tx * (N << level), tz * (N << level), N << level); }

	private boolean needed(int level, int tx, int tz) { return relevant(level, tx, tz) && !covered(level, tx, tz); }

	/** Keeps tiles below real chunks ready, so that they are there at once when the player leaves those chunks behind. */
	private void keep(int level, int tx, int tz) {
		if (!relevant(level, tx, tz)) return;
		Tile t = tiles.get(key(level, tx, tz));
		if (t == null) tiles.put(key(level, tx, tz), t = make(level, tx, tz));
		t.usedAt = now;
		if (level > 0 && tiles.size() < most && tooCoarse(t)) for (int c = 0; c < 4; c++) keep(level - 1, tx * 2 + (c & 1), tz * 2 + (c >> 1));
		else if (!t.ready && farthest(t) > view.real() - RIM) request(t, false, false);
	}

	/** Tiles this close to the end of the real chunks are built in advance. */
	private static final double RIM = 192;

	/**
	 * Picks what to draw for one square and returns false if nothing is there yet. Only the wanted detail is built, plus
	 * a few big tiles that fill the view meanwhile. rough: no single trees are shown here yet, so a quick version is no step back.
	 */
	private boolean visit(int level, int tx, int tz, boolean seen, boolean rough) {
		int before = cover;
		boolean all = look(level, tx, tz, seen, rough);
		cover = before;
		return all;
	}

	/** Level of the nearest bigger tile around the one looked at that is there already. */
	private int cover = NOBODY;
	private static final int NOBODY = 99;
	/** Zoomed in, what is this much coarser is replaced piece by piece, so sizes between it and the wanted one would only be built to be thrown away. */
	private static final int SKIPPED = 2;

	private boolean look(int level, int tx, int tz, boolean seen, boolean rough) {
		if (!relevant(level, tx, tz)) return true;
		if (covered(level, tx, tz)) {
			keep(level, tx, tz);
			return true;
		}
		Tile t = tiles.get(key(level, tx, tz));
		if (t == null) tiles.put(key(level, tx, tz), t = make(level, tx, tz));
		t.replaced = 0;
		int mark = visible.size();
		if (level > 0 && affordable() && tooCoarse(t)) {
			boolean before = more;
			// Something good enough is there already.
			more |= t.ready && !t.draft && !coarse(t, 1);
			boolean all = true, sees = seen && view.onScreen(t.x0, t.z0, t.size), open = rough && !more && !(t.ready && !t.draft && t.step <= SeedTerrain.TREE_STEP);
			boolean between = !t.ready && view.zoom() > 1 && cover - level <= SKIPPED;
			if (t.ready) cover = level;
			for (int c = 0; c < 4; c++) all &= visit(level - 1, tx * 2 + (c & 1), tz * 2 + (c >> 1), sees, open);
			more = before;
			// The coarse version is kept in reserve: should a finer one be missing after a turn, the view falls back by one step only.
			boolean spare = all && !t.ready && sees && !before && view.zoom() > 1;
			if (spare) {
				// Zoomed in, one tile missing at the edge would make all of the picture fall back to the next one there is.
				reserve = true;
				request(t, false, false);
				reserve = false;
			} else if (t.ready || all && !idle) t.usedAt = now;
			// Between a tile that is there and single blocks nothing else is worth the work.
			else if (!before && !between) request(t, seen && !all, rough);
			if (all) return true;
			drop(mark);
			if (!t.ready) return false;
			t.replaced = !before && level >= 2 ? pieces(t) : 0;
			if (!t.empty()) visible.add(t);
			return true;
		} else {
			if (view.zoom() > 1) {
				if (!beside(t)) inPicture++;
				else if (zoom(t) > 1) atEdge++;
			}
			boolean finer = !t.ready && level > 0 && finer(level, tx, tz, 3);
			if (!t.ready || t.draft || t.rushed) seen = seen && view.onScreen(t.x0, t.z0, t.size);
			request(t, seen, rough && !finer);
			// What is out of sight must not hold back the detail next to it.
			if (!t.ready) return finer || !seen;
		}
		if (!t.empty()) visible.add(t);
		return true;
	}

	/** Shows finished finer tiles in place of parts of a coarse one. */
	private int pieces(Tile t) {
		int done = 0;
		for (int p = 0; p < Mesher.PARTS2; p++) {
			int mark = visible.size();
			if (finished(t.level - 2, t.tx * 4 + p % Mesher.PARTS, t.tz * 4 + p / Mesher.PARTS)) done |= 1 << p;
			else drop(mark);
		}
		return done;
	}

	private boolean finished(int level, int tx, int tz) {
		if (!needed(level, tx, tz)) return true;
		Tile t = tiles.get(key(level, tx, tz));
		if (t == null) return false;
		if (level > 0 && tooCoarse(t)) {
			for (int c = 0; c < 4; c++) if (!finished(level - 1, tx * 2 + (c & 1), tz * 2 + (c >> 1))) return false;
			return true;
		}
		if (t.ready && !t.empty()) visible.add(t);
		return t.ready;
	}

	/** Keeps showing the finer tiles of a square the player moves away from until the coarse one is there. */
	private boolean finer(int level, int tx, int tz, int depth) {
		int mark = visible.size();
		for (int c = 0; c < 4; c++) {
			int cx = tx * 2 + (c & 1), cz = tz * 2 + (c >> 1);
			if (!needed(level - 1, cx, cz)) continue;
			Tile t = tiles.get(key(level - 1, cx, cz));
			if (t != null && t.ready) {
				t.usedAt = now;
				if (!t.empty()) visible.add(t);
			} else if (level == 1 || depth == 1 || !finer(level - 1, cx, cz, depth - 1)) {
				drop(mark);
				return false;
			}
		}
		return visible.size() > mark;
	}

	private void drop(int mark) { visible.subList(mark, visible.size()).clear(); }

	/** Detail follows the size on screen: far tiles stay coarse, but what the player zooms in on is refined. */
	private boolean tooCoarse(Tile t) { return coarse(t) || inReach(t); }

	/** Single blocks come in whole squares, or the sizes between would be built at the edge, only to be replaced when it moves on. */
	private static final int SQUARE = 2;

	private boolean inReach(Tile t) { return inReach(t, !Config.INSTANCE.thrifty || view.zoom() <= 1 || zoom(t) > 1 ? reach : Math.min(reach, eye())); }

	private boolean inReach(Tile t, double reach) {
		int up = Math.max(0, SQUARE - t.level);
		return reach > 0 && away(distance(t.level + up, t.tx >> up, t.tz >> up), above(t)) < reach;
	}

	/** For tests: everything is shown in this level. */
	public static int forced = -1;

	/** What is fine goes back to coarse this much later. Just enough that nobody walking around a border sees it change all the time, as from high up it is as much more to draw. */
	private static final double KEEP = 1.06;

	private boolean coarse(Tile t) {
		// On the way only what is fine already stays so.
		double finer = speed > FAST * high() && !t.split ? 1 : Pace.finer;
		// Not before the picture is complete, so that it never delays that.
		boolean clear = reach > 0;
		double zoom = zoom(t);
		if (clear) finer = Math.max(finer, TileData.finer(t.step) / zoom);
		return t.split = forced >= 0 ? t.level > forced : coarse(t, finer * (t.split ? KEEP : 1), zoom, strip(t), clear ? TileData.upright(t.step) : LEAST);
	}

	/** Zoomed in: how many tiles the picture asks for, and how far their detail is held back so that they do not get too many. */
	private int inPicture;
	private double strip = 1;
	/** The same for land beside the picture. It is never finer than usual, and there may be all of the horizon above or below what is in sight. */
	private int atEdge;
	private double edge = 1;
	private double strip(Tile t) { return strip > edge && view.zoom() > 1 && !view.onScreen(t.x0, t.z0, t.size) ? edge : strip; }
	/** Zoomed in, columns get this small on screen if there is not too much land to see, in pixels. */
	private static final double FINEST = 1;
	/** No more detail is to come for this picture than what is asked for already. */
	private boolean sharpest;
	/** Whether the game has room for more land in the picture: far above 60 pictures a second, or all it allows itself. */
	private static boolean quick() {
		var mc = net.minecraft.client.Minecraft.getInstance();
		int limit = mc.getFramerateLimitTracker().getFramerateLimit();
		return mc.getFps() >= Math.min(limit >= 260 ? 1000 : limit * .9, 100) || mc.options.enableVsync().get() && mc.getFps() >= 55;
	}

	/** For tests: how big cells are on screen, in pixels, and the size of blocks, for all tiles in the picture. near: pixels of one block at a distance of one block. */
	public String cells(double near, double y) {
		double worst = 0, sum = 0;
		int n = 0;
		var steps = new java.util.TreeMap<Integer, Integer>();
		for (Tile t : visible) {
			if (beside(t)) continue;
			double d = Math.hypot(distance(t.level, t.tx, t.tz), y), px = t.step == 1 ? 0 : t.step * near / d;
			worst = Math.max(worst, px);
			sum += px;
			n++;
			steps.merge(t.step, 1, Integer::sum);
		}
		return "cells worst %.1f px, mean %.1f px, %s, strip %.2f".formatted(worst, sum / Math.max(1, n), steps, strip);
	}

	/** For tests: all of the picture is as good as it gets. */
	public boolean sharp() { return sharpest && unfinished == 0 && missing == 0; }
	/** For tests: tiles wanted in the picture. */
	public int inPicture() { return inPicture; }
	/** For tests: tiles in the picture whose better version is still being worked out. */
	public int improving() {
		int n = 0;
		for (Tile t : visible) if (t.pending && !beside(t)) n++;
		return n;
	}
	/** The memory ran short during this zoom. */
	private boolean scarce;

	/** A quick zoom leaves work behind for sizes that nobody sees any more. */
	private void skipped() { takeBack(j -> j.tile.usedAt != now); }

	private void takeBack(java.util.function.Predicate<Job> which) {
		for (var r : pool.getQueue()) {
			var j = (Job) r;
			if (j.polish || j.tile == null || !which.test(j) || !pool.getQueue().remove(j)) continue;
			giveBack(j);
		}
	}
	/** For tests. */
	public double strip() { return strip; }

	/** Zoomed in: not on screen, or behind nearer hills. Coarse land cuts off peaks and trees, so they could still show a bit higher up. */
	private boolean beside(Tile t) { return !view.onScreen(t.x0, t.z0, t.size) || t.mesh != null && view.hidden(t.x0, t.z0, t.size, t.mesh.maxY + 16 + Math.min(t.step, 128)); }

	/** What is left of the detail of land seen from the side at worst. */
	private static final double LEAST = .35;

	private boolean coarse(Tile t, double finer) { return coarse(t, finer, LEAST); }

	private boolean coarse(Tile t, double finer, double least) {
		if (forced >= 0) return t.level > forced;
		return coarse(t, finer, zoom(t), strip(t), least);
	}

	/** Zoomed in, so far beside the picture land is ready as well, where 1 is its edge: whoever turns the view a little must not wait for it. */
	private static final double MARGIN = 1.8;

	/** How much bigger a tile appears, or will as soon as the view turns a little. All others stay as they are without zoom. */
	private double zoom(Tile t) {
		double zoom = view.zoom();
		if (zoom <= 1 || !beside(t)) return zoom;
		return !scarce && !tight && strip >= 1 && memory < limit * .8 && !view.onScreen(t.x0, t.z0, t.size) && view.aside(t.x0, t.z0, t.size) < MARGIN ? zoom : 1;
	}

	private boolean coarse(Tile t, double finer, double zoom, double strip, double least) {
		// From high up even the land right below is far away.
		double d = away(distance(t.level, t.tx, t.tz), above(t)), r = Config.INSTANCE.planet();
		var ball = view.inside();
		// Seen from inside a hollow ball the other side is nearer than the way there along the land, and one looks straight at it.
		if (ball != null) {
			d = ball.away(distance(t.level, t.tx, t.tz), farthest(t));
			least = 1;
		}
		// Tiles are flat pieces of the planet, so their corners must not stick out visibly.
		// The rim of the map is cut finer, or the horizon would show the corners of huge tiles.
		if (t.size > range / 8 && farthest(t) > range) return true;
		// Far land is seen from the side, squeezed to a few rows of pixels, and needs less detail.
		double flat = Math.clamp(Math.sqrt(view.rise() / Math.max(1, d) / (.03 * Math.min(zoom, 5))), least, 1);
		// A strong zoom shows a long strip of land with thousands of tiles, where a little less is hard to notice.
		if (zoom > 1) zoom = Math.max(1, Math.pow(zoom, .88) * strip);
		// Going back to coarse a bit later than to fine keeps tiles from jumping to and fro.
		return d < Config.INSTANCE.quality() * Pace.scale * finer * room * zoom * flat * t.size || r != 0 && (double) t.size * t.size / (4 * Math.abs(r)) > (3 + d * .003) / room;
	}

	private static final int BEHIND = 400_000, RESERVE = 300_000;
	/** Set while asking for a tile that only stands in for finer ones. They come after what is seen and before everything else. */
	private boolean reserve;

	private void request(Tile t, boolean seen, boolean rough) {
		t.usedAt = now;
		boolean deeper = below && t.level == 0 && !t.deep && distance(0, t.tx, t.tz) < deepReach, refine = t.ready && (deeper || t.draft && (t.level == 0 || !tooCoarse(t)));
		// Only once everything is there, so that it never delays anything visible.
		// The curvature was changed: what is there stays on screen until its edges fit again.
		boolean reshape = t.ready && (t.planet != Config.INSTANCE.planet() || t.step >= 4 && t.quality != Config.INSTANCE.quality()), polish = !reshape && t.ready && t.rushed && !t.draft && idle;
		if (!t.ready || refine) {
			double d = distance(t.level, t.tx, t.tz);
			nearest = Math.min(nearest, d);
			if (d < nearestSeen && view.onScreen(t.x0, t.z0, t.size)) nearestSeen = d;
		}
		if (more && !t.ready) {
			// Far ahead of somebody in flight it would be out of date before it is seen.
			if (speed > FAST * high() && distance(t.level, t.tx, t.tz) > 512 * high()) return;
			extra++;
		} else {
			if (seen && !t.ready) missing++;
			if (seen && (!t.ready || refine)) unfinished++;
		}
		// What was behind the player a moment ago may be right ahead now.
		if (t.pending && seen && (!t.ready || refine) && t.job != null && t.job.priority > BEHIND && pool.getQueue().remove(t.job)) {
			giveBack(t.job);
		}
		if (!t.pending && (!t.ready || refine && (filled || view.zoom() > 1) || polish || reshape || t.dirty && now - t.builtAt > 3_000_000_000L)) {
			// The few top tiles fill the whole view at once; after that the biggest error on screen goes first,
			// then single trees, and whatever is behind the player last.
			// Among those that only become better the nearest is noticed first, whatever its size.
			double d = distance(t.level, t.tx, t.tz);
			// Zoomed in everything is equally far away. From coarse to fine then, with a lead for the middle of the picture.
			double urge = view.zoom() > 1 && seen && !more ? (refine ? t.level : topLevel - t.level) * 1000 + Math.min(2, view.aside(t.x0, t.z0, t.size)) * 3000 : refine || more ? d : d / t.size * 100;
			int priority = t.level == topLevel ? 0 : reserve ? RESERVE + t.level * 100 : 1 + (int) Math.min(100_000, urge) + (refine || more ? 200_000 : 0) + (polish ? 800_000 : 0) + (seen ? 0 : BEHIND);
			if (polish) {
				// Other trees are noticed more than ground that is a little off.
				if (t.step >= 8) priority -= t.step == 8 ? 200_000 : 150_000;
				if (seen) inSight++;
				// There can be hundreds, but only one at a time gets its turn, so the others need no place in the list.
				unpolished++;
				if (priority < bestPriority) {
					bestPriority = priority;
					best = t;
				}
			} else wanted.add(new Want(t, priority, seen, refine, rough, more));
		}
	}

	private void submit(Tile t, boolean draft, boolean rushed, boolean deep, boolean dirty, int priority, boolean polish, boolean urgent) {
		int e = epoch.get();
		var l = layout;
		var known = t.data.get();
		double planet = Config.INSTANCE.planet();
		float quality = Config.INSTANCE.quality();
		var grown = t.grown;
		t.grown = null;
		Runnable body = () -> {
			if (closed || e != epoch.get()) return;
			// The first picture after entering or teleporting competes with the game on equal terms, everything else gives way to it.
			Thread.currentThread().setPriority(urgent ? Thread.NORM_PRIORITY : Thread.MIN_PRIORITY);
			TileData d = known;
			Sample s = null;
			Mesher.Mesh m = null;
			try {
				// The picture takes only so much at a time, and finished tiles must not fill the computer's memory until then.
				while (waiting.get() > MOST_WAITING && !closed && e == epoch.get()) java.util.concurrent.locks.LockSupport.parkNanos(4_000_000);
				if (d == null) d = (s = sample(t, draft, rushed, deep, polish, l.compact(), grown)).data;
				long clock = System.nanoTime();
				m = Mesher.mesh(d, t.step, planet, l, t.x0, t.z0);
				Cost.MESH.since(clock);
			} catch (Throwable ex) {
				if (!closed) SeedHorizon.LOG.error("LOD tile {} {} level {} failed", t.tx, t.tz, t.level, ex);
			}
			if (m != null) waiting.addAndGet(size(m.opaque) + size(m.water));
			built.add(new Built(t, d, m, e, s == null ? draft : s.draft, s == null ? rushed : s.rushed, deep, planet, quality));
			if (closed) drain();
			if (s != null && s.fresh != null) cache.save(t.level, t.tx, t.tz, s.fresh, s.rushed);
		};
		pool.execute(t.job = new Job(t, priority, order++, polish, dirty, !polish ? body : () -> {
			try {
				body.run();
			} finally {
				polishing.decrementAndGet();
			}
		}));
	}

	private Sample sample(Tile t, boolean draft, boolean rushed, boolean deep, boolean polish, boolean compact, Voxels grown) {
		TileData d;
		byte[] fresh = null;
		long start = System.nanoTime();
		var kept = cache == null || deep ? null : cache.load(t.level, t.tx, t.tz, !draft && !rushed);
		if (kept != null) {
			Cost.LOAD.since(start);
			d = kept.data();
			draft = false;
			rushed = kept.rushed();
		} else if (terrain != null) {
			d = terrain.tile(t.x0, t.z0, t.step, Config.INSTANCE.trees && grown == null, draft, rushed, deep, polish);
			// Once there is nothing else to do it is made again.
			rushed |= d.guessed;
			// From this far nobody sees that they were grown on a quicker ground.
			if (grown != null) terrain.regrow(d, grown, t.x0, t.z0, t.step);
			Cost.level(t.level, draft, System.nanoTime() - start);
			if (cache != null && !draft && !deep) fresh = TileCache.write(d);
		} else {
			d = new TileData();
			d.alone = true;
			for (short[] a : new short[][]{d.ground, d.water}) java.util.Arrays.fill(a, TileData.NONE);
		}
		long clock = System.nanoTime();
		short[] before = d.hollow == null ? null : d.ground.clone();
		if (rivers != null && t.step <= EXPLORED_MAX_STEP) rivers.apply(d, t.x0, t.z0, t.step);
		if (t.step <= EXPLORED_MAX_STEP) explored.apply(d, t.x0, t.z0, t.step);
		// Where the player has seen other ground than the seed gives, the caves below are no longer known.
		if (before != null) for (int i = 0; i < before.length; i++) if (before[i] != d.ground[i]) d.hollow[i] = deep ? below(d.hollow[i], Math.min(before[i], d.ground[i]) - UNTOUCHED) : null;
		d.shade(t.step);
		if (terrain != null) {
			d.sea = terrain.sea();
			d.solid = !terrain.holes();
		}
		d.woods(t.step);
		// The colour of water comes from its true depth, so before that is rounded.
		if (compact && t.step >= SOLID_WATER) d.solidWater();
		d.terraces(TileData.terrace(t.step), t.step);
		Cost.EXPLORED.since(clock);
		return new Sample(d, draft, rushed, fresh);
	}

	/** A changed surface says nothing about what lies this many blocks deeper. */
	private static final int UNTOUCHED = 8;

	/** The open blocks of a column that lie below a height, or null if there are none. */
	private static int[] below(int[] column, int y) {
		int n = 0;
		while (column != null && n < column.length && Caves.y(column[n]) < y) n++;
		return n == 0 ? null : n == column.length ? column : java.util.Arrays.copyOf(column, n);
	}

	/** Bytes of distant land on the graphics card, in all dimensions. */
	public static long memory;
	/** Above this, what is not in use goes at once instead of being kept for a while. */
	private static final long PLENTY = 1_500_000_000;
	/** For tests: pretends that the card has only so much. */
	private static final long CARD = Long.getLong("lodtest.memory", Long.MAX_VALUE);
	private long limit = PLENTY, waitUntil;
	/** Factor on the detail while the graphics card is full. */
	private double room = 1;

	private static int size(java.nio.ByteBuffer b) { return b == null ? 0 : b.remaining(); }

	private Slab.Span buffer(Tile t, boolean water, java.nio.ByteBuffer data) {
		if (data == null) return null;
		if (memory + data.remaining() > CARD) throw new IllegalStateException("test: full");
		var b = layout.shared() ? Slab.put(data, water, layout.face(), t.x0, t.mesh.base, t.z0, (t.step > Mesher.BLOCK_UNITS ? t.step : 1) | (TileData.blocks(t.step) ? t.level << 24 : 0))
			: new Slab.Span(RenderSystem.getDevice().createBuffer(() -> water ? "SeedHorizon water" : "SeedHorizon terrain", GpuBuffer.USAGE_VERTEX, data), null, 0, 0);
		t.bytes += b.bytes();
		memory += b.bytes();
		return b;
	}

	/** For tests: what the choice of tiles is waiting for. */
	public String state() { return "reach %.0f of %.0f, extra %d, unfinished %d, wanted %d, queue %d, %d of %d MB, %d tiles, idle %s".formatted(reach, fullReach(), extra, unfinished, wanted.size(), pool.getQueue().size(), memory >> 20, limit >> 20, tiles.size(), idle); }

	/** Returns whether any tile changed. */
	private boolean upload() {
		if (now < waitUntil) return true;
		boolean news = false;
		// New buffers take the driver a while. Only when something is missing altogether it may be felt.
		long budget = (long) (Config.INSTANCE.upload > 0 ? Config.INSTANCE.upload : USUAL_UPLOAD) << 20, until = System.nanoTime() + (filled ? 2_500_000 : 12_000_000);
		Built b;
		while (budget > 0 && System.nanoTime() < until && (b = built.poll()) != null) {
			Tile t = b.tile;
			taken(b);
			news = true;
			if (b.epoch != epoch.get()) {
				if (b.mesh != null) b.mesh.free();
				continue;
			}
			t.pending = false;
			// It holds everything it was made from.
			t.job = null;
			t.ready = true;
			t.draft = b.draft;
			t.rushed = b.rushed;
			t.deep = b.deep;
			t.planet = b.planet;
			t.quality = b.quality;
			t.builtAt = System.nanoTime();
			// Hardly any tile is ever built from the same data again. If it is, reading them once more is quick. Trees of rushed tiles are taken over by the better ones.
			t.data = b.data == null || cache != null && !(b.rushed && t.step == 4) ? NOTHING : new SoftReference<>(b.data);
			if (t.shown != 0 && t.opaque != null && b.mesh != null && !opening && ghosts.size() < MOST_GHOSTS) {
				// A better version of the same tile: the old one stays until the new one has appeared.
				var old = new Tile(t.level, t.tx, t.tz);
				old.opaque = t.opaque;
				old.water = t.water;
				old.mesh = t.mesh;
				old.bytes = t.bytes;
				t.opaque = t.water = null;
				t.bytes = 0;
				ghosts.add(new Ghost(old, t.shown, now, true));
				t.fadeParts = t.shown;
				t.fadeAt = now;
			}
			t.freeGpu();
			t.mesh = b.mesh;
			if (t.at < visible.size() && visible.get(t.at) == t) version++;
			if (b.mesh == null) continue;
			// Nothing seen there yet, on a server: finer tiles may still hold land. With a height of its own it would seem endlessly far away.
			t.top = b.mesh.maxY == Integer.MIN_VALUE ? UNKNOWN : b.mesh.maxY;
			outline(t);
			long clock = System.nanoTime();
			budget -= size(b.mesh.opaque) + size(b.mesh.water);
			try {
				t.opaque = buffer(t, false, b.mesh.opaque);
				t.water = buffer(t, true, b.mesh.water);
			} catch (RuntimeException full) {
				// The graphics card has no room left. Better a little less detail than a crash.
				t.freeGpu();
				t.ready = false;
				t.mesh = null;
				limit = Math.max(100_000_000, (long) (memory * .7));
				room = Math.max(.05, room * .7);
				// Until the card has really let go of it.
				waitUntil = now + 300_000_000L;
				version++;
				// The finest go first: under each of them there is a coarser one in reserve.
				var fine = new ArrayList<>(tiles.values());
				fine.removeIf(f -> f.bytes == 0 || f.pending);
				fine.sort(java.util.Comparator.comparingInt((Tile f) -> f.level).thenComparingLong(f -> f.usedAt));
				for (Tile f : fine) {
					if (memory <= limit) break;
					f.freeGpu();
					f.ready = false;
					f.mesh = null;
				}
				if (room == 1) SeedHorizon.LOG.warn("Graphics memory is full with {} MB of distant land. Less detail until the world is opened again.", memory >> 20, full);
				evict();
				budget = 0;
			}
			b.mesh.free();
			Cost.UPLOAD.since(clock);
		}
		return news;
	}

	/** Every step of a zoom leaves the tiles of the last one behind. */
	private boolean zoomedFull() { return view != null && view.zoom() > 1 && memory > 4_000_000_000L; }

	private void evict() {
		long keep = memory > limit || tight || overFor > 0 ? 500_000_000L : zoomedFull() ? 2_000_000_000L : 20_000_000_000L;
		for (Iterator<Tile> it = tiles.values().iterator(); it.hasNext(); ) {
			Tile t = it.next();
			if (!t.pending && now - t.usedAt > keep) {
				t.freeGpu();
				it.remove();
			}
		}
	}

	/** Marks tiles showing this chunk for a refresh. */
	public void chunkChanged(int cx, int cz) {
		for (int level = 0; 1 << level <= EXPLORED_MAX_STEP; level++) {
			Tile t = tiles.get(key(level, Math.floorDiv(cx * 16, N << level), Math.floorDiv(cz * 16, N << level)));
			if (t != null) t.dirty = true;
			still = false;
		}
	}

	/** Tiles that show a stream found just now are made anew. */
	private void rivers() {
		rivers.at(camX, camZ, idle && unfinished == 0 && missing == 0);
		for (Long k; (k = rivers.next()) != null; ) chunkChanged((int) (k >> 32), (int) (long) k);
		if (streams == Config.INSTANCE.streams) return;
		streams = Config.INSTANCE.streams;
		still = false;
		for (Tile t : tiles.values()) if (t.step <= EXPLORED_MAX_STEP) t.dirty = true;
	}

	/** For tests. */
	public String streams() { return rivers == null ? "none" : rivers.state(); }

	private void drain() {
		Built b;
		while ((b = built.poll()) != null) if (b.mesh != null) {
			taken(b);
			b.mesh.free();
		}
	}

	/** Before the game ends: whoever still writes to memory outside of Java then would do so while it is taken down. */
	void settle() {
		try {
			pool.awaitTermination(1, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		drain();
	}

	@Override public void close() {
		closed = true;
		// Never interrupt them: whoever is just reading a house from the game's file would close that file for the whole game.
		pool.getQueue().clear();
		pool.shutdown();
		if (rivers != null) rivers.close();
		if (cache != null) cache.close();
		drain();
		dropGhosts(true);
		before.clear();
		for (Tile t : tiles.values()) t.freeGpu();
		tiles.clear();
		visible.clear();
	}
}
