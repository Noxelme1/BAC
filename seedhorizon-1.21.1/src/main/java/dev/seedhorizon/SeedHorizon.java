package dev.seedhorizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.brigadier.arguments.FloatArgumentType;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.CalculatePlayerTurnEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the player's side does. Never loaded by a server without a screen, see Start. */
public final class SeedHorizon {
	public static final Logger LOG = LoggerFactory.getLogger("SeedHorizon");
	private static final boolean IRIS = ModList.get().isLoaded("iris");
	static final ToIntFunction<BlockState> NO_IDS = s -> -1;

	/** Nanoseconds the render thread spent on choosing tiles, preparing and drawing them. For measurements. */
	public static final long[] CPU = new long[3];
	private static long entered;
	/** Seconds from entering the world until the view was filled, and until its trees were there; negative while unknown. */
	public static double filledAfter = -1, readyAfter = -1;
	private static ClientLevel level;
	private static LodManager lods;
	private static Explored explored;

	private SeedHorizon() {}

	public static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("seedhorizon", path); }

	static void start(IEventBus own, ModContainer mod) {
		mod.registerExtensionPoint(IConfigScreenFactory.class, (m, parent) -> new SettingsScreen(parent));
		own.addListener((RegisterKeyMappingsEvent e) -> e.register(Zoom.key()));
		Journal.init();
		var bus = NeoForge.EVENT_BUS;
		bus.addListener((ChunkEvent.Load e) -> { if (e.getLevel() instanceof ClientLevel l && e.getChunk() instanceof LevelChunk c) loaded(l, c); });
		bus.addListener((RenderLevelStageEvent e) -> {
			if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || !active() || explored == null || explored.beams.size() == 0) return;
			var cam = e.getCamera().getPosition();
			var to = Minecraft.getInstance().renderBuffers().bufferSource();
			to.endBatch();
			// The game would let them vanish in the fog of its own render distance.
			float start = RenderSystem.getShaderFogStart(), end = RenderSystem.getShaderFogEnd();
			RenderSystem.setShaderFogStart((float) lods.range);
			RenderSystem.setShaderFogEnd((float) lods.range * 1.2f);
			explored.beams.draw(level, cam, lods.range, LodRenderer.globe(cam), to);
			to.endBatch();
			RenderSystem.setShaderFogStart(start);
			RenderSystem.setShaderFogEnd(end);
		});
		bus.addListener((ChunkEvent.Unload e) -> { if (e.getLevel() instanceof ClientLevel l && e.getChunk() instanceof LevelChunk c) unloaded(l, c); });
		bus.addListener((ClientTickEvent.Post e) -> {
			var mc = Minecraft.getInstance();
			captures();
			if (mc.level != level) follow(mc.level);
			crack();
			findSeed();
			if (mc.level != null && mc.level.getGameTime() % 1200 == 0 && explored != null) saveAsync(explored);
			if (explored != null && level != null && mc.player != null && tick % 100 == 50) explored.beams.look(level, mc.player.blockPosition(), mc.options.getEffectiveRenderDistance());
		});
		bus.addListener((LevelEvent.Load e) -> { if (e.getLevel() instanceof ServerLevel l) opened(l); });
		bus.addListener((ServerStoppedEvent e) -> {
			next = null;
			WorldId.left();
		});
		bus.addListener((GameShuttingDownEvent e) -> {
			var l = lods;
			follow(null);
			if (l != null) l.settle();
		});
		bus.addListener((RenderFrameEvent.Pre e) -> beforeFrame(Minecraft.getInstance()));
		bus.addListener((RenderGuiEvent.Post e) -> Overlay.draw(e.getGuiGraphics()));
		bus.addListener((ViewportEvent.ComputeFov e) -> { if (e.usedConfiguredFov()) e.setFOV(Zoom.fov((float) e.getFOV())); });
		bus.addListener((InputEvent.MouseScrollingEvent e) -> { if (Zoom.wheel(e.getScrollDeltaY())) e.setCanceled(true); });
		// The game works out its speed from the cube of this.
		bus.addListener((CalculatePlayerTurnEvent e) -> { if (Zoom.factor() > 1) e.setMouseSensitivity((Math.cbrt(Math.pow(e.getMouseSensitivity() * .6 + .2, 3) / Zoom.factor()) - .2) / .6); });
		bus.addListener((RegisterClientCommandsEvent e) -> {
			var data = Commands.literal("data");
			for (String what : new String[]{"restore", "clear", "bits"}) data.then(Commands.literal(what).executes(c -> {
				SeedCracker.data(what);
				return 1;
			}));
			e.getDispatcher().register(Commands.literal("seedcracker").then(data));
			for (String name : List.of("bigahhhchunks", "seedhorizon")) e.getDispatcher().register(Commands.literal(name).executes(c -> {
				tell(state());
				return 1;
			}).then(Commands.literal("seed").executes(c -> {
				ServerSeed.say(!remote ? "own_world" : ServerSeed.secret() ? "secret" : ServerSeed.seed() == null ? "unknown" : "known", ServerSeed.secret() ? "" : String.valueOf(ServerSeed.seed()));
				return 1;
			}).then(Commands.argument("seed", StringArgumentType.greedyString()).executes(c -> {
				// Words work like in the world creation screen.
				var typed = WorldOptions.parseSeed(StringArgumentType.getString(c, "seed"));
				if (!remote) ServerSeed.say("own_world");
				else if (typed.isPresent()) ServerSeed.type(typed.getAsLong());
				return 1;
			}))).then(Commands.literal("import").executes(c -> Import.start(null)).then(Commands.argument("folder", StringArgumentType.greedyString()).executes(c -> Import.start(StringArgumentType.getString(c, "folder")))))
				.then(Commands.literal("log").executes(c -> report(null)).then(Commands.argument("note", StringArgumentType.greedyString()).executes(c -> report(StringArgumentType.getString(c, "note"))))));
			e.getDispatcher().register(Commands.literal("flyspeed").executes(c -> {
				tell(Component.translatable("seedhorizon.flyspeed.now", times(Minecraft.getInstance().player.getAbilities().getFlyingSpeed() / USUAL)));
				return 1;
			}).then(Commands.literal("reset").executes(c -> fly(1))).then(Commands.argument("times", FloatArgumentType.floatArg(.1f, 100)).executes(c -> fly(FloatArgumentType.getFloat(c, "times")))));
		});
	}

	private static final float USUAL = .05f;
	private static String times(float n) { return String.format(Locale.ROOT, "%.1f", n).replaceAll("[.]0$", ""); }
	private static void tell(Component text) { Minecraft.getInstance().player.sendSystemMessage(text); }

	/** The server side of the own world keeps it: it lasts through portals, death and leaving. Other servers decide themselves. */
	private static int fly(float times) {
		var mc = Minecraft.getInstance();
		var server = mc.getSingleplayerServer();
		if (server == null) {
			tell(Component.translatable("seedhorizon.flyspeed.not_here"));
			return 0;
		}
		var id = mc.player.getUUID();
		server.execute(() -> {
			var p = server.getPlayerList().getPlayer(id);
			if (p == null) return;
			p.getAbilities().setFlyingSpeed(USUAL * times);
			p.onUpdateAbilities();
		});
		tell(Component.translatable("seedhorizon.flyspeed.set", times(times)));
		return 1;
	}

	/** Writes the problem report and tells the player where it is. A click opens it. */
	public static int report(String note) {
		try {
			var file = Journal.save(note);
			tell(Component.translatable("seedhorizon.log.saved", Component.literal(file.getFileName().toString()).withStyle(s -> s.withUnderlined(true).withClickEvent(new net.minecraft.network.chat.ClickEvent(net.minecraft.network.chat.ClickEvent.Action.OPEN_FILE, file.toString())))));
		} catch (Exception e) {
			LOG.warn("Could not write the problem report", e);
			tell(Component.translatable("seedhorizon.log.failed"));
		}
		return 1;
	}

	/** For the problem report. */
	static String card() { return String.join(", ", com.mojang.blaze3d.platform.GlUtil.getRenderer(), com.mojang.blaze3d.platform.GlUtil.getVendor(), com.mojang.blaze3d.platform.GlUtil.getOpenGLVersion()); }

	static String mods() { return net.neoforged.fml.ModList.get().getMods().stream().map(m -> m.getModId() + " " + m.getVersion()).sorted().collect(java.util.stream.Collectors.joining("\n")); }

	/** Behind the real chunks and before what one can see through. Everything has been drawn that hides land. */
	public static void render(net.minecraft.client.Camera camera, Matrix4f view, Matrix4f projection) {
		var mc = Minecraft.getInstance();
		follow(mc.level);
		Journal.frame(active() ? lods : null, camera.getPosition());
		if (lods == null || !Config.INSTANCE.enabled) return;
		long t0 = System.nanoTime();
		layout(level.dimensionType().hasSkyLight());
		var cam = camera.getPosition();
		double most = Math.min(LodRenderer.range(cam.y, level.getSeaLevel()), 1e8);
		if (shadersActive()) {
			view = dev.seedhorizon.compat.IrisDraw.view();
			projection = dev.seedhorizon.compat.IrisDraw.projection();
		}
		var state = new CameraRenderState(cam, view, projection, .05f, (float) LodRenderer.farPlane(most, cam.y));
		var seen = LodRenderer.view(level, state);
		lods.update(cam.x, cam.z, Math.min(most, LodRenderer.sightRange(seen)), seen);
		Pace.frame(!lods.busy() && lods.zoom() == 1, lods.roomy());
		double since = (System.nanoTime() - entered) / 1e9;
		if (filledAfter < 0 && lods.missing == 0) filledAfter = since;
		if (readyAfter < 0 && lods.unfinished == 0) {
			readyAfter = since;
			LOG.info("Distant terrain ready {} s after entering", "%.1f".formatted(since));
		}
		long t1 = System.nanoTime();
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
	private static boolean lit(LevelChunk chunk) { return level.getLightEngine().lightOnInSection(net.minecraft.core.SectionPos.of(chunk.getPos(), 0)); }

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

	/** Whether what the player sees is kept. */
	static boolean saves() { return Config.INSTANCE.saveExplored; }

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
			var pos = tag == null ? null : tag.getList("Pos", net.minecraft.nbt.Tag.TAG_DOUBLE);
			if (pos != null && pos.size() == 3)
				return new Start(null, Level.RESOURCE_KEY_CODEC.parse(net.minecraft.nbt.NbtOps.INSTANCE, tag.get("Dimension")).result().orElse(Level.OVERWORLD), pos.getDouble(0), pos.getDouble(1), pos.getDouble(2),
					tag.getList("Rotation", net.minecraft.nbt.Tag.TAG_FLOAT).getFloat(0), false);
			var spawn = server.getWorldData().overworldData().getSpawnPos();
			return new Start(null, Level.OVERWORLD, spawn.getX(), 100, spawn.getZ(), 0, true);
		}
	}

	private static void opened(ServerLevel l) {
		var server = l.getServer();
		if (server.isDedicatedServer() || !Config.INSTANCE.enabled) return;
		Warmup.stop();
		Rules.forget();
		var p = Start.of(server);
		if (!l.dimension().equals(p.dimension)) return;
		next = p.fresh && !server.getWorldData().overworldData().isInitialized() ? p.at(l, l.getChunkSource().randomState().sampler().findSpawnPosition()) : new Start(l, p.dimension, p.x, p.y, p.z, p.yaw, p.fresh);
	}

	private static volatile Start next;
	/** The world lods were opened for before the player got there. */
	private static ServerLevel early;

	private static void beforeFrame(Minecraft mc) {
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
			var spawn = data.getSpawnPos();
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
		if (Config.INSTANCE.saveExplored) flush(e);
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
		var server = pretendRemote ? null : Minecraft.getInstance().getSingleplayerServer();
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
		if (l == null) LodRenderer.forget();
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
		lods = new LodManager(terrain, explored, terrain == null ? null : new TileCache(directory(server, dimension), terrain.stamp()));
	}

	private static Path directory(MinecraftServer server, ResourceKey<Level> dimension) { return folder(server).resolve(Explored.fileName(dimension.location().toString())); }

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
		var there = Minecraft.getInstance().getCurrentServer();
		String world = server != null ? server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString() : there != null ? "server_" + there.ip : "unknown";
		var folder = FMLPaths.GAMEDIR.get().resolve("seedhorizon").resolve(Explored.fileName(world));
		if (server != null) WorldId.claim(server.getWorldPath(LevelResource.ROOT).normalize(), folder);
		return folder;
	}

	/** Only for tests: treats the own world like one on a server. */
	public static boolean pretendRemote;
	private static boolean remote;

	/** Also on while joining, or it would miss the first chunks. */
	private static void crack() {
		boolean own = !pretendRemote && Minecraft.getInstance().getSingleplayerServer() != null;
		SeedCracker.run((remote || level == null && !own) && Config.INSTANCE.enabled && Config.INSTANCE.findSeed && ServerSeed.wanted(), level);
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

	private static void saveAsync(Explored e) { Thread.ofVirtual().start(() -> e.save(Config.INSTANCE.saveExplored)); }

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
			var server = pretendRemote ? null : Minecraft.getInstance().getSingleplayerServer();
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
