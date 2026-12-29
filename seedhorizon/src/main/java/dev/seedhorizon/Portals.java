package dev.seedhorizon;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Util;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Nether portals one can look and walk through. In own worlds the game running there knows the other dimension. That part
 * belongs to its thread: it finds the portal next to the player and where it leads, and copies the blocks around there.
 * A server tells nothing of this, so there one can only look back to where one came from, and only if its seed is known.
 */
public final class Portals {
	/** Chunks around the far portal: loaded and drawn. Drawing needs the neighbours. */
	private static final int LOADED = 7, DRAWN = LOADED - 1;
	private static final double SEEN = 48, NEAR = 16;
	/** Only loads chunks, nothing lives in them. Runs out by itself. */
	private static final TicketType TICKET = new TicketType(200, TicketType.FLAG_LOADING);

	/** Colours and light of the other dimension. */
	record Air(Vector3f fog, float fogStart, float fogEnd, Vector3f sky, Vector3f blockTint, float skyFactor, Vector3f skyLight, Vector3f ambient, float rain, float thunder) {}

	/** From a portal here to one there. */
	static final class Link {
		final ResourceKey<Level> from, to;
		final Opening here, there;
		final PortalScene scene;
		/** The other dimension as the player left it, on servers. */
		final ClientLevel left;
		final Holder<DimensionType> type;
		final int sea;
		volatile Air air;

		Link(Level a, Opening here, Level b, Opening there) {
			left = b instanceof ClientLevel c ? c : null;
			from = a.dimension();
			to = b.dimension();
			type = b.dimensionTypeRegistration();
			sea = b.getSeaLevel();
			this.here = here;
			this.there = there;
			scene = new PortalScene(b, there, here.on(there), DRAWN);
			air = air(b, there.foot());
		}

		/** Good enough to replace the purple surface. */
		boolean ready() { return scene.nearDone; }
	}

	/** The portal to look through. Written by the game's own server, read by the renderer. */
	static volatile Link link;

	/** Any thread. The faces of a chunk's buildings without the surface of the portal one looks through, which must not be part of distant land either. */
	static int[] without(int[] faces, int x, int z) {
		var l = link;
		if (l == null || !wanted() || !l.here.touches(x, z) && !l.there.touches(x, z)) return faces;
		var out = new it.unimi.dsi.fastutil.ints.IntArrayList(faces.length);
		for (int i = 0; i < faces.length; i += 5) {
			int a = faces[i], b = faces[i + 1], y = faces[i + 2];
			double x0 = x + (a & 511) / 16.0, z0 = z + (a >> 9 & 511) / 16.0, y0 = ((y & 0xFFFF) - 32768) / 16.0, x1 = x + (b & 511) / 16.0, z1 = z + (b >> 9 & 511) / 16.0, y1 = ((y >>> 16) - 32768) / 16.0;
			if (!l.here.holds(x0, y0, z0, x1, y1, z1) && !l.there.holds(x0, y0, z0, x1, y1, z1)) out.addElements(out.size(), faces, i, 5);
		}
		return out.toIntArray();
	}

	/** The openings distant land was built without last. */
	private static Opening[] bare = {};

	/** Client, every tick: distant land around portals changes when one begins or stops looking through them. */
	static void remesh(LodManager lods) {
		var l = link;
		var now = l == null ? new Opening[0] : new Opening[]{l.here, l.there};
		if (java.util.Arrays.equals(now, bare)) return;
		if (lods != null) for (var all : new Opening[][]{bare, now}) for (var o : all) for (int i = 0; i < 2; i++) {
			int along = i * (o.width() - 1);
			lods.chunkChanged(o.corner().getX() + (o.alongX() ? along : 0) >> 4, o.corner().getZ() + (o.alongX() ? 0 : along) >> 4);
		}
		bare = now;
	}

