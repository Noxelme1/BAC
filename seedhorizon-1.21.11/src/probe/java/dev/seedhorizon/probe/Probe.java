package dev.seedhorizon.probe;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.Zoom;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import dev.seedhorizon.Guess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** Opens a new world, looks at some places and takes pictures. probe.spots: x,y,z,yaw,pitch;... */
public class Probe implements ClientModInitializer {
	private static final long SEED = Long.getLong("probe.seed", 123);
	private static final String[] SPOTS = System.getProperty("probe.spots", "0,150,0,0,20;0,400,0,90,30").split(";");
	private static final int WAIT = Integer.getInteger("probe.wait", 40);
	private int spot = -1, ticks;
	private boolean asked, gone, options;
	private long since;

	@Override public void onInitializeClient() { ClientTickEvents.END_CLIENT_TICK.register(this::tick); }

	static void say(String s) { System.out.println("PROBE " + s); }

	private void tick(Minecraft mc) {
		if (!options) {
			options = true;
			int[] x = new int[1], y = new int[1];
			long w = mc.getWindow().handle();
			org.lwjgl.glfw.GLFW.glfwGetWindowPos(w, x, y);
			say("window at " + x[0] + "," + y[0] + " " + mc.getWindow().getScreenWidth() + "x" + mc.getWindow().getScreenHeight() + " maximized " + org.lwjgl.glfw.GLFW.glfwGetWindowAttrib(w, org.lwjgl.glfw.GLFW.GLFW_MAXIMIZED));
			if (!Boolean.getBoolean("probe.big")) {
				org.lwjgl.glfw.GLFW.glfwRestoreWindow(w);
				org.lwjgl.glfw.GLFW.glfwSetWindowPos(w, 2660, 100);
				org.lwjgl.glfw.GLFW.glfwSetWindowSize(w, Integer.getInteger("probe.w", 1600), Integer.getInteger("probe.h", 900));
			}
			mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
			mc.options.framerateLimit().set(Integer.getInteger("probe.cap", 30));
			mc.options.renderDistance().set(Integer.getInteger("probe.rd", 8));
			mc.options.simulationDistance().set(5);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.enableVsync().set(false);
			mc.options.pauseOnLostFocus = false;
			mc.options.onboardAccessibility = false;
			mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
			if (Boolean.getBoolean("probe.caves")) Config.INSTANCE.caves = true;
			Config.INSTANCE.distance = Integer.getInteger("probe.distance", 512);
			Config.INSTANCE.overlay = Boolean.getBoolean("probe.overlay");
			if (Boolean.getBoolean("probe.flat")) Config.INSTANCE.curvature = Config.Curvature.OFF;
			if (System.getProperty("probe.far") != null) { Config.INSTANCE.distance = Config.BORDER; Config.INSTANCE.curvature = Config.Curvature.OFF; }
			if (System.getProperty("probe.bend") != null) Config.INSTANCE.bend(Integer.getInteger("probe.bend"));
			if (System.getProperty("probe.fov") != null) mc.options.fov().set(Integer.getInteger("probe.fov"));
		}
		if (Boolean.getBoolean("probe.remote")) {
			SeedHorizon.pretendRemote = true;
			Config.INSTANCE.findSeed = false;
		}
		if (Boolean.getBoolean("probe.crack")) {
			SeedHorizon.pretendRemote = true;
			if (mc.level != null && !gone && mc.player != null && mc.screen == null || Journey.running) {
				gone = true;
				Journey.tick(mc, SEED);
				return;
			}
		}
		if (mc.level == null) {
			if (!asked && mc.getOverlay() == null) {
				if (!(mc.screen instanceof TitleScreen)) mc.setScreen(new TitleScreen());
				else if (++ticks > 40 && (!Boolean.getBoolean("probe.guess") || Guess.ready())) {
					asked = true;
					String name = "probe" + System.currentTimeMillis();
					say("opening a world");
					mc.createWorldOpenFlows().createFreshLevel(name, new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()), WorldDataConfiguration.DEFAULT),
						new WorldOptions(SEED, true, false), WorldPresets::createNormalWorldDimensions, mc.screen);
				}
			}
			return;
		}
		if (menus >= 0) {
			menu(mc);
			return;
		}
		if (mc.player == null || gone) return;
		if (spot < 0) {
			if (mc.screen != null) {
				// A mod's greeting, say.
				if (++ticks % 200 == 0) {
					say("closing " + mc.screen.getClass().getName());
					mc.setScreen(null);
				}
				return;
			}
			ticks = 0;
			String check = System.getProperty("probe.check", "");
			if (!check.isEmpty()) {
				gone = true;
				var server = mc.getSingleplayerServer();
				Thread t = new Thread(() -> {
					for (String c : check.split(",")) try {
						if (c.equals("trees")) Check.trees(server.overworld());
						else if (c.equals("chunks")) Chunks.run(server.overworld());
						else if (c.equals("starts")) Check.villages(server.overworld());
						else Check.compare(server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.Identifier.parse(c))));
					} catch (Throwable e) {
						say(c + " failed: " + e);
						e.printStackTrace();
					}
					say("done");
					mc.execute(mc::stop);
				}, "comparison");
				t.setDaemon(true);
				t.start();
				return;
			}
			next(mc);
			return;
		}
		if (Speed.on) return;
		if (Speed.done) {
			Speed.done = false;
			next(mc);
			return;
		}
		// From the very moment of arriving.
		if (Boolean.getBoolean("probe.arrive") && ticks == 0) {
			ticks++;
			Speed.start(mc, SPOTS[spot]);
			return;
		}
		if (hole) {
			if (hole = Hole.tick(mc)) return;
			next(mc);
			return;
		}
		if (ab >= 0) {
			ab(mc);
			return;
		}
		if (Boolean.getBoolean("probe.self")) {
			self(mc);
			return;
		}
		ticks++;
		if (ticks % 200 == 0 && mc.level != null) say("dark after " + ticks / 20 + " s: " + open(mc.player.blockPosition()) + " of 49 open; " + why(mc));
		if (ticks % 200 == 0) say(SeedHorizon.lods() == null ? "no lods" : (System.currentTimeMillis() - since) / 1000 + " s " + SeedHorizon.lods().waiting());
		var lods = SeedHorizon.lods();
		boolean done = lods != null && ticks > (spot == 0 && System.getProperty("probe.run") != null ? 260 : 100) && lods.missing == 0 && lods.unfinished == 0;
		// Things to look at, set up while the first spot is there.
		if (spot == 0 && ticks == 110 && System.getProperty("probe.run") != null) {
			var server = mc.getSingleplayerServer();
			for (String c : System.getProperty("probe.run").split(";")) server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), c));
		}
		// Land kept by another mod.
		if (spot == 0 && ticks == 80 && System.getProperty("probe.import") != null) dev.seedhorizon.Import.start(System.getProperty("probe.import"));
		if (dev.seedhorizon.Import.running()) return;
		if (!done && ticks < WAIT * 20) return;
		if (done && ticks < Integer.getInteger("probe.least", 200)) return;
		say("spot " + SPOTS[spot] + ": " + SeedHorizon.status() + ", " + mc.getFps() + " fps, filled after " + SeedHorizon.filledAfter + " s, ready after " + SeedHorizon.readyAfter + " s, chunks " + mc.level.getChunkSource().getLoadedChunksCount());
		if (lods != null) say(lods.shown());
		try {
			var map = Class.forName("dev.seedhorizon.LodRenderer").getDeclaredMethod("map");
			map.setAccessible(true);
			for (String line : ((String) map.invoke(null)).split("\n")) say("map " + line);
		} catch (ReflectiveOperationException e) {
			say("map " + e);
		}
		if (SPOTS[spot].split(",").length > 5) say("dark " + SPOTS[spot] + " at height " + (int) mc.player.getY() + ": " + open(mc.player.blockPosition()) + " of 49 chunks around show distant land");
		if (Boolean.getBoolean("probe.guess")) Guess.compare(mc.getSingleplayerServer().overworld());
		if (Boolean.getBoolean("probe.remote")) inside(lods);
		say("fog " + dev.seedhorizon.gl.Painter.fogText + " in " + mc.level.getBiome(mc.player.blockPosition()).unwrapKey().orElseThrow());
		Screenshot.grab(mc.gameDirectory, "probe-" + spot + ".png", mc.getMainRenderTarget(), 1, c -> {});
		if (Boolean.getBoolean("probe.foliage")) {
			say("foliage " + Config.INSTANCE.foliage + ": asked " + dev.seedhorizon.Foliage.ASKED.sumThenReset() + ", left out " + dev.seedhorizon.Foliage.LEFT.sumThenReset());
			dev.seedhorizon.Foliage.counting = true;
			Config.INSTANCE.foliage = dev.seedhorizon.Foliage.Way.values()[new int[]{0, 2, 1}[spot % 3]];
			SeedHorizon.settingsChanged();
		}
		if (Boolean.getBoolean("probe.ab")) {
			ab = 0;
			return;
		}
		if (SPOTS[spot].endsWith(",dig")) {
			hole = true;
			return;
		}
		if (Speed.wanted()) Speed.start(mc, SPOTS[spot]);
		else next(mc);
	}

	/** What the tiles are like, by step. */
	private static void inside(Object lods) {
		try {
			var f = lods.getClass().getDeclaredField("tiles");
			f.setAccessible(true);
			var out = new java.util.TreeMap<Integer, int[]>();
			for (Object t : ((java.util.Map<?, ?>) f.get(lods)).values()) {
				int[] n = out.computeIfAbsent((Integer) get(t, "step"), k -> new int[6]);
				n[0]++;
				if ((Boolean) get(t, "ready")) n[1]++;
				if ((Boolean) get(t, "pending")) n[2]++;
				if ((Boolean) get(t, "dirty")) n[3]++;
				if (get(t, "opaque") != null) n[4]++;
				if (get(t, "mesh") != null) n[5]++;
			}
			out.forEach((k, n) -> say("inside step " + k + ": " + n[0] + " tiles, ready " + n[1] + " pending " + n[2] + " dirty " + n[3] + " with land " + n[4] + " mesh " + n[5]));
			var seen = (java.util.List<?>) get(lods, "visible");
			say("inside visible " + seen.size());
			for (Object t : ((java.util.Map<?, ?>) f.get(lods)).values()) if (get(t, "opaque") != null) say("inside land: step " + get(t, "step") + " at " + get(t, "x0") + " " + get(t, "z0") + ", visible " + seen.contains(t) + ", asked for " + ((Long) get(lods, "now") - (Long) get(t, "usedAt")) / 1000000 + " ms ago, split " + get(t, "split") + ", replaced " + get(t, "replaced") + " shown " + get(t, "shown"));
			for (String k : new String[]{"range", "reach", "topLevel", "picks", "missing", "unfinished", "extra", "opening", "idle", "still"}) say("inside " + k + " " + get(lods, k));
		} catch (ReflectiveOperationException e) {
			say("inside " + e);
		}
	}

	private static Object get(Object o, String name) throws ReflectiveOperationException {
		var f = o.getClass().getDeclaredField(name);
		f.setAccessible(true);
		return f.get(o);
	}

	private int menus = -1;

	/** Our own menu, then the one for graphics, which is Sodium's when it is there. */
	private void menu(Minecraft mc) {
		int n = menus++;
		mc.options.hideGui = false;
		if (n == 0) mc.setScreen(new dev.seedhorizon.SettingsScreen(null));
		if (n == 60) try {
			var c = Class.forName("net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen");
			mc.setScreen((net.minecraft.client.gui.screens.Screen) c.getMethod("createScreen", net.minecraft.client.gui.screens.Screen.class).invoke(null, (Object) null));
		} catch (ReflectiveOperationException e) {
			mc.setScreen(new net.minecraft.client.gui.screens.options.VideoSettingsScreen(null, mc, mc.options));
		}
		if (n == 40 || n == 100) Screenshot.grab(mc.gameDirectory, "menu-" + n / 60 + ".png", mc.getMainRenderTarget(), 1, c -> {});
		if (n == 100) say("screen " + mc.screen.getClass().getName());
		if (n == 120) {
			say("done");
			mc.stop();
		}
	}

	private int flown, missed, shots;

	/** Seen from behind and faster than the chunks: the player has to be there above the distant land as well. */
	private void self(Minecraft mc) {
		mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		mc.player.getAbilities().flying = true;
		if (++flown < 200) return;
		mc.player.setPos(mc.player.getX() - 28, 170, mc.player.getZ() + 28);
		boolean there = mc.level.getChunkSource().getChunk(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) != null;
		missed = there ? 0 : missed + 1;
		// The picture is the one of the tick before.
		if (missed > 2 && flown > 260 + shots * 60) Screenshot.grab(mc.gameDirectory, "probe-self-" + shots++ + ".png", mc.getMainRenderTarget(), 1, c -> {});
		if (shots < 2 && flown < 600) return;
		say("self: " + shots + " pictures before the chunk was there");
		next(mc);
	}

	private boolean hole;
	private int ab = -1;
	private long fps;

	/** The same picture in turn with and without early sorting of hidden pixels, 12 s each. */
	private void ab(Minecraft mc) {
		int part = ab / 240, t = ab++ % 240;
		mc.player.getAbilities().flying = true;
		if (part == 8) {
			ab = -1;
			next(mc);
			return;
		}
		if (t == 0) try {
			System.setProperty("probe.late", String.valueOf(part % 2 == 0));
			Class.forName("net.irisshaders.iris.Iris").getMethod("reload").invoke(null);
			fps = 0;
		} catch (ReflectiveOperationException e) {
			say("ab " + e);
		}
		if (t >= 80 && t % 20 == 0) fps += mc.getFps();
		if (t == 239) say("ab " + SPOTS[spot] + (part % 2 == 0 ? " late " : " early ") + fps / 8 + " fps, " + SeedHorizon.status());
	}

	private void next(Minecraft mc) {
		ticks = 0;
		since = System.currentTimeMillis();
		if (++spot >= SPOTS.length) {
			gone = true;
			if (Boolean.getBoolean("probe.menus")) menus = 0;
			else {
				say("done");
				mc.stop();
			}
			return;
		}
		var p = SPOTS[spot].split(",");
		// "high" is above the highest land around, "room" in the middle of the nearest trial chambers; x and z are added to it.
		boolean named = p.length > 5 && !p[5].matches("\\d+");
		var at = named ? place(mc, p[5]) : net.minecraft.core.BlockPos.ZERO;
		double x = Double.parseDouble(p[0]) + at.getX(), y = Double.parseDouble(p[1]) + at.getY(), z = Double.parseDouble(p[2]) + at.getZ();
		float yaw = Float.parseFloat(p[3]), pitch = Float.parseFloat(p[4]);
		int clicks = p.length > 5 && !named ? Integer.parseInt(p[5]) : 0;
		Zoom.key().setDown(clicks != 0);
		if (clicks != 0) Zoom.wheel(clicks);
		var server = mc.getSingleplayerServer();
		var level = p.length > 6 ? server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.Identifier.parse(p[6]))) : server.overworld();
		var id = mc.player.getUUID();
		mc.options.hideGui = true;
		mc.player.getAbilities().flying = true;
		server.execute(() -> {
			server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
			server.overworld().setDayTime(6000);
			var s = server.getPlayerList().getPlayer(id);
			s.getAbilities().flying = true;
			s.onUpdateAbilities();
			if (named) {
				s.setGameMode(GameType.SPECTATOR);
				s.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, -1));
			}
			s.teleportTo(level, x, y, z, java.util.Set.of(), yaw, pitch, false);
		});
	}

	private final java.util.Map<String, net.minecraft.core.BlockPos> places = new java.util.HashMap<>();

	private net.minecraft.core.BlockPos place(Minecraft mc, String what) {
		return places.computeIfAbsent(what, k -> {
			var server = mc.getSingleplayerServer();
			return server.submit(() -> {
				var l = server.overworld();
				if (k.equals("high")) {
					var t = new dev.seedhorizon.SeedTerrain(l);
					var best = net.minecraft.core.BlockPos.ZERO;
					for (int x = -3000; x < 3000; x += 100) for (int z = -3000; z < 3000; z += 100) {
						int y = t.shownGround(x, z);
						if (y > best.getY() && y < 120) best = new net.minecraft.core.BlockPos(x, y, z);
					}
					return best;
				}
				for (var h : l.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).listElements().toList()) if (h.key().toString().contains("trial_chambers")) {
					var c = l.getChunkSource().getGenerator().findNearestMapStructure(l, net.minecraft.core.HolderSet.direct(h), new net.minecraft.core.BlockPos(5000, 0, 5000), 60, false).getFirst();
					return l.getChunk(c.getX() >> 4, c.getZ() >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS).getStartForStructure(h.value()).getBoundingBox().getCenter();
				}
				throw new IllegalStateException("no trial chambers");
			}).join();
		});
	}

	private static int open(net.minecraft.core.BlockPos at) {
		try {
			var m = dev.seedhorizon.LodRenderer.class.getDeclaredMethod("covered", int.class, int.class, int.class, boolean.class);
			m.setAccessible(true);
			int n = 0;
			for (int z = -3; z <= 3; z++) for (int x = -3; x <= 3; x++) if (!(boolean) m.invoke(null, (at.getX() >> 4) + x, (at.getZ() >> 4) + z, 1, true)) n++;
			return n;
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	/** Which of the questions about the nearest chunks are answered with no. */
	private static String why(Minecraft mc) {
		try {
			var c = dev.seedhorizon.LodRenderer.class;
			var cam = mc.gameRenderer.getMainCamera().position();
			int rd = mc.options.getEffectiveRenderDistance(), loaded = 0, whole = 0, drawn = 0, ground = 0;
			var complete = c.getDeclaredMethod("complete", net.minecraft.client.multiplayer.ClientLevel.class, int.class, int.class, net.minecraft.world.phys.Vec3.class, int.class);
			var covered = c.getDeclaredMethod("covered", int.class, int.class, int.class, boolean.class);
			var reaches = c.getDeclaredMethod("reaches", net.minecraft.client.multiplayer.ClientLevel.class, int.class, int.class, net.minecraft.world.phys.Vec3.class, int.class);
			complete.setAccessible(true);
			covered.setAccessible(true);
			reaches.setAccessible(true);
			for (int z = -3; z <= 3; z++) for (int x = -3; x <= 3; x++) {
				int cx = (mc.player.getBlockX() >> 4) + x, cz = (mc.player.getBlockZ() >> 4) + z;
				if (mc.level.getChunkSource().getChunkNow(cx, cz) != null) loaded++;
				if ((boolean) complete.invoke(null, mc.level, cx, cz, cam, rd)) whole++;
				if ((boolean) covered.invoke(null, cx, cz, 1, false)) drawn++;
				if ((boolean) reaches.invoke(null, mc.level, cx, cz, cam, rd)) ground++;
			}
			return "loaded " + loaded + ", complete " + whole + ", drawn " + drawn + ", ground " + ground;
		} catch (ReflectiveOperationException e) {
			return e.toString();
		}
	}
}
