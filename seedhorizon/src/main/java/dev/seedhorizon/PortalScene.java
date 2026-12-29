package dev.seedhorizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** The blocks around the far side of a portal, copied from the game's own server and built with the models and the light of real chunks. */
final class PortalScene implements BlockAndTintGetter {
	static final VertexFormat FORMAT = VertexFormat.builder(0).addAttribute("Position", GpuFormat.RGB32_FLOAT)
		.addAttribute("Color", GpuFormat.RGBA8_UNORM).addAttribute("UV0", GpuFormat.RG32_FLOAT).addAttribute("UV2", GpuFormat.RG16_SINT).build();
	private static final int BYTES = 28;
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	private record Chunk(PalettedContainer<BlockState>[] states, PalettedContainerRO<Holder<Biome>>[] biomes, DataLayer[] sky, DataLayer[] lamp, int lowest) {}

	/** Part of the scene on the graphics card. Vertices count from the section's corner. */
	static final class Section {
		final int x, y, z;
		GpuBuffer solid, clear;
		int solidQuads, clearQuads;
		/** Where the plane of the portal divides a section, it has a part before (-1), one within (0) and one behind (1) that row of blocks. 0 is always drawn. */
		final int side;
		/** Since when the real blocks are there, after stepping through. */
		long real;
		/** On their way to the graphics card. */
		private ByteBuffer solidBytes, clearBytes;
		Section(int x, int y, int z, int side) { this.x = x; this.y = y; this.z = z; this.side = side; }
	}

	/** Bytes of all scenes on the graphics card. */
	static long onCard;

	/** parts: empty if there is nothing in the section. */
	private record Built(Round round, long chunk, List<Section> parts) {}

	/** Building everything once, for the vertex format wanted at that time. layout: null without a shader pack. */
	private static final class Round {
		final Mesher.Layout layout;
		/** Parts each chunk still waits for. */
		final ConcurrentHashMap<Long, AtomicInteger> waiting = new ConcurrentHashMap<>();
		final AtomicInteger openNear = new AtomicInteger(1), asked = new AtomicInteger();
		Round(Mesher.Layout layout) { this.layout = layout; }
	}

	/** What the shader pack in use wants, or null. Set every frame. */
	static volatile Mesher.Layout style;
	private volatile Round round = new Round(style);

	final Opening portal;
	/** The opening one looks through, as it lies over the far portal. */
	private final Opening window;
	private final int cx, cz, drawn, minY, height;
	private final boolean sky;
	private final CardinalLighting shade;
	private final LevelLightEngine engine;
	private final ConcurrentHashMap<Long, Chunk> chunks = new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
	/** Render thread. */
	final List<Section> sections = new ArrayList<>();
	/** Chunks drawn completely. Render thread. */
	private final LongOpenHashSet complete = new LongOpenHashSet();
	volatile boolean closed, nearDone;
	/** When it could be seen first, for fading in. */
	long shownAt;

	PortalScene(Level level, Opening portal, Opening window, int drawn) {
		this.window = window;
		this.portal = portal;
		this.drawn = drawn;
		cx = portal.corner().getX() >> 4;
		cz = portal.corner().getZ() >> 4;
		minY = level.getMinY();
		height = level.getHeight();
		sky = level.dimensionType().hasSkyLight();
		shade = level.dimensionType().cardinalLightType().get();
		engine = level.getLightEngine();
	}

	/** Server thread, which must not wait for this. */
	void copy(LevelChunk c) {
		int dx = c.getPos().x() - cx, dz = c.getPos().z() - cz;
		WORKERS.execute(new Job(dx * dx + dz * dz - 1e9, () -> {
			for (int tries = 0; !closed; tries++) try {
				copyNow(c);
				return;
			} catch (RuntimeException e) {
				// Somebody changed the chunk at that very moment.
				if (tries == 3) {
					SeedHorizon.LOG.warn("Could not copy a chunk of the other dimension", e);
					return;
				}
			}
		}));
	}

