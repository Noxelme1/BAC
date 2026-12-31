package dev.seedhorizon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

public final class Config {
	public enum Smoothing { OFF, FAST, NICE, TEMPORAL, SHADED;
		/** Mixes the last pictures. SHADED: with soft shadows. */
		public boolean overTime() { return this == TEMPORAL || this == SHADED; }
	}
	public enum Fog { FADE, FOG_AND_FADE, FOG, OFF }
	public enum Curvature {
		/** The three in the middle are from before there was a slider. */
		OFF(0), SUBTLE(1_000_000), NATURAL(300_000), STRONG(60_000),
		/** The radius from the slider. */
		@SerializedName(value = "OWN", alternate = "TINY_PLANET") OWN(-1);
		private final double radius;
		Curvature(double r) { radius = r; }
	}

	public static final int BORDER = 1_875_000;
	/** As far beyond it as numbers go. The game makes no chunks there, but its seed says what they would be like. */
	public static final int FARTHEST = 16 << 20;

	public boolean enabled = true;
	/** Always start Minecraft with its Vulkan renderer. */
	public boolean forceVulkan = DXGI;
	/** With Vulkan on Windows: hand the pictures to the screen by DirectX. */
	public boolean directPresent = true;
	/** Whether this version of the game knows how to do that, 26.4 and later. Without it Vulkan is slower than OpenGL. */
	private static final boolean DXGI = java.util.Arrays.stream(net.minecraft.client.Options.class.getMethods()).anyMatch(m -> m.getName().equals("preferDXGIPresent"));
	public static final boolean DIRECT = DXGI && net.minecraft.util.Util.getPlatform() == net.minecraft.util.Util.OS.WINDOWS;
	/** LOD view distance in chunks. */
	public int distance = 1024;
	/** How large a column of the distant land may be on screen, in pixels. */
	public float pixels = 6;
	/** The same up to 0.6.5: a tile is split while the camera is closer than this many times its size. */
	private Float quality;
	/** Which changes of the defaults these settings have been through. 1: OpenGL up to 26.3. 2: no caves. */
	private int changes;
	/** Vulkan was only on because it used to be the default: the game is to forget it, too. */
	public transient boolean leaveVulkan;
	/** Chunks up to which the distance is shown block by block, like the real thing. */
	public int sharp = Integer.getInteger("lodtest.sharp", 64);
	/** Far cells look like single blocks as big as they are, instead of ground with many small ones. */
	public boolean blocks = System.getProperty("lodtest.noblocks") == null;
	/** No detail that is too small on screen to be made out. Zooming in still brings it. */
	public boolean thrifty = System.getProperty("lodtest.wasteful") == null;
	/** Whoever stands still gets finer and finer land, as long as the frame rate stays above what the screen can show. */
	public boolean refine = System.getProperty("lodtest.norefine") == null;
	/** Smooth the stairs along edges. */
	public Smoothing smooth = Smoothing.OFF;
	/** Lower the detail by itself when the game gets slow. */
	public boolean auto = true;
	public Curvature curvature = Curvature.OWN;
	/** The largest is the earth, with one block to the metre. */
	public static final int MIN_RADIUS = 1000, MAX_RADIUS = 6_371_000;
	/** For Curvature.OWN, in blocks. Less than 0: the land bends up instead of down. */
	public int radius = 300_000;
	public Fog fog = Fog.FOG;
	public boolean trees = true;
	/** Show villages, temples, wrecks and the like where the seed puts them. */
	public boolean structures = System.getProperty("lodtest.nohouses") == null;
	/** Show grass and flowers as far as they can be made out. */
	public boolean plants = System.getProperty("lodtest.noplants") == null;
	/** Show kelp, corals, sea ice and icebergs. */
	public boolean waterFeatures = true;
	/** Show the streams a mod adds, which are looked for in the background. */
	public boolean streams = true;
	/** Open holes between leaves nearby, if the game does the same with its own. */
	public boolean leaves = System.getProperty("lodtest.fullleaves") == null;
	/** Which faces between the leaves of real trees are left out. */
	public Foliage.Way foliage = Foliage.Way.HIDDEN;
	/** Soft shadows where blocks meet, as far as the land is shown block by block. */
	public boolean shade = true;
	/** The distance dissolves where real chunks take its place, instead of vanishing at once. */
	public boolean borderFade = true;
	/** Numbers about the distance in the corner of the screen. */
	public boolean overlay;
	/** Show caves and the openings of caves and ravines in the distance. Only for those who turn it on. */
	public boolean caves = Boolean.getBoolean("lodtest.caves");
	/** Own worlds: let the game grow every tree independently of the order in which chunks load, so that the distance shows the real ones. */
	public boolean fixedTrees = System.getProperty("lodtest.vanillatrees") == null;
	/** Own worlds: see and walk through nether portals. */
	public boolean portals = true;
	/** Draw the world behind a portal with the shader pack in use, too. */
	public boolean portalShaders = true;
	public boolean saveExplored = true;
	/** Show nothing but the chunks the player has seen. */
	public boolean visitedOnly;
	/** Work out the seed on servers, so that the distance can be shown there as well. */
	public boolean findSeed = true;
	/** 0: as many as suit the processor. */
	public int threads;
	/** The most the distance may take of the memory on the graphics card and of the way there in one frame, in MB. 0: as it comes. */
	public int memory, upload;
	public static final int MOST_MEMORY = 8192, MOST_UPLOAD = 128;

