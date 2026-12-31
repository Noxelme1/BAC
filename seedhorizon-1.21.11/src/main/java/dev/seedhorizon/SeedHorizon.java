package dev.seedhorizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.seedhorizon.compat.IrisCompat;
import dev.seedhorizon.crack.SeedCracker;
import dev.seedhorizon.gl.CameraRenderState;
import dev.seedhorizon.gl.Painter;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.ToIntFunction;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the player's side does. Never loaded by a server without a screen, see Start. */
public final class SeedHorizon implements ClientModInitializer {
	public static final Logger LOG = LoggerFactory.getLogger("SeedHorizon");
	private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");
	static final ToIntFunction<BlockState> NO_IDS = s -> -1;

	/** Nanoseconds the render thread spent on choosing tiles, preparing and drawing them. For measurements. */
	public static final long[] CPU = new long[5];
	private static long entered;
	/** Seconds from entering the world until the view was filled, and until its trees were there; negative while unknown. */
	public static double filledAfter = -1, readyAfter = -1;
	private static ClientLevel level;
	private static LodManager lods;
	private static Explored explored;

	public static Identifier id(String path) { return Identifier.fromNamespaceAndPath("seedhorizon", path); }

	@Override public void onInitializeClient() {
		KeyBindingHelper.registerKeyBinding(Zoom.key());
		FlySpeed.init();
		Overlay.init();
		Journal.init();
		ClientPlayNetworking.registerGlobalReceiver(dev.seedhorizon.Start.Seed.TYPE, (s, c) -> ServerSeed.given(s.seed()));
		ClientChunkEvents.CHUNK_LOAD.register(SeedHorizon::loaded);
		ClientChunkEvents.CHUNK_UNLOAD.register(SeedHorizon::unloaded);
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			captures();
			if (mc.level != level) follow(mc.level);
			crack();
			findSeed();
			if (mc.level != null && mc.level.getGameTime() % 1200 == 0 && explored != null) saveAsync(explored);
			if (explored != null && level != null && mc.player != null && tick % 100 == 50) explored.beams.look(level, mc.player.blockPosition(), mc.options.getEffectiveRenderDistance());
			if (explored != null && tick % 20 == 0) {
				var own = Replays.own();
				Replays.look(folder(own), own == null ? null : own.overworld().getSeed());
			}
		});
		Replays.listen();
		WorldRenderEvents.BEFORE_ENTITIES.register(c -> {
			var cam = camera;
			camera = null;
			if (cam == null) return;
			render(cam, view, projection);
			if (active() && explored != null) explored.beams.draw(level, cam.position(), lods.range, LodRenderer.globe(cam.position()), c.commandQueue());
		});
		ServerWorldEvents.LOAD.register((server, l) -> opened(l));
		ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
			next = null;
			WorldId.left();
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			var l = lods;
			follow(null);
			if (l != null) l.settle();
		});
		ClientCommandRegistrationCallback.EVENT.register((d, r) -> {
			var data = ClientCommandManager.literal("data");
			for (String what : new String[]{"restore", "clear", "bits"}) data.then(ClientCommandManager.literal(what).executes(c -> {
				SeedCracker.data(what);
				return 1;
			}));
			d.register(ClientCommandManager.literal("seedcracker").then(data));
		});
		ClientCommandRegistrationCallback.EVENT.register((d, r) -> { for (String name : List.of("bigahhhchunks", "seedhorizon")) d.register(ClientCommandManager.literal(name).executes(c -> {
			tell(state());
			return 1;
		}).then(ClientCommandManager.literal("seed").executes(c -> {
			ServerSeed.say(!remote ? "own_world" : ServerSeed.secret() ? "secret" : ServerSeed.seed() == null ? "unknown" : "known", ServerSeed.secret() ? "" : String.valueOf(ServerSeed.seed()));
			return 1;
		}).then(ClientCommandManager.argument("seed", StringArgumentType.greedyString()).executes(c -> {
			// Words work like in the world creation screen.
			var typed = WorldOptions.parseSeed(StringArgumentType.getString(c, "seed"));
			if (!remote) ServerSeed.say("own_world");
			else if (typed.isPresent()) ServerSeed.type(typed.getAsLong());
			return 1;
		}))).then(ClientCommandManager.literal("import").executes(c -> Import.start(null)).then(ClientCommandManager.argument("folder", StringArgumentType.greedyString()).executes(c -> Import.start(StringArgumentType.getString(c, "folder")))))
			.then(ClientCommandManager.literal("log").executes(c -> report(null)).then(ClientCommandManager.argument("note", StringArgumentType.greedyString()).executes(c -> report(StringArgumentType.getString(c, "note")))))); });
	}

	private static void tell(Component text) { Minecraft.getInstance().player.displayClientMessage(text, false); }

	private static net.minecraft.client.Camera camera;
	private static Matrix4f view, projection;

	/** A new picture of the world begins. */
	public static void picture(net.minecraft.client.Camera c, Matrix4f v, Matrix4f p) {
		camera = c;
		view = v;
		projection = p;
	}

	/** Writes the problem report and tells the player where it is. A click opens it. */
	public static int report(String note) {
		try {
			var file = Journal.save(note);
			tell(Component.translatable("seedhorizon.log.saved", Component.literal(file.getFileName().toString()).withStyle(s -> s.withUnderlined(true).withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenFile(file)))));
		} catch (Exception e) {
			LOG.warn("Could not write the problem report", e);
			tell(Component.translatable("seedhorizon.log.failed"));
		}
		return 1;
	}

	/** For the problem report. */
	static String card() { return String.join(", ", RenderSystem.getDevice().getRenderer(), RenderSystem.getDevice().getVendor(), RenderSystem.getDevice().getVersion()); }

	static String mods() { return FabricLoader.getInstance().getAllMods().stream().filter(m -> m.getContainingMod().isEmpty()).map(m -> m.getMetadata().getId() + " " + m.getMetadata().getVersion().getFriendlyString()).sorted().collect(java.util.stream.Collectors.joining("\n")); }

	/** Behind the real chunks and before what one can see through. Everything has been drawn that hides land. */
	private static void render(net.minecraft.client.Camera camera, Matrix4f view, Matrix4f projection) {
		var mc = Minecraft.getInstance();
		follow(mc.level);
		Journal.frame(active() ? lods : null, camera.position());
		if (lods == null || !Config.INSTANCE.enabled) return;
		long t0 = System.nanoTime();
		layout(level.dimensionType().hasSkyLight());
		var cam = camera.position();
		double most = Math.min(LodRenderer.range(cam.y, level.getSeaLevel()), 1e8);
		if (shadersActive()) {
			view = dev.seedhorizon.compat.IrisDraw.view();
			projection = dev.seedhorizon.compat.IrisDraw.projection();
		}
		var state = new CameraRenderState(cam, view, projection, .05f, (float) LodRenderer.farPlane(most, cam.y));
		var seen = LodRenderer.view(level, state);
		lods.update(cam.x, cam.z, Math.min(most, LodRenderer.sightRange(seen)), seen);
		Replays.complete(lods, () -> lods.update(cam.x, cam.z, Math.min(most, LodRenderer.sightRange(seen)), seen));
		Pace.frame(!lods.busy() && lods.zoom() == 1, lods.roomy());
		double since = (System.nanoTime() - entered) / 1e9;
		if (filledAfter < 0 && lods.missing == 0) filledAfter = since;
		if (readyAfter < 0 && lods.unfinished == 0) {
			readyAfter = since;
			LOG.info("Distant terrain ready {} s after entering", "%.1f".formatted(since));
		}
		long t1 = System.nanoTime();
		long heard = System.nanoTime();
		Veil.listen();
		CPU[3] += System.nanoTime() - heard;
		LodRenderer.prepare(lods, state, level.getSeaLevel());
		LodRenderer.upload(state);
		long t2 = System.nanoTime();
		if (shadersActive()) {
			packView = state;
			if (Painter.begin(state, true, false)) {
				LodRenderer.draw(false);
				Painter.end();
			}
		} else if (Painter.begin(state)) {
			LodRenderer.draw(false);
			long asks = System.nanoTime();
			if (Veil.wants()) Painter.look(level, Veil::take);
			CPU[4] += System.nanoTime() - asks;
			LodRenderer.draw(true);
			Painter.end();
		}
		CPU[0] += t1 - t0;
		CPU[1] += t2 - t1;
		CPU[2] += System.nanoTime() - t2;
	}

	/** What a pack still has to put the water into. */
	private static CameraRenderState packView;

	/** Packs do much between what is solid and what one can see through. */
	public static void water() {
		var state = packView;
		packView = null;
		if (state == null || lods == null || !shadersActive() || !Painter.begin(state, true, true)) return;
		LodRenderer.draw(true);
		Painter.end();
	}

	/** Which plant has this picture, or null. */
	public static net.minecraft.world.level.block.state.BlockState plant(int sprite) { return Plants.state((short) sprite); }

	/** What /bigahhhchunks answers. */
	private static Component state() {
		if (lods == null) return Component.translatable("seedhorizon.status.inactive");
		return Component.translatable(shadersActive() ? "seedhorizon.status.shaders" : "seedhorizon.status", lods.tileCount(), lods.queued(), LodRenderer.drawn,
			String.format(Locale.ROOT, "%,d", LodRenderer.quads), String.format(Locale.ROOT, "%,.0f", lods.range), backend());
	}

	/** For logs and tests. */
	public static String status() {
		if (lods == null) return "SeedHorizon: inactive here";
		return "SeedHorizon: %d tiles loaded, %d queued, %d drawn, %,d quads, range %,.0f blocks, %s".formatted(lods.tileCount(), lods.queued(), LodRenderer.drawn, LodRenderer.quads, lods.range, shadersActive() ? "shader pack" : "no shader pack");
	}

	public static String backend() { return "OpenGL"; }
	static boolean openGl() { return true; }

	public static LodManager lods() { return lods; }
	public static boolean active() { return lods != null && Config.INSTANCE.enabled; }
	public static boolean shadersActive() { return IRIS && IrisCompat.active(); }
	public static double lodRange() { return active() ? lods.range : 0; }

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
		if (remote) {
			ServerSeed.chunk(chunk);
			SeedCracker.chunk(l, chunk);
		}
		TO_CAPTURE.putAndMoveToLast(chunk.getPos().toLong(), tick + 20);
	}

	/** The game lights only a few chunks at a time when many arrive at once. Until then every cave looks as bright as day. */
	private static boolean lit(LevelChunk chunk) { return level.getLightEngine().lightOnInColumn(net.minecraft.core.SectionPos.getZeroNode(chunk.getPos().x, chunk.getPos().z)); }

	private static void unloaded(ClientLevel l, LevelChunk chunk) {
		if (l != level || lods == null) return;
		explored.beams.look(chunk, true);
		long k = chunk.getPos().toLong();
		int at = CAPTURED.remove(k);
		// Whoever stayed for a while may have changed something.
		if (lit(chunk) && (TO_CAPTURE.containsKey(k) && tick - TO_CAPTURE.get(k) > -15 || at != 0 && tick - at > 200 && WORKER.getQueue().size() < 1024)) capture(chunk);
		TO_CAPTURE.remove(k);
	}

	private static void captures() {
		tick++;
		Long k;
		while ((k = DONE.poll()) != null) if (lods != null) lods.chunkChanged(ChunkPos.getX(k), ChunkPos.getZ(k));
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
	static void arrived(int cx, int cz) { DONE.add(ChunkPos.asLong(cx, cz)); }

	static Explored explored() { return explored; }

	private static void capture(LevelChunk chunk) {
		Looks.ensure();
		var c = new Capture(chunk);
		c.distant = lods == null ? null : lods.distant();
		var to = explored;
		WORKER.execute(() -> {
			try {
				to.put(c.cx, c.cz, c.work());
				if (to == explored) DONE.add(ChunkPos.asLong(c.cx, c.cz));
			} catch (Throwable e) {
				LOG.error("Could not keep chunk {} {}", c.cx, c.cz, e);
			}
		});
	}

	/** Where the player is about to appear in a world that is still opening. fresh: at the spawn point, which the game may still be looking for. */
	private record Start(ServerLevel level, ResourceKey<Level> dimension, double x, double y, double z, double yaw, boolean fresh) {
		Start at(ServerLevel l, net.minecraft.core.BlockPos p) { return new Start(l, dimension, p.getX() + 8, 100, p.getZ() + 8, yaw, true); }

		static Start of(MinecraftServer server) {
			var tag = server.getWorldData().getLoadedPlayerTag();
			var pos = tag == null ? null : tag.getListOrEmpty("Pos");
			if (pos != null && pos.size() == 3)
				return new Start(null, tag.read("Dimension", Level.RESOURCE_KEY_CODEC).orElse(Level.OVERWORLD), pos.getDoubleOr(0, 0), pos.getDoubleOr(1, 100), pos.getDoubleOr(2, 0),
					tag.getListOrEmpty("Rotation").getFloatOr(0, 0), false);
			var spawn = server.getWorldData().overworldData().getRespawnData().pos();
			return new Start(null, Level.OVERWORLD, spawn.getX(), 100, spawn.getZ(), 0, true);
		}
	}

	private static void opened(ServerLevel l) {
		var server = l.getServer();
		if (server.isDedicatedServer() || Replays.is(server) || !Config.INSTANCE.enabled) return;
		Warmup.stop();
		Rules.forget();
		var p = Start.of(server);
		if (!l.dimension().equals(p.dimension)) return;
		next = p.fresh && !server.getWorldData().overworldData().isInitialized() ? p.at(l, l.getChunkSource().randomState().sampler().findSpawnPosition()) : new Start(l, p.dimension, p.x, p.y, p.z, p.yaw, p.fresh);
	}

	private static volatile Start next;
	/** The world lods were opened for before the player got there. */
	private static ServerLevel early;

	public static void beforeFrame(Minecraft mc) {
		if (mc.level != null) return;
		if (mc.getOverlay() == null) {
			Painter.warm();
			Warmup.frame(mc);
		}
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
		lods.setLayout(new Mesher.Layout(Mesher.COMPACT, true, shadersActive(), skyLight ? 240 : 0, NO_IDS));
	}

	private static void close() {
		var l = lods;
		var e = explored;
		early = null;
		lods = null;
		explored = null;
		if (l == null) return;
		l.close();
		// First everything still waiting, then the files.
		if (saves()) flush(e);
		TO_CAPTURE.clear();
		CAPTURED.clear();
		DONE.clear();
	}

	/** Switches to another world or dimension. */
	private static void follow(ClientLevel l) {
		if (l == level) return;
		level = l;
		entered = System.nanoTime();
		filledAfter = readyAfter = -1;
		var server = Replays.own();
		remote = l != null && server == null;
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
		close();
		if (l == null) {
			LodRenderer.forget();
			Rules.unmix();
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

	/** The land of a recording is worked out by itself, and must not push out that of the real world. */
	private static Path cache(MinecraftServer server, ResourceKey<Level> dimension) { return Replays.watching() ? directory(server, dimension).resolve("replay") : directory(server, dimension); }

	/** Whether what the player sees is kept. */
	static boolean saves() { return Config.INSTANCE.saveExplored && !Replays.watching(); }

	private static Path directory(MinecraftServer server, ResourceKey<Level> dimension) { return folder(server).resolve(Explored.fileName(dimension.identifier().toString())); }

	private static SeedTerrain serverTerrain() {
		var seed = ServerSeed.seed();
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
		var there = Minecraft.getInstance().getCurrentServer();
		String world = server != null ? server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString() : there != null ? "server_" + there.ip : "unknown";
		var folder = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve(Explored.fileName(world));
		if (server != null) WorldId.claim(server.getWorldPath(LevelResource.ROOT).normalize(), folder);
		return folder;
	}

	/** Only for tests: treats the own world like one on a server. */
	public static boolean pretendRemote;
	private static boolean remote;

	/** Also on while joining, or it would miss the first chunks. */
	private static void crack() {
		boolean own = Replays.own() != null;
		SeedCracker.run((remote || level == null && !own) && !Replays.watching() && Config.INSTANCE.enabled && Config.INSTANCE.findSeed && ServerSeed.wanted(), level);
	}

	private static void findSeed() {
		if (!remote || !Config.INSTANCE.enabled || !ServerSeed.tick(Config.INSTANCE.findSeed ? SeedCracker.structureSeeds() : java.util.Set.of())) return;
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
		// Everything else shows in the next frame, with the tiles that are there.
		var c = Config.INSTANCE;
		if (c.foliage != leaved) {
			leaved = c.foliage;
			if (level != null) Minecraft.getInstance().levelRenderer.allChanged();
		}
		if (!sources(c).equals(madeFrom)) {
			madeFrom = sources(c);
			builtWith = shapes(c);
			// Another landscape altogether.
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
	}

	/** How the real chunks were built. */
	private static Foliage.Way leaved = Config.INSTANCE.foliage;
	private static List<Boolean> shapes(Config c) { return List.of(c.enabled, c.trees, c.caves, c.structures, c.blocks, c.shade); }
	private static List<Boolean> sources(Config c) { return List.of(c.waterFeatures, c.visitedOnly); }
	private static List<Boolean> builtWith = shapes(Config.INSTANCE), madeFrom = sources(Config.INSTANCE);
}