	@SuppressWarnings("unchecked")
	private void copyNow(LevelChunk c) {
		var from = c.getSections();
		int n = from.length;
		var out = new Chunk(new PalettedContainer[n], new PalettedContainerRO[n], new DataLayer[n], new DataLayer[n], lowest(c));
		for (int i = 0; i < n; i++) {
			if (!from[i].hasOnlyAir()) out.states[i] = from[i].getStates().copy();
			out.biomes[i] = from[i].getBiomes();
			var p = SectionPos.of(c.getPos().x(), (minY >> 4) + i, c.getPos().z());
			out.sky[i] = light(LightLayer.SKY, p);
			out.lamp[i] = light(LightLayer.BLOCK, p);
		}
		int x = c.getPos().x(), z = c.getPos().z();
		chunks.put(ChunkPos.pack(x, z), out);
		for (int b = z - 1; b <= z + 1; b++) for (int a = x - 1; a <= x + 1; a++) if (Math.max(Math.abs(a - cx), Math.abs(b - cz)) <= drawn && around(a, b)) ask(round, a, b);
	}

	String state() { return chunks.size() + " chunks, " + sections.size() + " parts, asked " + round.asked + ", open " + round.openNear; }

	private static int lowest(LevelChunk c) {
		int low = Integer.MAX_VALUE;
		for (int i = 0; i < 256; i += 5) low = Math.min(low, c.getHeight(Heightmap.Types.OCEAN_FLOOR, i & 15, i >> 4));
		return low;
	}

	private DataLayer light(LightLayer type, SectionPos pos) {
		var l = engine.getLayerListener(type);
		var d = l.getDataLayerData(pos);
		return d != null ? d.copy() : new DataLayer(l.getLightValue(pos.center()));
	}

	private boolean around(int x, int z) {
		for (int b = z - 1; b <= z + 1; b++) for (int a = x - 1; a <= x + 1; a++) if (!chunks.containsKey(ChunkPos.pack(a, b))) return false;
		return true;
	}

	/** Orders all sections of a chunk whose neighbours are known by now. */
	private void ask(Round r, int x, int z) {
		var c = chunks.get(ChunkPos.pack(x, z));
		int py = portal.corner().getY() + 1, far = Math.max(Math.abs(x - cx), Math.abs(z - cz));
		long key = ChunkPos.pack(x, z);
		var parts = new AtomicInteger(1);
		// Two neighbours may arrive at the same time.
		if (r.waiting.putIfAbsent(key, parts) != null) return;
		for (int i = 0; i < c.states.length; i++) {
			if (c.states[i] == null) continue;
			int y = minY + i * 16;
			// Deep under the ground of the overworld there is nothing to see from the portal.
			if (sky && y + 16 < Math.min(py - 32, c.lowest - 16)) continue;
			double dx = x * 16 + 8 - portal.foot().x, dy = y + 8 - py, dz = z * 16 + 8 - portal.foot().z;
			boolean near = far <= 2 && Math.abs(dy) < 48;
			parts.incrementAndGet();
			if (near) r.openNear.incrementAndGet();
			int ay = y;
			WORKERS.execute(new Job(dx * dx + dy * dy + dz * dz, () -> {
				try {
					// Until these are there the portal shows nothing at all.
					Thread.currentThread().setPriority(near ? Thread.NORM_PRIORITY : Thread.MIN_PRIORITY);
					if (!closed && round == r) build(r, x * 16, ay, z * 16);
				} catch (Throwable t) {
					SeedHorizon.LOG.error("Could not show a part of the other dimension", t);
				} finally {
					if (near) r.openNear.decrementAndGet();
				}
			}));
		}
		built.add(new Built(r, key, List.of()));
		// The first entry stands for chunks that have not arrived yet.
		if (far <= 2 && r.asked.incrementAndGet() == 25) r.openNear.decrementAndGet();
	}

	private static final java.util.concurrent.atomic.AtomicLong NUMBER = new java.util.concurrent.atomic.AtomicLong();

	private record Job(double order, long number, Runnable work) implements Runnable, Comparable<Job> {
		Job(double order, Runnable work) { this(order, NUMBER.getAndIncrement(), work); }
		@Override public void run() { work.run(); }
		@Override public int compareTo(Job o) { return order != o.order ? Double.compare(order, o.order) : Long.compare(number, o.number); }
	}