	public int workers() { return threads > 0 ? threads : usualThreads(); }

	/** Small processors need their few cores for the game itself. */
	public static int usualThreads() {
		int n = Runtime.getRuntime().availableProcessors();
		return n <= 4 ? Math.max(1, n / 2) : n * 3 / 4;
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("seedhorizon.json");
	public static Config INSTANCE = load();

	private static Config load() {
		Config c = null;
		try {
			if (Files.exists(FILE)) c = GSON.fromJson(Files.readString(FILE), Config.class);
		} catch (Exception e) {
			SeedHorizon.LOG.warn("Unreadable config, using defaults", e);
		}
		if (c == null) c = new Config();
		if (c.changes < 1) {
			c.changes = 1;
			if (!DXGI && c.forceVulkan) {
				c.forceVulkan = false;
				c.leaveVulkan = true;
			}
		}
		if (c.changes < 2) {
			c.changes = 2;
			c.caves = Boolean.getBoolean("lodtest.caves");
		}
		if (c.curvature == null) c.curvature = Curvature.OWN;
		if (c.curvature.radius > 0) c.bend((int) c.curvature.radius);
		if (c.fog == null) c.fog = Fog.FOG;
		if (c.smooth == null) c.smooth = Smoothing.OFF;
		c.distance = Math.clamp(c.distance, 32, FARTHEST);
		// What it came to on a screen with 1440 rows.
		if (c.quality != null) c.pixels = SettingsScreen.PIXELS.get(SettingsScreen.nearest(SettingsScreen.PIXELS, 16 / Math.max(1f, c.quality)));
		c.quality = null;
		c.pixels = Math.clamp(c.pixels, 1f, 16f);
		c.sharp = Math.clamp(c.sharp, 0, 128);
		c.radius = limited(c.radius);
		c.memory = Math.clamp(c.memory, 0, MOST_MEMORY);
		c.upload = Math.clamp(c.upload, 0, MOST_UPLOAD);
		c.threads = Math.clamp(c.threads, 0, Runtime.getRuntime().availableProcessors());
		return c;
	}

	private static int limited(int radius) { return radius < 0 ? Math.clamp(radius, -MAX_RADIUS, -MIN_RADIUS) : Math.clamp(radius, MIN_RADIUS, MAX_RADIUS); }

	/** Radius of the planet in blocks; 0 means flat, less than 0 that one is inside of it. */
	public double planet() { return curvature == Curvature.OWN ? radius : curvature.radius; }

	/** 0: flat. */
	public void bend(int radius) {
		curvature = radius == 0 ? Curvature.OFF : Curvature.OWN;
		if (radius != 0) this.radius = limited(radius);
	}

	/**
	 * A tile is split while the camera is closer than this many times its size. With the usual field of view, that makes
	 * columns as large as the setting says. The height goes in steps, or resizing the window would rebuild the land.
	 */
	public float quality() {
		int rows = net.minecraft.client.Minecraft.getInstance().getWindow().getHeight();
		return Math.max(2, Math.round(rows / 360f)) * 360 / (2 * .7002f * 64 * pixels);
	}

	/** For the problem report. */
	String text() { return GSON.toJson(this); }

	public void save() {
		try {
			Files.writeString(FILE, GSON.toJson(this));
		} catch (Exception e) {
			SeedHorizon.LOG.warn("Could not save config", e);
		}
	}
}
