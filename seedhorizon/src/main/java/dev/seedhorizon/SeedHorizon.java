package dev.seedhorizon;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.util.Util;
import net.minecraft.world.level.levelgen.WorldOptions;
import dev.seedhorizon.compat.SeedCracker;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.seedhorizon.compat.IrisCompat;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SeedHorizon implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("SeedHorizon");
	private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");
	private static final boolean CRACKER = FabricLoader.getInstance().isModLoaded("seedcrackerx");
	static final ToIntFunction<BlockState> NO_IDS = s -> -1;

	/** Nanoseconds the render thread spent on choosing tiles, preparing and drawing them. For measurements. */
	public static final long[] CPU = new long[3];
	private static long entered;
	/** Seconds from entering the world until the view was filled, and until its trees were there; negative while unknown. */
	public static double filledAfter = -1, readyAfter = -1;
	private static ClientLevel level;
	private static LodManager lods;
	private static Explored explored;

	public static Identifier id(String path) { return Identifier.fromNamespaceAndPath("seedhorizon", path); }

	/**
	 * On Windows Java can lose the guard page of this thread's stack, and then Windows no longer lets it grow. The next driver that needs a bit
	 * more of it while building shaders takes the whole game down without a report, with or without this mod. So claim about half a megabyte of
	 * the stack once, while everything is still fine: each of these calls takes 2 KB of it.
	 */
	@SuppressWarnings("unused")
	private static int claimStack(int calls) {
		long l0, l1, l2, l3, l4, l5, l6, l7, l8, l9, l10, l11, l12, l13, l14, l15, l16, l17, l18, l19, l20, l21, l22, l23, l24, l25, l26, l27, l28, l29,
			l30, l31, l32, l33, l34, l35, l36, l37, l38, l39, l40, l41, l42, l43, l44, l45, l46, l47, l48, l49, l50, l51, l52, l53, l54, l55, l56, l57, l58, l59,
			l60, l61, l62, l63, l64, l65, l66, l67, l68, l69, l70, l71, l72, l73, l74, l75, l76, l77, l78, l79, l80, l81, l82, l83, l84, l85, l86, l87, l88, l89,
			l90, l91, l92, l93, l94, l95, l96, l97, l98, l99, l100, l101, l102, l103, l104, l105, l106, l107, l108, l109, l110, l111, l112, l113, l114, l115, l116, l117, l118, l119;
		return calls == 0 ? 0 : 1 + claimStack(calls - 1);
	}

	@Override public void onInitializeClient() {
		if (Util.getPlatform() == Util.OS.WINDOWS && !Boolean.getBoolean("seedhorizon.keepStack")) claimStack(280);
		FixedRegion.init();
		Portals.init();
		FlySpeed.init();
		Zoom.init();
		Overlay.init();
		Journal.init();
		if (IRIS) IrisCompat.init();
		ClientChunkEvents.CHUNK_LOAD.register(SeedHorizon::loaded);
		ClientChunkEvents.CHUNK_UNLOAD.register(SeedHorizon::unloaded);
		// Nothing is being drawn yet, so tiles can be uploaded.
		LevelExtractionEvents.END_EXTRACTION.register(c -> {
			follow(Minecraft.getInstance().level);
			Journal.frame(active() ? lods : null, c.levelState().cameraRenderState.pos);
			if (lods == null || !Config.INSTANCE.enabled) return;
			long t0 = System.nanoTime();
			layout(level.dimensionType().hasSkyLight());
			var cam = c.levelState().cameraRenderState.pos;
			var view = LodRenderer.view(level, c.levelState().cameraRenderState);
			lods.update(cam.x, cam.z, Math.min(LodRenderer.range(cam.y, level.getSeaLevel()), LodRenderer.sightRange(view)), view);
			Replays.complete(lods, () -> lods.update(cam.x, cam.z, Math.min(LodRenderer.range(cam.y, level.getSeaLevel()), LodRenderer.sightRange(view)), view));
			Pace.frame(!lods.busy() && lods.zoom() == 1, lods.roomy());
			double since = (System.nanoTime() - entered) / 1e9;
			if (filledAfter < 0 && lods.missing == 0) filledAfter = since;
			if (readyAfter < 0 && lods.unfinished == 0) {
				readyAfter = since;
				LOG.info("Distant terrain ready {} s after entering", "%.1f".formatted(since));
			}
			long t1 = System.nanoTime();
			LodRenderer.prepare(lods, c.levelState().cameraRenderState, level.getSeaLevel());
			CPU[0] += t1 - t0;
			CPU[1] += System.nanoTime() - t1;
		});
		LevelRenderEvents.COLLECT_SUBMITS.register(c -> {
			if (!active() || explored == null || FarView.drawing) return;
			var cam = c.levelState().cameraRenderState.pos;
			explored.beams.draw(level, cam, lods.range, LodRenderer.globe(cam), c.submitNodeCollector());
		});
		LevelRenderEvents.AFTER_OPAQUE_TERRAIN.register(c -> {
			if (active() && LodRenderer.pass != null) LodRenderer.draw(LodRenderer.pass, false);
			if (LodRenderer.pass != null) {
				PortalRenderer.standIn(LodRenderer.pass, false);
				PortalRenderer.window(LodRenderer.pass);
			}
		});
		LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(c -> {
			// There is no ordinary pass with improved transparency, which would need special shaders.
			if (active() && LodRenderer.pass != null) LodRenderer.draw(LodRenderer.pass, true);
			if (LodRenderer.pass != null) PortalRenderer.standIn(LodRenderer.pass, true);
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			captures();
			if (mc.level != level) follow(mc.level);
			Portals.watch(mc);
			if (explored != null && level != null && mc.player != null && tick % 100 == 50) explored.beams.look(level, mc.player.blockPosition(), mc.options.getEffectiveRenderDistance());
			crack();
			findSeed();
			if (explored != null && tick % 20 == 0) {
				var own = Replays.own();
				Replays.look(folder(own), own == null ? null : own.overworld().getSeed());
			}
			if (mc.level != null && mc.level.getGameTime() % 1200 == 0) for (var e : new Explored[]{explored, farExplored}) if (e != null) saveAsync(e);
		});
		Replays.listen();
		ServerLevelEvents.LOAD.register((server, l) -> {
			if (server.isDedicatedServer() || Replays.is(server) || !Config.INSTANCE.enabled) return;
			Warmup.stop();
			Rules.forget();
			var p = Start.of(server);
			if (!l.dimension().equals(p.dimension)) return;
			next = p.fresh && !server.getWorldData().overworldData().isInitialized() ? p.at(l, l.getChunkSource().getGenerator().getOrigin(l.getChunkSource().randomState()).getWorldPosition()) : new Start(l, p.dimension, p.x, p.y, p.z, p.yaw, p.fresh);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
			next = null;
			WorldId.left();
		});
		ClientLifecycleEvents.CLIENT_STARTED.register(mc -> {
			if (Config.INSTANCE.leaveVulkan) {
				mc.options.save();
				Config.INSTANCE.save();
			}
			if (backend().toLowerCase().contains("vulkan")) LOG.info("Rendering with Vulkan");
			else if (!Config.INSTANCE.forceVulkan) LOG.info("Rendering with {}, as chosen in the settings", backend());
			else if (IRIS) LOG.info("Rendering with {}, because of Iris", backend());
			else LOG.warn("Minecraft fell back to {}: this GPU or driver offers no usable Vulkan", backend());
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			var l = lods;
			follow(null);
			if (l != null) l.settle();
		});
		GivenSeed.listen();
		ClientCommandRegistrationCallback.EVENT.register((d, r) -> { for (String name : List.of("bigahhhchunks", "seedhorizon")) d.register(ClientCommands.literal(name).executes(c -> {
			c.getSource().sendFeedback(state());
			return 1;
		}).then(ClientCommands.literal("seed").executes(c -> {
			ServerSeed.say(!remote ? "own_world" : ServerSeed.secret() ? "secret" : ServerSeed.seed() == null ? "unknown" : "known", ServerSeed.secret() ? "" : String.valueOf(ServerSeed.seed()));
			return 1;
		}).then(ClientCommands.argument("seed", StringArgumentType.greedyString()).executes(c -> {
			// Words work like in the world creation screen.
			var typed = WorldOptions.parseSeed(StringArgumentType.getString(c, "seed"));
			if (!remote) ServerSeed.say("own_world");
			else if (typed.isPresent()) ServerSeed.type(typed.getAsLong());
			return 1;
		}))).then(ClientCommands.literal("import").executes(c -> Import.start(null)).then(ClientCommands.argument("folder", StringArgumentType.greedyString()).executes(c -> Import.start(StringArgumentType.getString(c, "folder")))))
			.then(ClientCommands.literal("log").executes(c -> report(null)).then(ClientCommands.argument("note", StringArgumentType.greedyString()).executes(c -> report(StringArgumentType.getString(c, "note")))))); });
	}

	/** Writes the problem report and tells the player where it is. A click opens it. */
	public static int report(String note) {
		Component says;
		try {
			var file = Journal.save(note);
			says = Component.translatable("seedhorizon.log.saved", Component.literal(file.getFileName().toString()).withStyle(s -> s.withUnderlined(true).withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenFile(file))));
		} catch (Exception e) {
			LOG.warn("Could not write the problem report", e);
			says = Component.translatable("seedhorizon.log.failed");
		}
		var p = Minecraft.getInstance().player;
		if (p != null) p.sendSystemMessage(says);
		return 1;
	}

	/** For the problem report. */
	static String card() {
		var d = RenderSystem.getDevice().getDeviceInfo();
		return "%s, %s, %s, %s".formatted(d.name(), d.vendorName(), d.driverInfo(), d.backendName());
	}

	static String mods() {
		return FabricLoader.getInstance().getAllMods().stream().filter(m -> m.getContainingMod().isEmpty()).map(m -> m.getMetadata().getId() + " " + m.getMetadata().getVersion().getFriendlyString()).sorted().collect(java.util.stream.Collectors.joining("\n"));
	}

	/** What /bigahhhchunks answers. */
	private static Component state() {
		if (lods == null) return Component.translatable("seedhorizon.status.inactive");
		var root = java.util.Locale.ROOT;
		return Component.translatable(shadersActive() ? "seedhorizon.status.shaders" : "seedhorizon.status", lods.tileCount(), lods.queued(), LodRenderer.drawn,
			String.format(root, "%,d", LodRenderer.quads), String.format(root, "%,.0f", lods.range), backend());
	}

	/** For logs and tests. */
	public static String status() {
		if (lods == null) return "SeedHorizon: inactive here";
		return "SeedHorizon: %d tiles loaded, %d queued, %d drawn, %,d quads, range %,.0f blocks, %s%s".formatted(
			lods.tileCount(), lods.queued(), LodRenderer.drawn, LodRenderer.quads, lods.range, backend(), shadersActive() ? ", shader pack" : "");
	}

	public static String backend() { return RenderSystem.getDevice().getDeviceInfo().backendName(); }

	private static Boolean openGl;
	static boolean openGl() { return openGl != null ? openGl : (openGl = backend().toLowerCase(java.util.Locale.ROOT).contains("opengl")); }

	public static LodManager lods() { return lods; }
	public static boolean active() { return lods != null && Config.INSTANCE.enabled; }
	public static boolean shadersActive() { return IRIS && IrisCompat.active(); }
	public static double lodRange() { return FarView.drawing ? FarView.range : active() ? lods.range : 0; }

	public static float farPlane() {
		if (!active()) return 0;
		return (float) LodRenderer.farPlane(lods.range, Minecraft.getInstance().gameRenderer.mainCamera().position().y);
	}

	/** Loaded chunks by position with the tick at which to take their picture. Light arrives a little later than blocks. */
	private static final Long2IntLinkedOpenHashMap TO_CAPTURE = new Long2IntLinkedOpenHashMap();
	/** Ticks at which chunks were captured. */
	private static final Long2IntOpenHashMap CAPTURED = new Long2IntOpenHashMap();
	private static final ConcurrentLinkedQueue<Long> DONE = new ConcurrentLinkedQueue<>();
	private static final int PER_TICK = 12;
	private static int tick;
	private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
		var t = new Thread(r, "SeedHorizon capture");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	private static void loaded(ClientLevel l, LevelChunk chunk) {
		if (l != level) follow(l);
		if (lods == null) return;
		if (remote) ServerSeed.chunk(chunk);
		TO_CAPTURE.putAndMoveToLast(chunk.getPos().pack(), tick + 20);
	}

	/** The game lights only a few chunks at a time when many arrive at once. Until then every cave looks as bright as day. */
	private static boolean lit(LevelChunk chunk) { return level.getLightEngine().lightOnInColumn(net.minecraft.core.SectionPos.getZeroNode(chunk.getPos().x(), chunk.getPos().z())); }

	private static void unloaded(ClientLevel l, LevelChunk chunk) {
		if (l != level || lods == null) return;
		explored.beams.look(chunk, true);
		long k = chunk.getPos().pack();
		int at = CAPTURED.remove(k);
		// Whoever stayed for a while may have changed something.
		if (lit(chunk) && (TO_CAPTURE.containsKey(k) && tick - TO_CAPTURE.get(k) > -15 || at != 0 && tick - at > 200 && WORKER.getQueue().size() < 1024)) capture(chunk);
		TO_CAPTURE.remove(k);
	}

	private static void captures() {
		tick++;
		Long k;
		while ((k = DONE.poll()) != null) if (lods != null) lods.chunkChanged(ChunkPos.getX(k), ChunkPos.getZ(k));
		Portals.remesh(lods);
		if (lods == null || level == null) return;
		for (int i = 0; i < PER_TICK && !TO_CAPTURE.isEmpty() && TO_CAPTURE.get(TO_CAPTURE.firstLongKey()) <= tick && WORKER.getQueue().size() < 64; i++) {
			long pos = TO_CAPTURE.firstLongKey();
			TO_CAPTURE.removeFirstInt();
			var chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(pos), ChunkPos.getZ(pos));
			if (chunk == null) continue;
			if (!lit(chunk)) {
				TO_CAPTURE.putAndMoveToLast(pos, tick + 10);
				continue;
			}
			CAPTURED.put(pos, tick);
			capture(chunk);
		}
	}

	/** Any thread: a chunk was put into explored() by somebody else. */
	static void arrived(int cx, int cz) { DONE.add(ChunkPos.pack(cx, cz)); }

	static Explored explored() { return explored; }

	private static void capture(LevelChunk chunk) {
		Looks.ensure();
		var c = new Capture(chunk);
		c.distant = lods == null ? null : lods.distant();
		var to = explored;
		WORKER.execute(() -> {
			try {
				to.put(c.cx, c.cz, c.work());
				if (to == explored) DONE.add(ChunkPos.pack(c.cx, c.cz));
			} catch (Throwable e) {
				LOG.error("Could not keep chunk {} {}", c.cx, c.cz, e);
			}
		});
	}

	/** Where the player is about to appear in a world that is still opening. fresh: at the spawn point, which the game may still be looking for. */
	private record Start(ServerLevel level, ResourceKey<Level> dimension, double x, double y, double z, double yaw, boolean fresh) {
		Start at(ServerLevel l, net.minecraft.core.BlockPos p) { return new Start(l, dimension, p.getX() + 8, 100, p.getZ() + 8, yaw, true); }

		static Start of(MinecraftServer server) {
			var profile = server.getSingleplayerProfile();
			var tag = profile == null ? null : server.playerDataStorage.load(new NameAndId(profile)).orElse(null);
			var pos = tag == null ? null : tag.getListOrEmpty("Pos");
			if (pos != null && pos.size() == 3)
				return new Start(null, tag.read("Dimension", Level.RESOURCE_KEY_CODEC).orElse(Level.OVERWORLD), pos.getDoubleOr(0, 0), pos.getDoubleOr(1, 100), pos.getDoubleOr(2, 0),
					tag.getListOrEmpty("Rotation").getDoubleOr(0, 0), false);
			var spawn = server.getWorldData().overworldData().getRespawnData().pos();
			return new Start(null, Level.OVERWORLD, spawn.getX(), 100, spawn.getZ(), 0, true);
		}
	}

	private static volatile Start next;
	/** The world lods were opened for before the player got there. */
	private static ServerLevel early;

	private static int warm;

	public static void beforeFrame(Minecraft mc) {
		PortalRenderer.beforeFrame(mc.player);
		if (mc.level == null && mc.gui.overlay() == null) {
			LodRenderer.warm(warm++);
			Warmup.frame(mc);
		}
		if (mc.level != null) return;
		PortalRenderer.forget();
		if (next != null || early != null) preload(mc);
	}

	/** Uses the time of the loading screen, so that the view is there when the world appears. */
	private static void preload(Minecraft mc) {
		var s = next;
		if (s == null) {
			if (early != null) close();
			return;
		}
		if (early != s.level) {
			close();
			if (s.level.dimensionType().hasCeiling()) return;
			early = s.level;
			open(s.level.getServer(), s.level, s.dimension);
		}
		if (s.fresh) {
			// The search for a good place on the ground around the first guess takes the game a while.
			var data = s.level.getServer().getWorldData().overworldData();
			var spawn = data.getRespawnData().pos();
			if (data.isInitialized() && Math.hypot(spawn.getX() - s.x, spawn.getZ() - s.z) > 32) next = s = s.at(s.level, spawn);
		}
		var at = s;
		layout(s.level.dimensionType().hasSkyLight());
		int near = (mc.options.getEffectiveRenderDistance() - 1) * 16;
		lods.update(s.x, s.z, LodRenderer.range(s.y, s.level.getSeaLevel()), new LodManager.View() {
			@Override public double real() { return 0; }
			@Override public double rise() { return 200; }
			@Override public double zoom() { return 1; }
			@Override public boolean onScreen(int x0, int z0, int size) {
				// Roughly: a wide cone in the direction the player will look.
				double dx = x0 + size / 2.0 - at.x, dz = z0 + size / 2.0 - at.z, d = Math.hypot(dx, dz), a = Math.toRadians(at.yaw);
				return d < size * 1.5 || (dz * Math.cos(a) - dx * Math.sin(a)) / d > .5;
			}
			@Override public boolean covered(int x0, int z0, int size) {
				return Math.max(Math.abs(x0 + size / 2.0 - at.x), Math.abs(z0 + size / 2.0 - at.z)) + size / 2.0 < near;
			}
		});
	}

	private static void layout(boolean skyLight) {
		if (Looks.ensure()) lods.rebuild(true);
		lods.setLayout(style(skyLight, shadersActive()));
	}

	/** What parts of the world behind a portal are made of for the pack in use, or null. */
	static Mesher.Layout packLayout() { return PortalRenderer.packed() ? IrisCompat.scene(0) : null; }

	private static Mesher.Layout style(boolean skyLight, boolean pack) {
		int light = skyLight ? 240 : 0;
		return pack ? IrisCompat.layout(light) : new Mesher.Layout(Mesher.COMPACT, true, false, light, NO_IDS);
	}

	private static void close() {
		close(lods, explored);
		early = null;
		lods = null;
		explored = null;
	}

	private static void close(LodManager l, Explored e) {
		if (l == null) return;
		l.close();
		// First everything still waiting, then the files.
		if (saves()) flush(e);
		if (l == lods) forgetChunks();
	}

	private static void forgetChunks() {
		TO_CAPTURE.clear();
		CAPTURED.clear();
		DONE.clear();
	}

	/** Distant terrain of the dimension behind a portal, ready for stepping through. */
	private static LodManager farLods;
	private static Explored farExplored;
	private static ResourceKey<Level> farDimension;
	private static long farUsed;

	private static void closeFar() {
		close(farLods, farExplored);
		farLods = null;
		farExplored = null;
		farDimension = null;
	}

	/** Once per frame. The distant terrain behind this portal, or null if it has none. */
	static LodManager beyond(Portals.Link l) {
		long now = System.nanoTime();
		var server = Replays.own();
		Level there = l == null ? null : server == null ? l.left : server.getLevel(l.to);
		if (there == null || there.dimensionType().hasCeiling()) {
			if (farLods != null && now - farUsed > 30_000_000_000L) closeFar();
			return null;
		}
		farUsed = now;
		if (farLods == null || farDimension != l.to) {
			var terrain = Config.INSTANCE.visitedOnly ? null : there instanceof ServerLevel s ? own(s) : terrain(there, ServerSeed.lasting());
			if (terrain == null && !Config.INSTANCE.visitedOnly) return null;
			closeFar();
			farDimension = l.to;
			farExplored = new Explored(directory(server, l.to));
			farLods = new LodManager(terrain, farExplored, terrain == null ? null : new TileCache(cache(server, l.to), terrain.stamp()));
		}
		farLods.setLayout(style(there.dimensionType().hasSkyLight(), PortalRenderer.packed()));
		return farLods;
	}

	/** Switches to another world or dimension. */
	private static void follow(ClientLevel l) {
		if (l == level) return;
		var left = level == null ? null : level.dimension();
		level = l;
		entered = System.nanoTime();
		filledAfter = readyAfter = -1;
		var server = Replays.own();
		remote = l != null && server == null;
		Portals.own = server != null;
		if (l == null) ServerSeed.leave();
		else ServerSeed.enter(remote && !l.dimensionType().hasCeiling() ? l : null, remote ? folder(null) : null);
		crack();
		var serverLevel = server == null || l == null ? null : server.getLevel(l.dimension());
		if (l != null) {
			next = null;
			Warmup.stop();
		}
		if (serverLevel != null && serverLevel == early) {
			early = null;
			return;
		}
		if (l != null && farLods != null && farDimension == l.dimension()) {
			// It has been drawn in the portal already.
			var arrivedLods = farLods;
			var arrivedExplored = farExplored;
			farLods = null;
			closeFar();
			close();
			lods = arrivedLods;
			explored = arrivedExplored;
			return;
		}
		if (l != null && lods != null && left != null && Portals.shows()) {
			// The way back mostly leads here, so keep it for a while.
			closeFar();
			farLods = lods;
			farExplored = explored;
			farDimension = left;
			farUsed = System.nanoTime();
			lods = null;
			explored = null;
			forgetChunks();
		}
		close();
		if (l == null) {
			closeFar();
			LodRenderer.forget();
		}
		// A height map cannot show dimensions with a ceiling.
		if (l != null && !l.dimensionType().hasCeiling()) open(server, serverLevel, l.dimension());
	}

	/** Null if a mod makes land in a way nobody knows here. Better no distance than no game. */
	private static SeedTerrain own(ServerLevel l) {
		try {
			return new SeedTerrain(l);
		} catch (RuntimeException | LinkageError e) {
			LOG.warn("Cannot work out the land of this world, only what was explored is shown", e);
			return null;
		}
	}

	private static void open(MinecraftServer server, ServerLevel serverLevel, ResourceKey<Level> dimension) {
		explored = new Explored(directory(server, dimension));
		var terrain = Config.INSTANCE.visitedOnly ? null : serverLevel == null ? serverTerrain() : own(serverLevel);
		lods = new LodManager(terrain, explored, terrain == null ? null : new TileCache(cache(server, dimension), terrain.stamp()));
	}

	private static Path directory(MinecraftServer server, ResourceKey<Level> dimension) { return folder(server).resolve(Explored.fileName(dimension.identifier().toString())); }

	/** The land of a recording is worked out by itself, and must not push out that of the real world. */
	private static Path cache(MinecraftServer server, ResourceKey<Level> dimension) { return Replays.watching() ? directory(server, dimension).resolve("replay") : directory(server, dimension); }

	/** Whether what the player sees is kept. */
	static boolean saves() { return Config.INSTANCE.saveExplored && !Replays.watching(); }

	private static SeedTerrain serverTerrain() { return terrain(level, ServerSeed.seed()); }

	private static SeedTerrain terrain(Level level, Long seed) {
		if (level == null || seed == null) return null;
		var rules = Rules.of(Rules.server(), level, seed);
		try {
			return rules == null ? null : new SeedTerrain(rules);
		} catch (RuntimeException | LinkageError e) {
			// Land the player has seen must not depend on whether some mod works without a server.
			LOG.warn("Cannot work out the land here, only what was explored is shown", e);
			return null;
		}
	}

	private static Path folder(MinecraftServer server) {
		if (server == null && Replays.watching()) return Replays.folder();
		var remote = Minecraft.getInstance().getCurrentServer();
		String world = server != null ? server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString() : remote != null ? "server_" + remote.ip : "unknown";
		var folder = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve(Explored.fileName(world));
		if (server != null) WorldId.claim(server.getWorldPath(LevelResource.ROOT).normalize(), folder);
		return folder;
	}

	/** Only for tests: treats the own world like one on a server. */
	public static boolean pretendRemote;
	private static boolean remote;

	/** The seed of an own world is known, so there is nothing to search. */
	private static boolean ownWorld() { return Replays.own() != null; }

	/** Also on while joining, or it would miss the first chunks. */
	private static void crack() {
		if (CRACKER) SeedCracker.run((remote || level == null && !ownWorld()) && !Replays.watching() && Config.INSTANCE.findSeed && ServerSeed.wanted());
	}

	private static void findSeed() {
		if (!remote || !Config.INSTANCE.enabled || !ServerSeed.tick(CRACKER && Config.INSTANCE.findSeed ? SeedCracker.structureSeeds() : java.util.Set.of())) return;
		LOG.info("Found the seed of this server");
		close();
		entered = System.nanoTime();
		filledAfter = readyAfter = -1;
		open(null, null, level.dimension());
	}

	private static void flush(Explored e) {
		var done = new java.util.concurrent.CountDownLatch(2);
		// Both threads have to arrive here, so nothing is left behind.
		for (int i = 0; i < 2; i++) WORKER.execute(() -> {
			done.countDown();
			try {
				done.await(5, TimeUnit.SECONDS);
			} catch (InterruptedException x) {
				Thread.currentThread().interrupt();
			}
		});
		try {
			done.await(5, TimeUnit.SECONDS);
		} catch (InterruptedException x) {
			Thread.currentThread().interrupt();
		}
		e.save();
	}

	private static void saveAsync(Explored e) { Thread.ofVirtual().start(() -> e.save(saves())); }

	public static void settingsChanged() {
		Config.INSTANCE.save();
		if (lods != null) lods.threads();
		if (farLods != null) farLods.threads();
		crack();
		// Everything else shows in the next frame, with the tiles that are there.
		var c = Config.INSTANCE;
		if (c.foliage != leaved) {
			leaved = c.foliage;
			if (level != null) Minecraft.getInstance().levelExtractor.allChanged();
		}
		if (!sources(c).equals(madeFrom)) {
			madeFrom = sources(c);
			builtWith = shapes(c);
			// Another landscape altogether.
			closeFar();
			var server = Replays.own();
			if (level != null && lods != null) {
				close();
				entered = System.nanoTime();
				open(server, server == null ? null : server.getLevel(level.dimension()), level.dimension());
			}
			return;
		}
		if (shapes(c).equals(builtWith)) return;
		builtWith = shapes(c);
		if (lods != null) lods.rebuild(true);
		if (farLods != null) farLods.rebuild(true);
	}

	/** How the real chunks were built. */
	private static Foliage.Way leaved = Config.INSTANCE.foliage;
	private static java.util.List<Boolean> shapes(Config c) { return java.util.List.of(c.enabled, c.trees, c.caves, c.fixedTrees, c.structures, c.blocks, c.shade); }
	private static java.util.List<Boolean> sources(Config c) { return java.util.List.of(c.waterFeatures, c.visitedOnly); }
	private static java.util.List<Boolean> builtWith = shapes(Config.INSTANCE), madeFrom = sources(Config.INSTANCE);
}