	private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(threads(), threads(), 5, TimeUnit.SECONDS, new Line(), r -> {
		var t = new Thread(r, "SeedHorizon portal");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	static { WORKERS.allowCoreThreadTimeOut(true); }

	private static int threads() { return Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 6); }

	// ---- worker threads

	private static final class Buffer {
		ByteBuffer b = MemoryUtil.memAlloc(1 << 14);
		final Pack pack;
		Buffer(Pack pack) { this.pack = pack; }

		void vertex(float x, float y, float z, int argb, int shade, float u, float v, int light) {
			if (pack != null) {
				if (b.remaining() < pack.stride * 4) b = MemoryUtil.memRealloc(b, b.capacity() * 2);
				pack.vertex(b, x, y, z, argb, shade, u, v, light);
				return;
			}
			if (b.remaining() < BYTES) b = MemoryUtil.memRealloc(b, b.capacity() * 2);
			b.putFloat(x).putFloat(y).putFloat(z);
			b.put((byte) ((argb >> 16 & 255) * shade / 255)).put((byte) ((argb >> 8 & 255) * shade / 255)).put((byte) ((argb & 255) * shade / 255)).put((byte) (argb >>> 24));
			b.putFloat(u).putFloat(v).putShort((short) (light & 255)).putShort((short) (light >> 16 & 255));
		}

		ByteBuffer done() {
			if (b.position() == 0) {
				MemoryUtil.memFree(b);
				return null;
			}
			return b.flip();
		}
	}

	/** The much bigger vertices of shader packs, which are only known once all four corners are. */
	private static final class Pack {
		final Mesher.Layout layout;
		final int stride, pos, col, uv, light, nor, ent, mid, tan, midBlock;
		private final float[] p = new float[12], t = new float[8];
		private final int[] c = new int[4], l = new int[4];
		private int n;
		/** The block being written: what it is to the pack, whether a fluid, and its place in the section. */
		int material, fluid, glow;
		float bx, by, bz;

		Pack(Mesher.Layout layout) {
			this.layout = layout;
			var f = layout.format();
			stride = f.getVertexSize();
			pos = Mesher.off(f, "Position"); col = Mesher.off(f, "Color"); uv = Mesher.off(f, "UV0"); light = Mesher.off(f, "UV2"); nor = Mesher.off(f, "Normal");
			ent = Mesher.off(f, "mc_Entity"); mid = Mesher.off(f, "mc_midTexCoord"); tan = Mesher.off(f, "at_tangent"); midBlock = Mesher.off(f, "at_midBlock");
		}

		void block(BlockState s, boolean fluid, int x, int y, int z) {
			material = layout.materialId().applyAsInt(s);
			this.fluid = fluid ? 1 : -1;
			glow = s.getLightEmission();
			bx = x + .5f;
			by = y + .5f;
			bz = z + .5f;
		}

		void vertex(ByteBuffer b, float x, float y, float z, int argb, int shade, float u, float v, int lit) {
			p[n * 3] = x;
			p[n * 3 + 1] = y;
			p[n * 3 + 2] = z;
			t[n * 2] = u;
			t[n * 2 + 1] = v;
			c[n] = (argb >> 16 & 255) * shade / 255 | (argb >> 8 & 255) * shade / 255 << 8 | (argb & 255) * shade / 255 << 16 | argb & 0xFF000000;
			l[n] = lit;
			if (++n < 4) return;
			n = 0;
			// The diagonals also work for quads with two corners in one place.
			float ax = p[6] - p[0], ay = p[7] - p[1], az = p[8] - p[2], cx = p[9] - p[3], cy = p[10] - p[4], cz = p[11] - p[5];
			var normal = new Vector3f(ay * cz - az * cy, az * cx - ax * cz, ax * cy - ay * cx).normalize();
			float e1x = p[3] - p[0], e1y = p[4] - p[1], e1z = p[5] - p[2], u1 = t[2] - t[0], v1 = t[3] - t[1], u2 = t[4] - t[0], v2 = t[5] - t[1], d = u1 * v2 - u2 * v1, f = d == 0 ? 1 : 1 / d;
			var along = new Vector3f(f * (v2 * e1x - v1 * ax), f * (v2 * e1y - v1 * ay), f * (v2 * e1z - v1 * az)).normalize();
			var down = new Vector3f(f * (u1 * ax - u2 * e1x), f * (u1 * ay - u2 * e1y), f * (u1 * az - u2 * e1z));
			float hand = down.dot(new Vector3f(along).cross(normal)) < 0 ? -1 : 1, mu = (t[0] + t[2] + t[4] + t[6]) / 4, mv = (t[1] + t[3] + t[5] + t[7]) / 4;
			for (int i = 0; i < 4; i++) {
				int o = b.position();
				b.putFloat(o + pos, p[i * 3]).putFloat(o + pos + 4, p[i * 3 + 1]).putFloat(o + pos + 8, p[i * 3 + 2]).putInt(o + col, c[i]).putFloat(o + uv, t[i * 2]).putFloat(o + uv + 4, t[i * 2 + 1]);
				if (light >= 0) b.putShort(o + light, (short) (l[i] & 255)).putShort(o + light + 2, (short) (l[i] >> 16 & 255));
				if (nor >= 0) b.putInt(o + nor, bytes(normal.x, normal.y, normal.z, 0));
				if (ent >= 0) b.putShort(o + ent, (short) material).putShort(o + ent + 2, (short) fluid);
				if (mid >= 0) b.putFloat(o + mid, mu).putFloat(o + mid + 4, mv);
				if (tan >= 0) b.putInt(o + tan, bytes(along.x, along.y, along.z, hand));
				if (midBlock >= 0) b.putInt(o + midBlock, (int) ((bx - p[i * 3]) * 64) & 255 | ((int) ((by - p[i * 3 + 1]) * 64) & 255) << 8 | ((int) ((bz - p[i * 3 + 2]) * 64) & 255) << 16 | glow << 24);
				b.position(o + stride);
			}
		}

		/** Something without a direction becomes 0. */
		private static int bytes(float x, float y, float z, float w) { return (int) (x * 127) & 255 | ((int) (y * 127) & 255) << 8 | ((int) (z * 127) & 255) << 16 | ((int) (w * 127) & 255) << 24; }
	}

	private void build(Round round, int x0, int y0, int z0) {
		var mc = Minecraft.getInstance();
		var colors = mc.getBlockColors();
		var models = mc.getModelManager().getBlockStateModelSet();
		var pack = round.layout == null ? null : new Pack(round.layout);
		boolean alongX = portal.alongX();
		int row = alongX ? portal.corner().getZ() - z0 : portal.corner().getX() - x0;
		// Before, within and behind the row of blocks the portal is in.
		var solids = new Buffer[3];
		var clears = new Buffer[3];
		SHADED.set(pack != null && !pack.layout.shade());
		BlockModelLighter.enableCaching();
		try {
			var blocks = new ModelBlockRenderer(mc.options.ambientOcclusion().get(), true, colors);
			var fluids = new FluidRenderer(mc.getModelManager().getFluidStateModelSet());
			var pos = new BlockPos.MutableBlockPos();
			for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
				BlockState s = getBlockState(pos.set(x0 + x, y0 + y, z0 + z));
				if (s.isAir()) continue;
				int side = row < 0 || row > 15 ? 1 : Integer.signum((alongX ? z : x) - row) + 1;
				if (solids[side] == null) {
					solids[side] = new Buffer(pack);
					clears[side] = new Buffer(pack);
				}
				Buffer solid = solids[side], clear = clears[side];
				var fluid = s.getFluidState();
				// Fluids already count from the corner of their section.
				if (pack != null && !fluid.isEmpty()) pack.block(fluid.createLegacyBlock(), true, x, y, z);
				if (!fluid.isEmpty()) fluids.tesselate(this, pos, (layer, fx, fy, fz, q, color, shade, light) -> {
					var out = layer == ChunkSectionLayer.TRANSLUCENT ? clear : solid;
					for (int i = 0; i < 4; i++) {
						var p = q.position(i);
						long uv = q.packedUV(i);
						out.vertex(fx + p.x(), fy + p.y(), fz + p.z(), color, shade, UVPair.unpackU(uv), UVPair.unpackV(uv), light);
					}
				}, s, fluid);
				// The surface of the far portal itself would be in the way.
				if (s.getRenderShape() != RenderShape.MODEL || s.is(Blocks.NETHER_PORTAL)) continue;
				if (pack != null) pack.block(s, false, x, y, z);
				blocks.tesselateBlock((qx, qy, qz, q, light) -> put(q.materialInfo().layer() == ChunkSectionLayer.TRANSLUCENT ? clear : solid, qx, qy, qz, q, light), x, y, z, this, pos, s, models.get(s), s.getSeed(pos));
			}
		} finally {
			BlockModelLighter.clearCache();
			TINTS.get().clear();
			var parts = new ArrayList<Section>();
			for (int i = 0; i < 3; i++) {
				if (solids[i] == null) continue;
				var part = new Section(x0, y0, z0, i - 1);
				part.solidBytes = solids[i].done();
				part.clearBytes = clears[i].done();
				if (part.solidBytes != null || part.clearBytes != null) parts.add(part);
			}
			built.add(new Built(round, ChunkPos.pack(x0 >> 4, z0 >> 4), parts));
			// Nobody would take it any more.
			if (closed) drain();
		}
	}

