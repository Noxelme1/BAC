package dev.seedhorizon.probe;

import dev.seedhorizon.Config;
import dev.seedhorizon.LodRenderer;
import dev.seedhorizon.SeedHorizon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Opens a new world, looks at some places and takes pictures. probe.spots: x,y,z,yaw,pitch;... */
@Mod(value = "seedhorizon_probe", dist = Dist.CLIENT)
public class Probe {
	private static final long SEED = Long.getLong("probe.seed", 123);
	private static final String[] SPOTS = System.getProperty("probe.spots", "0,150,0,0,20;0,400,0,90,30").split(";");
	private static final int WAIT = Integer.getInteger("probe.wait", 40);
	private int spot = -1, ticks;
	private boolean asked, gone, options;
	private long since;

	public Probe() { NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> tick(Minecraft.getInstance())); }

	static void say(String s) { System.out.println("PROBE " + s); }

	private void tick(Minecraft mc) {
		if (!options) {
			options = true;
			int[] x = new int[1], y = new int[1];
			long w = mc.getWindow().getWindow();
			org.lwjgl.glfw.GLFW.glfwGetWindowPos(w, x, y);
			say("window at " + x[0] + "," + y[0] + " " + mc.getWindow().getScreenWidth() + "x" + mc.getWindow().getScreenHeight() + " maximized " + org.lwjgl.glfw.GLFW.glfwGetWindowAttrib(w, org.lwjgl.glfw.GLFW.GLFW_MAXIMIZED));
			if (!Boolean.getBoolean("probe.big")) {
				org.lwjgl.glfw.GLFW.glfwRestoreWindow(w);
				org.lwjgl.glfw.GLFW.glfwSetWindowPos(w, 2660, 100);
				org.lwjgl.glfw.GLFW.glfwSetWindowSize(w, 1600, 900);
			}
			mc.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
			mc.options.framerateLimit().set(Integer.getInteger("probe.cap", 30));
			mc.options.renderDistance().set(Integer.getInteger("probe.rd", 8));
			mc.options.simulationDistance().set(5);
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
				else if (++ticks > 40) {
					asked = true;
					String name = "probe" + System.currentTimeMillis();
					say("opening a world");
					mc.createWorldOpenFlows().createFreshLevel(name, new LevelSettings(name, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
						new WorldOptions(SEED, true, false), WorldPresets::createNormalWorldDimensions, mc.screen);
				}
			}
			return;
		}
		if (mc.player == null || gone) return;
		if (spot < 0) {
			if (mc.screen != null) return;
			String check = System.getProperty("probe.check", "");
			if (!check.isEmpty()) {
				gone = true;
				var server = mc.getSingleplayerServer();
				Thread t = new Thread(() -> {
					for (String c : check.split(",")) try {
						if (c.equals("trees")) Check.trees(server.overworld());
						else if (c.equals("chunks")) Chunks.run(server.overworld());
						else if (c.equals("starts")) Check.villages(server.overworld());
						else if (c.equals("streams")) Check.streams(server.overworld());
						else if (c.equals("ground")) Check.ground(server.overworld());
						else if (c.equals("ftf")) {
							// FreeTerraForged keeps its land in a data pack that its own screen writes.
							var out = java.nio.file.Path.of(System.getProperty("probe.dump"));
							var sets = Class.forName("etcodehome.freeterraforged.data.worldgen.preset.settings.Presets").getMethod("makeFTFDefault").invoke(null);
							for (var m : Class.forName("etcodehome.freeterraforged.data.worldgen.Datapacks").getMethods()) if (m.getName().equals("makePreset"))
								((net.minecraft.data.DataGenerator) m.invoke(null, sets, server.registryAccess(), out.resolve("cache"), out.resolve("pack"), "default")).run();
						}
						else if (c.equals("depth")) {
							var l = server.overworld();
							var rs = l.getChunkSource().randomState();
							var set = ((net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator) l.getChunkSource().getGenerator()).generatorSettings().value();
							var mine = new dev.seedhorizon.df.RandomState(rs, l.getSeed(), set);
							var ours = new dev.seedhorizon.SeedTerrain(l);
							for (int k = 0; k < 8; k++) {
								int x = k * 777, z = k * 1311;
								var at = new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(x, 0, z);
								say("at " + x + " " + z + " real " + l.getChunk(x >> 4, z >> 4).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x & 15, z & 15) + " game's depth " + (0.0 + rs.router().depth().compute(at) / .0078125) + " ours " + mine.sampleBlockValueUncached(set.noiseRouter().depth(), x, 0, z) / .0078125
									+ " placement " + ours.placementGround(x & ~63, z & ~63)[(z & 63) * 64 + (x & 63)] + " final " + rs.router().finalDensity().compute(at) + " " + mine.sampleBlockValueUncached(set.noiseRouter().finalDensity(), x, 0, z));
							}
						}
						else Check.compare(server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(c))));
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
		if (spot == 0 && ticks % 60 == 0 && System.getProperty("probe.light") != null) {
			String[] q = System.getProperty("probe.light").split(",");
			for (int i = 0; i + 2 < q.length; i += 3) {
				var at = new net.minecraft.core.BlockPos(Integer.parseInt(q[i]), Integer.parseInt(q[i + 1]), Integer.parseInt(q[i + 2]));
				var there = mc.getSingleplayerServer().overworld();
				say("light at " + ticks + " " + at.toShortString() + ": game sky " + mc.level.getBrightness(net.minecraft.world.level.LightLayer.SKY, at) + " lamps " + mc.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, at) + ", server sky " + there.getBrightness(net.minecraft.world.level.LightLayer.SKY, at) + ", ours " + ours(at.getX(), at.getZ()));
			}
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
		Screenshot.grab(mc.gameDirectory, "probe-" + spot + ".png", mc.getMainRenderTarget(), c -> {});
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
		next(mc);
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
		if (missed > 2 && flown > 260 + shots * 60) Screenshot.grab(mc.gameDirectory, "probe-self-" + shots++ + ".png", mc.getMainRenderTarget(), c -> {});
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
			say("done");
			mc.stop();
			return;
		}
		var p = SPOTS[spot].split(",");
		// "high" is above the highest land around, "room" in the middle of the nearest trial chambers; x and z are added to it.
		boolean named = p.length > 5 && !p[5].matches("\\d+");
		var at = named ? place(mc, p[5]) : net.minecraft.core.BlockPos.ZERO;
		double x = Double.parseDouble(p[0]) + at.getX(), y = Double.parseDouble(p[1]) + at.getY(), z = Double.parseDouble(p[2]) + at.getZ();
		float yaw = Float.parseFloat(p[3]), pitch = Float.parseFloat(p[4]);
		int clicks = p.length > 5 && !named ? Integer.parseInt(p[5]) : 0;
		dev.seedhorizon.Zoom.key().setDown(clicks != 0);
		if (clicks != 0) dev.seedhorizon.Zoom.wheel(clicks);
		var server = mc.getSingleplayerServer();
		var level = p.length > 6 ? server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.ResourceLocation.parse(p[6]))) : server.overworld();
		var id = mc.player.getUUID();
		mc.options.hideGui = true;
		server.execute(() -> {
			server.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, server);
			server.overworld().setDayTime(6000);
			var s = server.getPlayerList().getPlayer(id);
			s.getAbilities().flying = true;
			s.onUpdateAbilities();
			if (named) {
				s.setGameMode(GameType.SPECTATOR);
				s.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.NIGHT_VISION, -1));
			}
			s.teleportTo(level, x, y, z, yaw, pitch);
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
			var cam = mc.gameRenderer.getMainCamera().getPosition();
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

	/** What was recorded of a column. */
	private static String ours(int x, int z) {
		try {
			var f = SeedHorizon.class.getDeclaredMethod("explored");
			f.setAccessible(true);
			Object e = f.invoke(null);
			var m = e.getClass().getDeclaredMethod("seen", int.class, int.class);
			m.setAccessible(true);
			Object c = m.invoke(e, x >> 4, z >> 4);
			if (c == null) return "nothing";
			var fields = new java.util.HashMap<String, Object>();
			for (String n : new String[]{"ground", "light", "build"}) {
				var a = c.getClass().getDeclaredField(n);
				a.setAccessible(true);
				fields.put(n, a.get(c));
			}
			int i = (z & 15) << 4 | x & 15, l = ((byte[]) fields.get("light"))[i];
			var built = new java.util.TreeMap<Integer, Integer>();
			int[] b = (int[]) fields.get("build");
			if (b != null) for (int k = 0; k < b.length; k += 5) built.merge(b[k + 4], 1, Integer::sum);
			return "ground " + ((short[]) fields.get("ground"))[i] + " sky " + (l >> 4 & 15) + " lamps " + (l & 15) + " faces " + built;
		} catch (ReflectiveOperationException e) {
			return e.toString();
		}
	}
}