	static void init() {
		ServerTickEvents.END_SERVER_TICK.register(Portals::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			drop();
			came = null;
		});
	}

	private static boolean wanted() { return Config.INSTANCE.enabled && Config.INSTANCE.portals; }

	/** Whether portal blocks are left out of chunks, because the view is drawn in their place. */
	public static boolean replaced() { return wanted() && own; }
	/** Whether the player is in a world of their own. */
	static volatile boolean own;
	/** Whether portals can show something at all. On servers they are quite ordinary ones without the seed. */
	static boolean shows() { return wanted() && (own || ServerSeed.lasting() != null); }

	/** The dimension the player is in on a server, the portal they were in last, and how many ticks ago. */
	private static ClientLevel now, before;
	private static Opening inside, behind;
	private static int since, tries;
	private static final ArrayDeque<ChunkPos> left = new ArrayDeque<>();

	/** On servers, every tick. */
	static void watch(Minecraft mc) {
		if (own || mc.level == null || mc.player == null || !shows()) {
			if (now != null && !own) drop();
			now = before = null;
			inside = null;
			left.clear();
			return;
		}
		if (mc.level != now) {
			drop();
			left.clear();
			before = now != null && now.dimension() != mc.level.dimension() ? now : null;
			// The server may have been faster than the last step into the portal.
			behind = before == null ? null : inside != null && since < 10 ? inside : near(before, last, 4);
			if (behind == null) before = null;
			inside = null;
			tries = 0;
			now = mc.level;
		}
		var at = last = mc.player.blockPosition();
		since++;
		if (now.getBlockState(at).is(Blocks.NETHER_PORTAL)) {
			if (inside == null || !inside.contains(at)) inside = Opening.at(now, at);
			since = 0;
		}
		if (before != null && link == null) {
			// The nearest portal is the one the player came out of.
			var near = inside != null ? inside : near(now, at, 3);
			if (near != null) {
				link = new Link(now, near, before, behind);
				left.addAll(around(behind));
			} else if (++tries > 200) before = null;
		}
		var l = link;
		if (l == null) return;
		for (int n = 0; n < 24 && !left.isEmpty(); n++) {
			var p = left.poll();
			var c = before.getChunkSource().getChunkNow(p.x(), p.z());
			if (c != null) l.scene.copy(c);
		}
		if (left.isEmpty()) before = null;
		if (mc.level.getGameTime() % 20 == 0 && now.hasChunk(l.here.corner().getX() >> 4, l.here.corner().getZ() >> 4) && !l.here.equals(Opening.at(now, l.here.corner()))) drop();
	}

	private static BlockPos last = BlockPos.ZERO;

	private static Opening near(ClientLevel l, BlockPos at, int r) {
		return BlockPos.betweenClosedStream(at.offset(-r, -r, -r), at.offset(r, r, r)).filter(p -> l.getBlockState(p).is(Blocks.NETHER_PORTAL)).map(BlockPos::immutable)
			.min(Comparator.comparingDouble(p -> p.distSqr(at))).map(p -> Opening.at(l, p)).orElse(null);
	}

	/** For tests. */
	public static String debug() {
		var l = link;
		return "shows " + shows() + " inside " + inside + " behind " + behind + " since " + since + " before " + (before != null) + " tries " + tries + " link " + (l == null ? null : l.here + " to " + l.there + " near " + l.scene.nearDone + " " + l.scene.state()) + " left " + left.size();
	}

	/** Near ones first. */
	private static ArrayList<ChunkPos> around(Opening o) {
		int cx = o.corner().getX() >> 4, cz = o.corner().getZ() >> 4;
		var all = new ArrayList<ChunkPos>();
		for (int z = -LOADED; z <= LOADED; z++) for (int x = -LOADED; x <= LOADED; x++) all.add(new ChunkPos(cx + x, cz + z));
		all.sort(Comparator.comparingInt(p -> (p.x() - cx) * (p.x() - cx) + (p.z() - cz) * (p.z() - cz)));
		return all;
	}

	private static void drop() {
		var l = link;
		link = null;
		search = null;
		if (l != null) l.scene.close();
		todo.clear();
	}

	private static final ArrayDeque<ChunkPos> todo = new ArrayDeque<>();

	private static void tick(MinecraftServer server) {
		if (server.isDedicatedServer() || SeedHorizon.pretendRemote) return;
		var profile = server.getSingleplayerProfile();
		ServerPlayer player = profile == null ? null : server.getPlayerList().getPlayer(profile.id());
		if (player == null || !wanted()) {
			if (link != null) drop();
			return;
		}
		var level = player.level();
		var c0 = came;
		came = null;
		if (c0 != null && c0.to == level.dimension()) back(server, level, c0);
		if (server.getTickCount() % 10 == 0) find(server, level, player);
		if (search != null) search.tick(player.position());
		var l = link;
		if (l == null) return;
		// The game would keep somebody who turns around at once from going back, as long as they touch the portal.
		if (player.isOnPortalCooldown() && replaces(level, player) && !l.here.contains(player.blockPosition())) player.setPortalCooldown(0);
		var far = server.getLevel(l.to);
		if (far == null) return;
		if (server.getTickCount() % 20 == 0) {
			l.air = air(far, l.there.foot());
			// Chunks must stay until all of them have been copied, and be there when the player steps through.
			far.getChunkSource().addTicketWithRadius(TICKET, ChunkPos.containing(l.there.corner()), LOADED);
		}
		for (int n = 0, tries = todo.size(); n < 24 && tries > 0; tries--) {
			var p = todo.poll();
			var c = far.getChunkSource().getChunkNow(p.x(), p.z());
			if (c == null) todo.add(p);
			else {
				l.scene.copy(c);
				n++;
			}
		}
	}

	private static void find(MinecraftServer server, ServerLevel level, ServerPlayer player) {
		var l = link;
		var pos = player.position();
		boolean stays = l != null && l.from == level.dimension() && l.here.distance(pos) < SEEN * 1.3 && l.here.equals(Opening.at(level, l.here.corner()));
		var best = level.getPoiManager().getInRange(t -> t.is(PoiTypes.NETHER_PORTAL), player.blockPosition(), (int) SEEN, PoiManager.Occupancy.ANY)
			.min(Comparator.comparingDouble(r -> r.getPos().distToCenterSqr(pos))).orElse(null);
		var here = best == null ? null : Opening.at(level, best.getPos());
		// Between two portals the nearer one has to be clearly nearer, or both would be loaded again and again.
		if (stays && (here == null || here.equals(l.here) || here.distance(pos) > l.here.distance(pos) - 3)) return;
		if (here == null) {
			if (l != null || search != null) drop();
			return;
		}
		if (search != null && search.here.equals(here) && search.level == level) return;
		if (level.dimension() != Level.OVERWORLD && level.dimension() != Level.NETHER) return;
		var far = server.getLevel(level.dimension() == Level.NETHER ? Level.OVERWORLD : Level.NETHER);
		if (far == null) return;
		search = new Search(level, here, far);
	}

	private static void connect(ServerLevel level, Opening here, ServerLevel far, Opening there) {
		drop();
		var made = new Link(level, here, far, there);
		todo.addAll(around(there));
		far.getChunkSource().addTicketWithRadius(TICKET, ChunkPos.containing(there.corner()), LOADED);
		link = made;
	}

	/** The portal the player just went through. Server thread. */
	private static Link came;

	/**
	 * The way back mostly leads to where one came from, and everything there is still loaded. So the view back is there at
	 * once, while the usual search makes sure that no other portal is nearer to the place the game looks at.
	 */
	private static void back(MinecraftServer server, ServerLevel level, Link l) {
		var far = server.getLevel(l.from);
		var here = Opening.at(level, l.there.corner());
		if (far == null || !l.there.equals(here) || !l.here.equals(Opening.at(far, l.here.corner()))) return;
		connect(level, here, far, l.here);
		search = new Search(level, here, far);
	}

	private static Search search;

	/**
	 * Finds the other side like the game does when somebody enters, or builds it. The game waits for all the chunks it needs,
	 * and everything stands still meanwhile. Here they are loaded in the background first.
	 */
	private static final class Search {
		private static final int PER_TICK = 16, ROOM = 2;
		final ServerLevel level, far;
		final Opening here;
		final BlockPos target;
		private final ArrayDeque<ChunkPos> places = new ArrayDeque<>();
		private final AtomicInteger open = new AtomicInteger();
		private boolean looked;
		private int age;

		Search(ServerLevel level, Opening here, ServerLevel far) {
			this.level = level;
			this.here = here;
			this.far = far;
			double scale = DimensionType.getTeleportationScale(level.dimensionType(), far.dimensionType());
			var foot = here.foot();
			target = far.getWorldBorder().clampToBounds(foot.x * scale, foot.y, foot.z * scale);
			int r = far.dimension() == Level.NETHER ? 1 : 8, cx = target.getX() >> 4, cz = target.getZ() >> 4;
			for (int z = -r; z <= r; z++) for (int x = -r; x <= r; x++) places.add(new ChunkPos(cx + x, cz + z));
		}

		void tick(Vec3 player) {
			if (age++ % 20 == 0) far.getChunkSource().addTicketWithRadius(TICKET, ChunkPos.containing(target), ROOM);
			var server = far.getServer();
			for (int n = 0; n < PER_TICK && !places.isEmpty(); n++) {
				var p = places.poll();
				open.incrementAndGet();
				// From another thread this does not wait. It also reads where portals are in that chunk.
				CompletableFuture.supplyAsync(() -> far.getChunkSource().getChunkFuture(p.x(), p.z(), ChunkStatus.EMPTY, true), Util.backgroundExecutor()).thenCompose(f -> f)
					.whenCompleteAsync((c, e) -> {
						open.decrementAndGet();
						if (e == null) far.getPoiManager().ensureLoadedAndValid(far, new BlockPos(p.x() * 16 + 8, 64, p.z() * 16 + 8), 0);
					}, server);
			}
			if (!places.isEmpty() || open.get() > 0) return;
			Opening there = null;
			if (!looked) {
				looked = true;
				there = far.getPortalForcer().findClosestPortalPosition(target, far.dimension() == Level.NETHER, far.getWorldBorder()).map(p -> Opening.at(far, p)).orElse(null);
			}
			if (there == null) {
				if (here.distance(player) > NEAR) return;
				for (int z = -ROOM; z <= ROOM; z++) for (int x = -ROOM; x <= ROOM; x++) if (far.getChunkSource().getChunkNow((target.getX() >> 4) + x, (target.getZ() >> 4) + z) == null) return;
				// Somebody may have been faster.
				there = far.getPortalForcer().findClosestPortalPosition(target, far.dimension() == Level.NETHER, far.getWorldBorder()).map(p -> Opening.at(far, p)).orElse(null);
				if (there == null) there = far.getPortalForcer().createPortal(target, here.axis()).map(r -> Opening.at(far, r.minCorner)).orElse(null);
			}
			var l = link;
			if (there != null && l != null && l.from == level.dimension() && l.here.equals(here) && l.there.equals(there)) search = null;
			else if (there != null) connect(level, here, far, there);
			else if (looked && here.distance(player) <= NEAR) search = null;
		}
	}

	private static Air air(Level l, Vec3 at) {
		var e = l.environmentAttributes();
		return new Air(copy(e.getValue(EnvironmentAttributes.FOG_COLOR, at, null)), e.getValue(EnvironmentAttributes.FOG_START_DISTANCE, at, null), e.getValue(EnvironmentAttributes.FOG_END_DISTANCE, at, null),
			copy(e.getValue(EnvironmentAttributes.SKY_COLOR, at, null)), copy(e.getValue(EnvironmentAttributes.BLOCK_LIGHT_TINT, at, null)), e.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at, null),
			copy(e.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at, null)), copy(e.getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, at, null)), l.getRainLevel(1), l.getThunderLevel(1));
	}

	private static Vector3f copy(Vector3fc v) { return new Vector3f(v); }

	/** Whether stepping into this portal block leads straight to the other side. */
	public static boolean opens(ServerLevel level, Entity who, BlockPos pos) { return replaces(level, who) && link instanceof Link l && l.here.contains(pos); }

	/** Ticks somebody has to stay in a portal. Where one walks through, touching it from beside does nothing: whoever just came out would be sent back. */
	public static int wait(int ticks, ServerLevel level, Entity who) {
		if (!replaces(level, who)) return ticks;
		if (opens(level, who, who.blockPosition())) return 0;
		var here = link instanceof Link l ? l.here : null;
		// Another portal close by is an ordinary one.
		boolean other = BlockPos.betweenClosedStream(who.getBoundingBox()).anyMatch(p -> level.getBlockState(p).is(Blocks.NETHER_PORTAL) && (here == null || !here.contains(p)));
		return other ? ticks : Integer.MAX_VALUE;
	}

	/** Whether the player walks through the portal in sight without waiting. */
	private static boolean replaces(ServerLevel level, Entity who) {
		var l = link;
		return wanted() && !SeedHorizon.pretendRemote && who instanceof ServerPlayer p && level.getServer().isSingleplayerOwner(p.nameAndId()) && l != null && l.from == level.dimension() && l.ready();
	}

	/** Puts the player exactly where the view through the portal was seen from. */
	public static TeleportTransition arrive(ServerLevel level, Entity who, BlockPos pos, TeleportTransition t) {
		// The game looks for the ground under the player once more in the same tick, there but at the place here. That would build a chunk nobody needs, while everything waits.
		if (t != null && t.newLevel() != level && who instanceof ServerPlayer && wanted()) who.mainSupportingBlockPos = java.util.Optional.empty();
		var l = link;
		if (t == null || !opens(level, who, pos) || !Minecraft.getInstance().isLocalServer()) return t;
		var far = level.getServer().getLevel(l.to);
		if (far == null || !l.there.equals(Opening.at(far, l.there.corner()))) return t;
		var p = l.here.to(l.there, who.position());
		// The frame there may be smaller.
		var foot = l.there.foot();
		double room = Math.max(0, l.there.width() / 2.0 - who.getBbWidth() / 2 - .001), y = Math.clamp(p.y, foot.y, Math.max(foot.y, foot.y + l.there.height() - who.getBbHeight()));
		p = l.there.alongX() ? new Vec3(Math.clamp(p.x, foot.x - room, foot.x + room), y, p.z) : new Vec3(p.x, y, Math.clamp(p.z, foot.z - room, foot.z + room));
		// Close to a wall there one stands in the middle of the portal.
		if (!far.noCollision(who, who.getDimensions(who.getPose()).makeBoundingBox(p))) {
			double d = l.there.side(p);
			p = l.there.alongX() ? p.add(0, 0, -d) : p.add(-d, 0, 0);
		}
		came = l;
		return new TeleportTransition(far, p, t.deltaMovement(), l.here.axis() == l.there.axis() ? 0 : 90, 0, t.relatives(), TeleportTransition.PLACE_PORTAL_TICKET);
	}
}