	private static void put(Buffer out, float x, float y, float z, BakedQuad q, com.mojang.blaze3d.vertex.QuadInstance light) {
		int glow = q.materialInfo().lightEmission();
		for (int i = 0; i < 4; i++) {
			var p = q.position(i);
			long uv = q.packedUV(i);
			out.vertex(x + p.x(), y + p.y(), z + p.z(), light.getColor(), light.getBrightness(i) & 255, UVPair.unpackU(uv), UVPair.unpackV(uv), light.getLightCoordsWithEmission(i, glow));
		}
	}

	// ---- what the game's block renderers ask for

	private Chunk chunk(int x, int z) { return chunks.get(ChunkPos.pack(x >> 4, z >> 4)); }

	/** The row of blocks both portals are in shows the frame of the near one: 0 elsewhere, 1 its opening, 2 the frame around it. */
	private int seam(BlockPos p) {
		var c = window.corner();
		if (window.alongX() ? p.getZ() != c.getZ() : p.getX() != c.getX()) return 0;
		int a = window.alongX() ? p.getX() - c.getX() : p.getZ() - c.getZ(), y = p.getY() - c.getY();
		boolean across = a >= 0 && a < window.width(), up = y >= 0 && y < window.height();
		return across && up ? 1 : across && y >= -1 && y <= window.height() || up && a >= -1 && a <= window.width() ? 2 : 0;
	}

