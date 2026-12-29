package dev.seedhorizon;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

/**
 * What a chunk sees while the game decorates it: its own trees and plants, and its neighbours as they were before anything
 * grew there. The game shows it whatever happens to stand there already, so the same seed gives other trees when the
 * player comes from another side, and no preview can know them. Where two chunks want the same block, a fixed rule
 * decides. {@link Flora} follows the same rules.
 */
public final class FixedRegion extends WorldGenRegion {
	/** Blocks of structures beat all others, then solid ones, leaves and the rest; then the chunk they are in, then the first in x and z. */
	static final int STRUCTURE = 4, SOLID = 3, LEAVES = 2, REST = 1, NOTHING = 0;
	private static final AttachmentType<Log> LOG = AttachmentRegistry.createPersistent(Identifier.fromNamespaceAndPath("seedhorizon", "decorated"), Log.CODEC);
	private static final Heightmap.Types[] TYPES = Heightmap.Types.values();

	static void init() {}

	/** What decorating changed in a chunk. Only kept until all chunks that reach into it are done. */
	private static final class Log {
		static final Codec<Log> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.INT.fieldOf("done").forGetter(l -> l.done),
			BlockState.CODEC.listOf().fieldOf("states").forGetter(l -> l.states),
			Codec.INT_STREAM.fieldOf("blocks").forGetter(Log::pack)).apply(i, Log::new));

		/** One bit for each chunk around, see writer(). */
		int done;
		final List<BlockState> states;
		private final Reference2IntOpenHashMap<BlockState> ids = new Reference2IntOpenHashMap<>();
		/** Position in the chunk: state before << 8 | rank << 4 | chunk that set it. */
		final Int2IntOpenHashMap blocks = new Int2IntOpenHashMap();
		/** Highest and lowest changed block of each column. */
		final short[] top = new short[256], bottom = new short[256];

		Log(int done, List<BlockState> known, IntStream packed) {
			this.done = done;
			states = new ArrayList<>(known);
			for (int i = 0; i < states.size(); i++) ids.put(states.get(i), i);
			blocks.defaultReturnValue(-1);
			Arrays.fill(top, Short.MIN_VALUE);
			Arrays.fill(bottom, Short.MAX_VALUE);
			int[] a = packed.toArray();
			for (int i = 0; i + 1 < a.length; i += 2) if (a[i + 1] >>> 8 < states.size()) put(a[i], a[i + 1]);
		}

		synchronized IntStream pack() {
			int[] a = new int[blocks.size() * 2];
			int n = 0;
			for (var e : blocks.int2IntEntrySet()) {
				a[n++] = e.getIntKey();
				a[n++] = e.getIntValue();
			}
			return Arrays.stream(a);
		}

		static int key(BlockPos p) { return p.getX() & 15 | (p.getZ() & 15) << 4 | p.getY() + 4096 << 8; }

		void put(int key, int value) {
			blocks.put(key, value);
			int c = key & 255;
			top[c] = (short) Math.max(top[c], (key >> 8) - 4096);
			bottom[c] = (short) Math.min(bottom[c], (key >> 8) - 4096);
		}

		synchronized int get(BlockPos p) { return blocks.get(key(p)); }

		synchronized BlockState before(BlockPos p) {
			int v = blocks.get(key(p));
			return v < 0 ? null : states.get(v >> 8);
		}

		synchronized void begin(BlockPos p, BlockState before) {
			int id = ids.getOrDefault(before, -1);
			if (id < 0) {
				ids.put(before, id = states.size());
				states.add(before);
			}
			put(key(p), id << 8);
		}

		synchronized void won(BlockPos p, int rank, int writer) {
			int k = key(p);
			blocks.put(k, blocks.get(k) & ~255 | rank << 4 | writer);
		}
	}

	/** For tests: hears of everything placed while a chunk is decorated. */
	public interface Trace {
		void set(boolean real, int cx, int cz, BlockPos p, BlockState s);
		void look(boolean real, int cx, int cz, String what);
	}
	public static volatile Trace trace;

	private record Before(BlockState state, int claim, BlockEntity entity) {}

	private final int cx, cz;
	/** Null for chunks that are finished already, for example in a world made without this. */
	private final Log[] logs = new Log[9];
	private final Long2ObjectLinkedOpenHashMap<BlockState> own = new Long2ObjectLinkedOpenHashMap<>();
	private final Long2ObjectLinkedOpenHashMap<Before> others = new Long2ObjectLinkedOpenHashMap<>();
	private final LongOpenHashSet built = new LongOpenHashSet();
	/** Known heights + 1 of the 48x48 columns in reach, for each type; 0 is unknown. */
	private final int[][] heights = new int[TYPES.length][];
	private boolean structure;

	public FixedRegion(ServerLevel level, StaticCache2D<GenerationChunkHolder> cache, ChunkStep step, ChunkAccess center) {
		super(level, cache, step, center);
		cx = center.getPos().x();
		cz = center.getPos().z();
		for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
			ChunkAccess c = getChunk(cx + x, cz + z);
			if (!(c instanceof ProtoChunk)) continue;
			var target = (AttachmentTarget) c;
			Log log = target.getAttached(LOG);
			if (log == null && !c.getPersistedStatus().isOrAfter(ChunkStatus.FEATURES)) target.setAttached(LOG, log = new Log(0, List.of(), IntStream.empty()));
			logs[(x + 1) * 3 + z + 1] = log;
		}
	}

	/** Index of a chunk as seen from one next to it, in the order in which equal claims win. */
	static int writer(int dx, int dz) { return (dx + 1) * 3 + dz + 1; }

	/** Higher wins. Zero for untouched blocks. */
	static int claim(int rank, int writer) { return rank == NOTHING ? 0 : rank << 5 | (writer == 4 ? 16 : 9 - writer); }

	static int rank(BlockState s) { return s.getBlock() instanceof LeavesBlock ? LEAVES : Heightmap.Types.OCEAN_FLOOR.isOpaque().test(s) ? SOLID : REST; }

	private Log log(int x, int z) {
		int dx = (x >> 4) - cx, dz = (z >> 4) - cz;
		return dx < -1 || dz < -1 || dx > 1 || dz > 1 ? null : logs[writer(dx, dz)];
	}

	/** Set while the game places houses and the like, which no neighbour's tree may damage. */
	public void structure(boolean on) { structure = on; }

	@Override public BlockState getBlockState(BlockPos p) {
		Log log = log(p.getX(), p.getZ());
		if (log != null) {
			// Nearly all of the ground has nothing in it that changed. What this chunk set itself is in the log as well.
			int c = p.getX() & 15 | (p.getZ() & 15) << 4, y = p.getY();
			if (y <= log.top[c] && y >= log.bottom[c]) {
				BlockState s = own.get(p.asLong());
				if (s != null || (s = log.before(p)) != null) return s;
			}
		}
		return super.getBlockState(p);
	}

	@Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }

	@Override public BlockEntity getBlockEntity(BlockPos p) {
		Log log = log(p.getX(), p.getZ());
		// Not if it belongs to a neighbour.
		return log == null || own.containsKey(p.asLong()) && getChunk(p).getBlockState(p) == own.get(p.asLong()) ? super.getBlockEntity(p) : null;
	}

	@Override public boolean setBlock(BlockPos p, BlockState s, int flags, int limit) {
		if (trace != null) trace.set(true, cx, cz, p, s);
		Log log = log(p.getX(), p.getZ());
		if (log == null || isOutsideBuildHeight(p)) return super.setBlock(p, s, flags, limit);
		if (!ensureCanWrite(p)) return false;
		long k = p.asLong();
		Before b = others.get(k);
		if (!own.containsKey(k)) {
			BlockState now = getChunk(p).getBlockState(p);
			int v = log.get(p);
			if (v < 0) log.begin(p.immutable(), now);
			else if ((v >> 4 & 15) != NOTHING) others.put(k, b = new Before(now, claim(v >> 4 & 15, v & 15), now.hasBlockEntity() ? super.getBlockEntity(p) : null));
		}
		own.put(k, s);
		if (structure) built.add(k);
		int i = (p.getZ() - (cz - 1) * 16) * 48 + p.getX() - (cx - 1) * 16;
		for (int[] h : heights) if (h != null) h[i] = 0;
		// Keeps a neighbour's house with all that is in it.
		if (b != null && b.claim >> 5 == STRUCTURE) return true;
		return super.setBlock(p, s, flags, limit);
	}

	@Override public int getHeight(Heightmap.Types type, int x, int z) {
		int y = height(type, x, z);
		if (trace != null) trace.look(true, cx, cz, type + " " + (x - cx * 16) + "," + y + "," + (z - cz * 16));
		return y;
	}

	private int height(Heightmap.Types type, int x, int z) {
		Log log = log(x, z);
		int top = log == null ? 0 : log.top[x & 15 | (z & 15) << 4];
		if (log == null || top == Short.MIN_VALUE) return super.getHeight(type, x, z);
		int[] h = heights[type.ordinal()];
		if (h == null) h = heights[type.ordinal()] = new int[48 * 48];
		int i = (z - (cz - 1) * 16) * 48 + x - (cx - 1) * 16;
		if (h[i] != 0) return h[i] + getMinY() - 1;
		// The ones for terrain do not count anything that grew.
		boolean bare = type == Heightmap.Types.WORLD_SURFACE_WG || type == Heightmap.Types.OCEAN_FLOOR_WG;
		var p = new BlockPos.MutableBlockPos();
		int y = Math.max(super.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, top);
		for (; y >= getMinY(); y--) {
			BlockState s = null;
			p.set(x, y, z);
			if (bare) s = log.before(p);
			if (type.isOpaque().test(s != null ? s : bare ? getChunk(p).getBlockState(p) : getBlockState(p))) break;
		}
		h[i] = y + 1 - getMinY() + 1;
		return y + 1;
	}

	/** Settles who gets the blocks that more than one chunk wanted. */
	public void finish() {
		structure = false;
		snow();
		var p = new BlockPos.MutableBlockPos();
		for (var e : own.long2ObjectEntrySet()) {
			long k = e.getLongKey();
			p.set(k);
			int dx = cx - (p.getX() >> 4), dz = cz - (p.getZ() >> 4);
			Log log = log(p.getX(), p.getZ());
			int rank = built.contains(k) ? STRUCTURE : e.getValue() == log.before(p) ? NOTHING : rank(e.getValue());
			Before b = others.get(k);
			if (b == null || claim(rank, writer(dx, dz)) > b.claim) log.won(p, rank, writer(dx, dz));
			else if (getChunk(p).getBlockState(p) != b.state) {
				super.setBlock(p.immutable(), b.state, 2, 0);
				if (b.entity != null) getChunk(p).setBlockEntity(b.entity);
			}
		}
		for (int z = -1; z <= 1; z++) for (int x = -1; x <= 1; x++) {
			Log log = logs[writer(x, z)];
			if (log == null) continue;
			ChunkAccess c = getChunk(cx + x, cz + z);
			synchronized (log) { log.done |= 1 << writer(-x, -z); }
			if (log.done == 511) ((AttachmentTarget) c).removeAttached(LOG);
			c.markUnsaved();
		}
	}

	/** Chunks only let it snow on themselves, which would leave the parts of trees beyond their border green. */
	private void snow() {
		if (!getLevel().dimensionType().hasSkyLight()) return;
		var columns = new LongOpenHashSet();
		for (var e : own.long2ObjectEntrySet()) if (e.getValue().getBlock() instanceof LeavesBlock) {
			int x = BlockPos.getX(e.getLongKey()), z = BlockPos.getZ(e.getLongKey());
			if (x >> 4 != cx || z >> 4 != cz) columns.add(Shared.key(x, z));
		}
		var p = new BlockPos.MutableBlockPos();
		for (long c : columns) {
			int x = (int) (c >> 32), z = (int) c;
			p.set(x, getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
			if (own.get(BlockPos.asLong(x, p.getY() - 1, z)) instanceof BlockState s && s.getBlock() instanceof LeavesBlock && getBiome(p).value().shouldSnow(this, p)) setBlock(p.immutable(), Blocks.SNOW.defaultBlockState(), 2, 0);
		}
	}

}