	@Override public BlockState getBlockState(BlockPos p) {
		int seam = seam(p);
		if (seam > 0) return seam == 1 ? AIR : Blocks.OBSIDIAN.defaultBlockState();
		int i = p.getY() - minY >> 4;
		var c = chunk(p.getX(), p.getZ());
		if (c == null || i < 0 || i >= c.states.length || c.states[i] == null) return AIR;
		return c.states[i].get(p.getX() & 15, p.getY() & 15, p.getZ() & 15);
	}
	@Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
	@Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
	@Override public int getHeight() { return height; }
	@Override public int getMinY() { return minY; }
	/** Whether the thread builds for a pack that shades the sides of blocks itself. */
	private static final ThreadLocal<Boolean> SHADED = ThreadLocal.withInitial(() -> false);
	private static final CardinalLighting EVEN = new CardinalLighting(1, 1, 1, 1, 1, 1);
	@Override public CardinalLighting cardinalLighting() { return SHADED.get() ? EVEN : shade; }

	/** By quarters of blocks, or null if unknown. */
	/** In quarters of blocks, as 26.3 asks. Later versions ask for blocks. */
	Holder<Biome> biome(int x, int y, int z) {
		var c = chunks.get(ChunkPos.pack(x >> 2, z >> 2));
		return c == null ? null : c.biomes[Math.clamp((y << 2) - minY >> 4, 0, c.biomes.length - 1)].get(x & 3, y & 3, z & 3);
	}
	@Override public LevelLightEngine getLightEngine() { return engine; }
	@Override public int getBrightness(LightLayer type, BlockPos p) {
		// Where the frame of a smaller portal is left out it is as bright as in that portal.
		if (seam(p) == 1) {
			var c = portal.corner();
			int x = p.getX(), z = p.getZ();
			p = portal.alongX() ? new BlockPos(Math.clamp(x, c.getX(), c.getX() + portal.width() - 1), Math.clamp(p.getY(), c.getY(), c.getY() + portal.height() - 1), z)
				: new BlockPos(x, Math.clamp(p.getY(), c.getY(), c.getY() + portal.height() - 1), Math.clamp(z, c.getZ(), c.getZ() + portal.width() - 1));
		}
		int i = p.getY() - minY >> 4;
		var c = chunk(p.getX(), p.getZ());
		if (c == null || i >= c.sky.length) return type == LightLayer.SKY && sky ? 15 : 0;
		return i < 0 ? 0 : (type == LightLayer.SKY ? c.sky : c.lamp)[i].get(p.getX() & 15, p.getY() & 15, p.getZ() & 15);
	}
	@Override public int getRawBrightness(BlockPos p, int darker) { return Math.max(getBrightness(LightLayer.BLOCK, p), getBrightness(LightLayer.SKY, p) - darker); }

	private static final ThreadLocal<Long2IntOpenHashMap> TINTS = ThreadLocal.withInitial(Long2IntOpenHashMap::new);

	/** Averaged over 5 x 5 blocks like in the game. */
	@Override public int getBlockTint(BlockPos p, ColorResolver r) {
		var known = TINTS.get();
		long key = p.asLong() * 31 ^ System.identityHashCode(r);
		int v = known.getOrDefault(key, 0);
		if (v != 0) return v;
		int red = 0, green = 0, blue = 0, n = 0, i = Math.clamp(p.getY() - minY >> 4, 0, (height >> 4) - 1);
		for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
			int x = p.getX() + dx, z = p.getZ() + dz;
			var c = chunk(x, z);
			if (c == null) continue;
			int col = r.getColor(c.biomes[i].get(x >> 2 & 3, p.getY() >> 2 & 3, z >> 2 & 3).value(), x, z);
			red += col >> 16 & 255;
			green += col >> 8 & 255;
			blue += col & 255;
			n++;
		}
		v = n == 0 ? -1 : 0xFF000000 | red / n << 16 | green / n << 8 | blue / n;
		known.put(key, v);
		return v;
	}

	// ---- render thread

	/** Sends finished parts to the graphics card, a few megabytes per frame. */
	void upload() {
		if (closed) {
			free();
			return;
		}
		if (!fits()) {
			// Another pack, or none any more.
			var next = round = new Round(style);
			drop();
			complete.clear();
			nearDone = false;
			shownAt = 0;
			WORKERS.execute(new Job(-1e9, () -> {
				for (long k : chunks.keySet()) {
					int x = ChunkPos.getX(k), z = ChunkPos.getZ(k);
					if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= drawn && around(x, z)) ask(next, x, z);
				}
			}));
		}
		var r = round;
		int size = r.layout == null ? BYTES : r.layout.format().getVertexSize();
		boolean all = r.openNear.get() == 0;
		long left = 8 << 20, until = System.nanoTime() + 1_500_000;
		Built b;
		var device = RenderSystem.getDevice();
		while (left > 0 && System.nanoTime() < until && (b = built.poll()) != null) {
			if (b.round == r) {
				if (r.waiting.get(b.chunk).decrementAndGet() == 0) complete.add(b.chunk);
				for (var s : b.parts) {
					if (s.solidBytes != null) {
						left -= s.solidBytes.remaining();
						onCard += s.solidBytes.remaining();
						s.solidQuads = s.solidBytes.remaining() / size / 4;
						s.solid = device.createBuffer(() -> "SeedHorizon portal", GpuBuffer.USAGE_VERTEX, s.solidBytes);
					}
					if (s.clearBytes != null) {
						left -= s.clearBytes.remaining();
						onCard += s.clearBytes.remaining();
						s.clearQuads = s.clearBytes.remaining() / size / 4;
						s.clear = device.createBuffer(() -> "SeedHorizon portal", GpuBuffer.USAGE_VERTEX, s.clearBytes);
					}
					sections.add(s);
				}
			}
			discard(b);
		}
		if (all && built.isEmpty()) nearDone = true;
	}

	private static void discard(Built b) {
		for (var s : b.parts) {
			if (s.solidBytes != null) MemoryUtil.memFree(s.solidBytes);
			if (s.clearBytes != null) MemoryUtil.memFree(s.clearBytes);
			s.solidBytes = s.clearBytes = null;
		}
	}

	/** Whether what is on the graphics card fits the pack in use, or none. */
	boolean fits() { return java.util.Objects.equals(style, round.layout); }

	boolean complete(int x, int z) { return complete.contains(ChunkPos.pack(x, z)); }

	boolean portalIn(int x, int z, int size) {
		var c = portal.corner();
		return c.getX() >= x && c.getX() < x + size && c.getZ() >= z && c.getZ() < z + size;
	}

	/** Whether a square of chunks is drawn, inner: with those around it. */
	boolean covers(int x, int z, int size, boolean inner) {
		int m = inner ? 1 : 0;
		if (size > 2 * drawn) return false;
		for (int b = z - m; b < z + size + m; b++) for (int a = x - m; a < x + size + m; a++) if (!complete(a, b)) return false;
		return true;
	}

	/** Any thread. The buffers go with the next frame. */
	void close() {
		closed = true;
		PortalRenderer.leave(this);
	}

	void free() {
		drain();
		drop();
		chunks.clear();
	}

	private void drain() {
		Built b;
		while ((b = built.poll()) != null) discard(b);
	}

	private void drop() {
		for (var s : sections) {
			for (var b : new GpuBuffer[]{s.solid, s.clear}) if (b != null) {
				onCard -= b.size();
				b.close();
			}
		}
		sections.clear();
	}
}
