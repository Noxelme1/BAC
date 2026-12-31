package dev.seedhorizon;

import dev.seedhorizon.compat.IrisCompat;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.seedhorizon.compat.IrisFast;
import dev.seedhorizon.compat.SodiumCompat;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import dev.seedhorizon.compat.IrisPortal;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryUtil;

public final class LodRenderer {
	/** Stand-ins with the game's block format, which Iris swaps for the pack's own terrain programs. */
	public static final RenderPipeline OPAQUE = pipeline("opaque", ColorTargetState.DEFAULT, "core/lod_block", Mesher.PACKED);
	public static final RenderPipeline WATER = pipeline("water", new ColorTargetState(BlendFunction.TRANSLUCENT), "core/lod_block", Mesher.PACKED);
	/** With a pack: distant land that dissolves in front of the real chunks. IrisTransformMixin adds the holes. */
	public static final RenderPipeline DISSOLVE = pipeline("dissolve", ColorTargetState.DEFAULT, "core/lod_block", Mesher.PACKED);
	/** The same for packs that have learnt to read whole faces, see IrisPull. */
	private static final RenderPipeline PULL_OPAQUE = pipeline("pull_opaque", ColorTargetState.DEFAULT, "core/lod_pull", Mesher.PULLED), PULL_DISSOLVE = pipeline("pull_dissolve", ColorTargetState.DEFAULT, "core/lod_pull", Mesher.PULLED);
	private static final RenderPipeline PULL_PLANTS = pipeline("pull_plants", ColorTargetState.DEFAULT, "core/lod_pull", Mesher.PULLED), PULL_WATER = pipeline("pull_water", new ColorTargetState(BlendFunction.TRANSLUCENT), "core/lod_pull", Mesher.PULLED);

	/** Which of the programs in IrisPull that takes, or -1. */
	public static int pulled(Object pipeline) { return pipeline == PULL_OPAQUE ? 0 : pipeline == PULL_DISSOLVE || pipeline == PULL_PLANTS ? 1 : pipeline == PULL_WATER ? 2 : -1; }

	/** What stands behind a portal, in the game's own format. */
	public static final RenderPipeline SCENE = pipeline("scene", ColorTargetState.DEFAULT, "core/lod_block", DefaultVertexFormat.BLOCK);
	public static final RenderPipeline SCENE_WATER = pipeline("scene_water", new ColorTargetState(BlendFunction.TRANSLUCENT), "core/lod_block", DefaultVertexFormat.BLOCK);
	/** Grass and flowers. Their pictures are seen from both sides. */
	public static final RenderPipeline PLANTS = pipeline("plants", ColorTargetState.DEFAULT, "core/lod_block", Mesher.PACKED);
	/** Lets the shader throw pixels away. Without it the graphics card can skip hidden ones early, which is a lot faster. */
	private static final String FADE = "HOLES";
	/** Used without a pack. */
	private static final RenderPipeline FAST_OPAQUE = pipeline("fast_opaque", ColorTargetState.DEFAULT, "core/lod", Mesher.COMPACT);
	private static final RenderPipeline FAST_OPAQUE_FADE = pipeline("fast_opaque_fade", ColorTargetState.DEFAULT, "core/lod", Mesher.COMPACT, FADE);
	private static final RenderPipeline FAST_WATER = pipeline("fast_water", new ColorTargetState(BlendFunction.TRANSLUCENT), "core/lod", Mesher.COMPACT, FADE);
	private static final RenderPipeline FAST_PLANTS = pipeline("fast_plants", ColorTargetState.DEFAULT, "core/lod", Mesher.COMPACT, FADE);
	private static final Matrix4f IDENTITY = new Matrix4f();
	/** Highest terrain plus a margin, used to decide what can peek over the horizon. */
	private static final double PEAK = 260;

	private static RenderPipeline pipeline(String name, ColorTargetState color, String shader, VertexFormat format, String... defines) {
		var b = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withLocation(SeedHorizon.id("pipeline/lod_" + name))
			.withVertexShader(SeedHorizon.id(shader))
			.withFragmentShader(SeedHorizon.id(shader))
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER2)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withColorTargetState(color)
			.withDepthStencilState(DepthStencilState.DEFAULT);
		if (name.endsWith("plants")) b.withCull(false);
		if (format == Mesher.COMPACT) b.withBindGroupLayout(BindGroupLayout.builder().withUniform("Places", UniformType.UNIFORM_BUFFER).withUniform("Faces", UniformType.TEXEL_BUFFER, GpuFormat.RG32_UINT).build());
		else if (format == Mesher.PULLED) b.withBindGroupLayout(BindGroupLayout.builder().withUniform("seedhorizon_Places", UniformType.UNIFORM_BUFFER).withUniform("seedhorizon_Faces", UniformType.TEXEL_BUFFER, GpuFormat.RG32_UINT).build());
		else b.withVertexBinding(0, format);
		for (String d : defines) b.withShaderDefine(d);
		return b.build();
	}

	/** Compiles one shader per frame on the title and loading screens, so that nothing has to be compiled when it is first seen. */
	static void warm(int frame) {
		var all = new RenderPipeline[]{FAST_OPAQUE, FAST_OPAQUE_FADE, FAST_WATER, FAST_PLANTS, PortalRenderer.SOLID, PortalRenderer.CLEAR, PortalRenderer.SKY, PortalRenderer.WINDOW};
		RenderSystem.getCompiledPipelineNullable(all[Math.floorMod(frame, all.length)], net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH.subpass(0));
	}

	/** Blocks drawn per frame by real chunks; the planet only starts to bend beyond that, so gameplay stays flat. */
	private static double flatRadius() { return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0; }

	/** LOD distance in blocks, cut at the horizon when the world is curved. */
	public static double range(double camY, int seaLevel) {
		double d = Config.INSTANCE.distance * 16.0, r = Config.INSTANCE.planet();
		if (r == 0) return d;
		return Math.min(d, Globe.sight(r, flatRadius(), camY - seaLevel, PEAK));
	}

	/** Land beyond this is flatter than half a pixel. Doubles in steps, or tiles would change with every step uphill. */
	private static double sight;

	static double sightRange(LodManager.View view) {
		double need = view.rise() * view.zoom() / .0007;
		// Someone hovering right at a step must not make it switch all the time.
		if (need > sight || need < sight * .35) sight = Math.scalb(1.0, Math.getExponent(need) + 1);
		return sight;
	}

	public static double farPlane(double range, double camY) { return Math.hypot(range, Math.abs(camY) + (Config.INSTANCE.planet() == 0 ? 0 : Math.min(range, Config.INSTANCE.planet() < 0 ? -2 * Config.INSTANCE.planet() : Config.INSTANCE.planet()))) * 1.05 + 1024; }

	private static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");

	/** Real chunks need this long from being built to being on screen, in nanoseconds. */
	private static final long SETTLE = 200_000_000;
	/** Since when the real chunks are complete. */
	private static final Long2LongOpenHashMap SINCE = new Long2LongOpenHashMap();
	private static ClientLevel known;
	private static long frame;
	/** Sums over a square of chunks around the camera: real chunks on screen, and those whose ground is too, together with eight neighbours. */
	private static int[] drawnSum = {}, innerSum = {}, groundSum = {}, looseSum = {};
	/** Those where nothing of the distant land is needed any more. */
	private static int[] doneSum = {};
	private static int gridX, gridZ, grid;
	/** Since when each chunk of that square is on screen, in nanoseconds; 0 if it is not. */
	private static long[] ages = {};
	private static final Long2LongOpenHashMap AGE = new Long2LongOpenHashMap();
	/** The distant land dissolves this long in front of real chunks that have just been built, and over the last blocks of the render distance. */
	private static double dissolveTime() { return Config.INSTANCE.borderFade ? 1.2e8 : 1; }
	private static double band() { return Config.INSTANCE.borderFade ? Math.min(32, flatRadius() / 4) : .01; }

	/** Once per frame, before anything asks for chunks. */
	private static long gridState, gridAt, gridSame;
	private static Vec3 gridCam = Vec3.ZERO;

	/** The world was left. Nothing of it must stay in memory. */
	static void forget() {
		known = null;
		cover = null;
		Veil.forget();
		Nearby.forget();
		Arrays.fill(nearest, null);
		Arrays.fill(faced, null);
		inSight = 0;
		for (var m : List.of(SINCE, AGE)) m.clear();
		FLOOR.clear();
		SURFACE.clear();
		GROUND.clear();
		OPAQUE_DRAWS.clear();
		WATER_DRAWS.clear();
		DISSOLVING.clear();
		PLANT_DRAWS.clear();
		LEAVES.clear();
		Held.drop();
		Slab.drop();
	}

	/** Since when chunks near enough have been loaded without being built, and those that need no distant land of their own any more. */
	private static final Long2LongOpenHashMap WAITS = new Long2LongOpenHashMap();
	private static final LongOpenHashSet INNER = new LongOpenHashSet();
	/** What the game has not built for so long is hidden behind something. */
	private static final long HIDDEN = 1_500_000_000L;
	/** In looseSum: loaded and near enough, and besides that nothing one waits for. */
	private static final int CLOSE = 1, LOOSE = 1 << 16;

	/** The game builds only what can be seen. A chunk behind the player or a hill must not keep distant land standing in those next to it, where somebody may be digging. */
	private static int loose(ClientLevel level, int cx, int cz, Vec3 cam, int rd, Frustum view, long now) {
		long k = ChunkPos.pack(cx, cz);
		if (!near(cx, cz, cam, rd) || level.getChunkSource().getChunkNow(cx, cz) == null) {
			WAITS.remove(k);
			return 0;
		}
		long since = WAITS.get(k);
		if (since == 0) WAITS.put(k, since = now);
		return now - since > HIDDEN || !view.isVisible(new net.minecraft.world.phys.AABB(cx * 16, level.getMinY(), cz * 16, cx * 16 + 16, level.getMaxY(), cz * 16 + 16)) ? CLOSE + LOOSE : CLOSE;
	}

	private static void newFrame(ClientLevel level, Vec3 cam, Frustum view) {
		int rd = Minecraft.getInstance().options.getEffectiveRenderDistance(), n = 2 * rd + 5;
		long now = System.nanoTime();
		// Asking about thousands of chunks takes a while, and from one frame to the next nothing changes.
		if (level == known && n == grid && now - gridAt < (gridSame > 20 && cam.equals(gridCam) ? 80_000_000L : 20_000_000L) && cam.distanceToSqr(gridCam) < 1 && (int) Math.floor(cam.x) >> 4 == gridX + rd + 2 && (int) Math.floor(cam.z) >> 4 == gridZ + rd + 2) return;
		gridAt = now;
		gridCam = cam;
		var eye = BlockPos.containing(cam);
		under = level.hasChunk(eye.getX() >> 4, eye.getZ() >> 4) && level.getBrightness(net.minecraft.world.level.LightLayer.SKY, eye) == 0
			&& level.getHeight(Heightmap.Types.WORLD_SURFACE, eye.getX(), eye.getZ()) > eye.getY() + 4;
		frame++;
		if (level != known || SINCE.size() > 50_000) {
			SINCE.clear();
			FLOOR.clear();
			SURFACE.clear();
			GROUND.clear();
			AGE.clear();
			WAITS.clear();
			INNER.clear();
		}
		known = level;
		if (n != grid) {
			grid = n;
			drawnSum = new int[(n + 1) * (n + 1)];
			innerSum = new int[(n + 1) * (n + 1)];
			groundSum = new int[(n + 1) * (n + 1)];
			looseSum = new int[(n + 1) * (n + 1)];
			doneSum = new int[(n + 1) * (n + 1)];
			ages = new long[n * n];
		}
		gridX = ((int) Math.floor(cam.x) >> 4) - rd - 2;
		gridZ = ((int) Math.floor(cam.z) >> 4) - rd - 2;
		long hash = gridX * 31L + gridZ;
		searches = 16;
		for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
			boolean copy = PortalRenderer.standsIn(gridX + x, gridZ + z), there = drawn(level, gridX + x, gridZ + z, cam, rd, now) && floor(level, gridX + x, gridZ + z) != UNKNOWN || copy;
			boolean ground = there && (copy || reaches(level, gridX + x, gridZ + z, cam, rd));
			long k = ChunkPos.pack(gridX + x, gridZ + z), age = AGE.get(k);
			if (there && age == 0) AGE.put(k, age = copy ? 1 : now);
			else if (!there && age != 0) AGE.remove(k);
			ages[z * n + x] = there ? age : 0;
			sum(drawnSum, x, z, there);
			sum(groundSum, x, z, ground);
			if (ground) WAITS.remove(k);
			add(looseSum, x, z, ground ? CLOSE + LOOSE : loose(level, gridX + x, gridZ + z, cam, rd, view, now));
			hash = hash * 31 + (ground ? 1 : there ? 3 : 2);
		}
		double calm = flatRadius() - band();
		for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) {
			boolean inner = x > 0 && z > 0 && x < n - 1 && z < n - 1 && count(groundSum, x, z, 1) == 1;
			long k = ChunkPos.pack(gridX + x, gridZ + z);
			if (inner) {
				int around = count(looseSum, x - 1, z - 1, 3);
				inner = around / LOOSE == 9 || around % LOOSE == 9 && INNER.contains(k);
			}
			if (inner) INNER.add(k);
			else INNER.remove(k);
			sum(innerSum, x, z, inner);
			boolean done = inner && now - ages[z * n + x] > dissolveTime() && Math.hypot(gap(cam.x, gridX + x << 4), gap(cam.z, gridZ + z << 4)) + 23 < calm;
			sum(doneSum, x, z, done);
			hash = hash * 31 + (done ? 1 : inner ? 3 : 2);
		}
		// Where somebody stands still and everything is there, a look now and then will do.
		gridSame = hash == gridState ? gridSame + 1 : 0;
		gridState = hash;
	}

	private static void sum(int[] s, int x, int z, boolean one) { add(s, x, z, one ? 1 : 0); }

	private static void add(int[] s, int x, int z, int v) {
		int w = grid + 1, i = (z + 1) * w + x + 1;
		s[i] = s[i - 1] + s[i - w] - s[i - w - 1] + v;
	}

	private static int count(int[] s, int x, int z, int size) {
		int w = grid + 1, a = z * w + x, b = (z + size) * w + x;
		return s[b + size] - s[b] - s[a + size] + s[a];
	}

	/** Whether the distant land may be thrown away there. */
	private static boolean done(int cx, int cz, int size) {
		int x = cx - gridX, z = cz - gridZ;
		return x >= 0 && z >= 0 && x + size <= grid && z + size <= grid && count(doneSum, x, z, size) == size * size;
	}

	/** Whether a square of chunks is all on screen. inner: together with the chunks around it, so that no gap opens where both meet. */
	private static boolean covered(int cx, int cz, int size, boolean inner) {
		if (cover != null) return cover.covers(cx, cz, size, inner);
		int x = cx - gridX, z = cz - gridZ;
		return x >= 0 && z >= 0 && x + size <= grid && z + size <= grid && count(inner ? innerSum : drawnSum, x, z, size) == size * size;
	}

	/** How much of the distant land is still in front of a square of chunks, all of them on screen. */
	private static float remains(int cx, int cz, int size, long now) {
		long latest = 0;
		for (int z = cz - gridZ; z < cz - gridZ + size; z++) for (int x = cx - gridX; x < cx - gridX + size; x++) latest = Math.max(latest, ages[z * grid + x]);
		return (float) Math.clamp(1 - (now - latest) / dissolveTime(), 0, 1);
	}

	/** Whether the real chunk is on screen, not merely loaded. The slow part of the question is asked now and then only. */
	private static boolean drawn(ClientLevel level, int cx, int cz, Vec3 cam, int rd, long now) {
		long k = ChunkPos.pack(cx, cz), since = SINCE.get(k);
		boolean look = since == 0 || (frame + cx * 5 + cz * 3 & 7) == 0;
		if (look ? !complete(level, cx, cz, cam, rd) : level.getChunkSource().getChunkNow(cx, cz) == null || !near(cx, cz, cam, rd) || !deep(SURFACE.get(k), cam, rd)) {
			if (since != 0) SINCE.remove(k);
			return false;
		}
		if (since == 0) SINCE.put(k, since = now);
		return now - since >= SETTLE;
	}

	/** Lowest surface of the chunks on screen. */
	private static final Long2IntOpenHashMap SURFACE = new Long2IntOpenHashMap();

	/**
	 * Sodium leaves out what is too far below as soon as the camera has risen, so this cannot wait for the next slow look.
	 * It does the same with ground too far above, but nobody sees that from a cave, and distant land in its place would stand in the middle of the cave.
	 */
	private static boolean deep(int y, Vec3 cam, int rd) { return !SODIUM || cam.y - ((y >> 4) * 16 + 17) < rd * 16; }

	/** For Sodium every section reaches one block further to all sides. Without that both waters would lie on top of each other at the border. */
	private static boolean beside(int cx, int cz, Vec3 cam, int rd) {
		double dx = Math.max(0, gap(cam.x, cx * 16) - 1), dz = Math.max(0, gap(cam.z, cz * 16) - 1);
		return dx * dx + dz * dz < rd * rd * 256.0;
	}

	/** Lowest ground that shows in a chunk, also through water. */
	private static final Long2IntOpenHashMap FLOOR = new Long2IntOpenHashMap();

	/** How many more chunks may be searched for their ground in this frame. */
	private static int searches;

	private static final int UNKNOWN = Integer.MAX_VALUE;
	/** Without any ground, as between the islands of the End: there is nothing to wait for. */
	private static final int NOTHING = UNKNOWN - 1;
	/** Chunks whose lowest ground was on screen when last looked at. */
	private static final LongOpenHashSet GROUND = new LongOpenHashSet();

	private static int floor(ClientLevel level, int cx, int cz) {
		long k = ChunkPos.pack(cx, cz);
		int floor = FLOOR.getOrDefault(k, UNKNOWN);
		// Now and then again, as somebody may have dug.
		if ((floor == UNKNOWN || (frame + cx * 37 + cz * 101 & 255) == 0) && searches-- > 0) {
			var chunk = level.getChunkSource().getChunkNow(cx, cz);
			if (chunk != null) FLOOR.put(k, floor = floor(chunk));
		}
		return floor;
	}

	/** Whether the real ground is drawn down to the bottom of the sea. It can be too far below, or not built yet although the water is. */
	private static boolean reaches(ClientLevel level, int cx, int cz, Vec3 cam, int rd) {
		long k = ChunkPos.pack(cx, cz);
		boolean known = GROUND.contains(k);
		// The game itself chooses anew what it draws whenever the camera moves.
		if (FLOOR.getOrDefault(k, UNKNOWN) == NOTHING) return floor(level, cx, cz) == NOTHING;
		if (known && SODIUM && (frame + cx * 5 + cz * 3 & 7) != 0 && deep(FLOOR.get(k), cam, rd)) return true;
		int floor = floor(level, cx, cz);
		if (floor == NOTHING) return true;
		boolean all = floor != UNKNOWN;
		// Sections are drawn as soon as their top is near enough.
		for (int s = floor >> 4; all && s <= Math.max(floor, level.getSeaLevel() - 1) >> 4; s++) all = built(level, cx, s * 16 + 15, cz, cam, rd);
		if (all) GROUND.add(k);
		else if (known) GROUND.remove(k);
		return all;
	}

	private static int floor(LevelChunk chunk) {
		int low = NOTHING, bottom = chunk.getMinY();
		var pos = new BlockPos.MutableBlockPos();
		for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
			int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
			while (y > bottom && !chunk.getFluidState(pos.set(x, y, z)).isEmpty()) y--;
			// A column of nothing but air ends below the world, where no section will ever be built.
			if (y >= bottom) low = Math.min(low, y);
		}
		return low;
	}

	/** For the problem report: of the chunks around, how many are on screen, with their ground, and without any distant land behind them. */
	static String border() {
		int n = grid;
		return n == 0 ? "none" : "%d of %d on screen, %d with ground, %d alone".formatted(count(drawnSum, 0, 0, n), n * n, count(groundSum, 0, 0, n), count(doneSum, 0, 0, n));
	}

	static int veiled() { return Veil.tiles; }

	/** For the problem report: the chunks around, north at the top. */
	static String map() {
		var level = Minecraft.getInstance().level;
		if (grid == 0 || level == null || level != known) return "";
		var out = new StringBuilder("x no chunk, - too far, n not built, s surface built but not shown yet, f ground below missing, g on screen, # with its neighbours, * alone, capital: no ground in it\n");
		int rd = Minecraft.getInstance().options.getEffectiveRenderDistance();
		for (int z = 0; z < grid; z++) {
			for (int x = 0; x < grid; x++) {
				int cx = gridX + x, cz = gridZ + z;
				var chunk = level.getChunkSource().getChunkNow(cx, cz);
				char c = chunk == null ? 'x' : count(doneSum, x, z, 1) == 1 ? '*' : count(innerSum, x, z, 1) == 1 ? '#' : count(groundSum, x, z, 1) == 1 ? 'g' : count(drawnSum, x, z, 1) == 1 ? 'f' : !near(cx, cz, gridCam, rd) ? '-' : complete(level, cx, cz, gridCam, rd) ? 's' : 'n';
				out.append(chunk != null && floor(chunk) == NOTHING ? Character.toUpperCase(c) : c);
			}
			out.append('\n');
		}
		return out.toString();
	}

	/** For tests: draws what is off the screen or behind hills as well. The picture must be the same. */
	public static boolean everything;

	/** For tests: chunks without any ground, as the distant land is hidden and the real one not built. */
	public static int bare(ClientLevel level) {
		int n = 0, rd = Minecraft.getInstance().options.getEffectiveRenderDistance();
		for (int z = 0; z < grid; z++) for (int x = 0; x < grid; x++) {
			var chunk = level.getChunkSource().getChunkNow(gridX + x, gridZ + z);
			if (!covered(gridX + x, gridZ + z, 1, true) || chunk == null) continue;
			int low = floor(chunk);
			if (low != NOTHING && !built(level, gridX + x, Math.max(low, (low >> 4) * 16 + 15), gridZ + z, gridCam, rd)) n++;
		}
		return n;
	}

	/** Sodium draws sections whose closest point is within the render distance, the game goes by chunks. */
	private static boolean near(int cx, int cz, Vec3 cam, int rd) {
		if (SODIUM) {
			return beside(cx, cz, cam, rd);
		}
		int dx = Math.max(0, Math.abs(cx - ((int) Math.floor(cam.x) >> 4)) - 1), dz = Math.max(0, Math.abs(cz - ((int) Math.floor(cam.z) >> 4)) - 1);
		return dx * dx + dz * dz < rd * rd;
	}

	/** Every section that shows some of the surface has to be built. */
	private static boolean complete(ClientLevel level, int cx, int cz, Vec3 cam, int rd) {
		if (!near(cx, cz, cam, rd)) return false;
		var chunk = level.getChunkSource().getChunkNow(cx, cz);
		if (chunk == null) return false;
		int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
		for (int i = 0; i < 9; i++) {
			int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, i % 3 * 15 / 2, i / 3 * 15 / 2);
			if (y < level.getMinY()) continue;
			lo = Math.min(lo, y);
			hi = Math.max(hi, y);
		}
		// None of these columns has any ground. A bit of an island in a corner is then waited for by its lowest block.
		if (hi == Integer.MIN_VALUE) {
			int y = floor(level, cx, cz);
			if (y == UNKNOWN) return false;
			SURFACE.put(ChunkPos.pack(cx, cz), y);
			return y == NOTHING || built(level, cx, y, cz, cam, rd);
		}
		for (int s = lo >> 4; s <= hi >> 4; s++) if (!built(level, cx, Math.clamp(s * 16 + 8, lo, Math.max(lo, hi)), cz, cam, rd)) return false;
		SURFACE.put(ChunkPos.pack(cx, cz), Math.clamp((lo >> 4) * 16 + 8, lo, Math.max(lo, hi)));
		return true;
	}

	/** Whether the camera is in the dark below ground. The game never builds the surface above it then, as nobody can see it. */
	private static boolean under;

	static boolean built(ClientLevel level, int cx, int y, int cz, Vec3 cam, int rd) {
		// Waiting for that would leave the distant land standing in the middle of the cave.
		if (under && y > cam.y + 16) return near(cx, cz, cam, rd) && level.getChunkSource().getChunkNow(cx, cz) != null;
		if (SODIUM) {
			// Sodium draws sections whose closest point is within the render distance.
			return beside(cx, cz, cam, rd) && (y - cam.y >= rd * 16 || deep(y, cam, rd) && SodiumCompat.ready(cx, y >> 4, cz));
		}
		int dx = Math.max(0, Math.abs(cx - ((int) Math.floor(cam.x) >> 4)) - 1), dz = Math.max(0, Math.abs(cz - ((int) Math.floor(cam.z) >> 4)) - 1);
		var area = Minecraft.getInstance().levelRenderer.viewArea();
		if (dx * dx + dz * dz >= rd * rd || area == null) return false;
		var section = area.getRenderSectionAt(new BlockPos(cx * 16 + 8, y, cz * 16 + 8));
		if (section == null || section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) return false;
		// Seen from high above, the game leaves out ground that is too far below, although it is built. Lower down only hidden ground is left out.
		return cam.y - y < 48 || Minecraft.getInstance().levelRenderer.sectionOcclusionGraph().getNode(section) != null;
	}

	static double gap(double c, int lo) { return c < lo ? lo - c : Math.max(0, c - lo - 16); }

	public static int drawn, quads, behindHills;
	/** Distance of the farthest tile drawn, and the far plane really in use. For the status line. */
	public static double farthest, farPlaneInUse;
	/** The pass that draws translucent terrain right now. */
	public static RenderPass pass;

	/** Pieces to draw, thousands per picture: plain arrays that are filled again and again. */
	static final class Draws {
		Slab.Span[] span = new Slab.Span[256];
		/** first: vertex. */
		int[] transform = new int[256], first = new int[256], quads = new int[256];
		int size;
		/** Where the card finds them in one of the buffers with commands, or -1. */
		int commands = -1;
		GpuBuffer in;

		void add(Slab.Span s, int t, int f, int q) {
			if (size == quads.length) {
				int n = size * 2;
				span = Arrays.copyOf(span, n);
				transform = Arrays.copyOf(transform, n);
				first = Arrays.copyOf(first, n);
				quads = Arrays.copyOf(quads, n);
			}
			span[size] = s;
			transform[size] = t;
			first[size] = f;
			quads[size++] = q;
		}

		void clear() {
			// Otherwise tiles that are gone would be kept.
			Arrays.fill(span, 0, size, null);
			size = 0;
			commands = -1;
		}
	}
	private static Draws OPAQUE_DRAWS = new Draws(), WATER_DRAWS = new Draws();
	private static final Draws DISSOLVING = new Draws(), PLANT_DRAWS = new Draws();
	/** Plants sink into the ground before this distance, where they are about two pixels high. */
	private static double meadow;
	/** Up to here one can look through the holes between leaves: a pixel is not more than about two and a half of the texture. Tiles in LEAVES are drawn that way. */
	private static double leafy;
	private static final Draws LEAVES = new Draws();
	/** The same for tiles that lie where they are, far from all that changes: these lists serve for some pictures, see Held. */
	private static Draws FAR_LAND = new Draws();
	private static final Draws FAR_WATER = new Draws(), FAR_PLANTS = new Draws(), FAR_LEAVES = new Draws();
	/** Where grass and flowers go right now. */
	private static Draws meadows = PLANT_DRAWS;
	/** For tests: everything as it was drawn before. */
	public static boolean solid;
	/** The same limit as in lod.fsh, in blocks per pixel. */
	private static final double HOLE = .16;
	/** Trunks are drawn up to here: beyond it, one is not even a third of a pixel wide. */
	private static double stems;
	private static GpuBufferSlice[] transforms = {};

	/** What to draw of another dimension. */
	record Far(Draws solid, Draws water, GpuBufferSlice[] transforms) {}

	/** For tests: quads per level, and the number of draw calls. */
	public static final int[] BY_STEP = new int[32];
	/** For tests: which levels are drawn at all. */
	public static int levels = -1;
	public static int fading() { return DISSOLVING.size; }
	/** For tests. */
	public static long frames;
	public static int draws() { return FAR_LAND.size + FAR_WATER.size + FAR_PLANTS.size + FAR_LEAVES.size + OPAQUE_DRAWS.size + WATER_DRAWS.size + DISSOLVING.size + PLANT_DRAWS.size + LEAVES.size; }

	/** For tests: cell size of the land that had the far portal in it, last time. */
	public static int veil;

	/** Set while another dimension is prepared: the real chunks of this one do not count there. */
	private static PortalScene cover;

	/** Like prepare, for the dimension behind a portal. Leaves everything for the own dimension as it was. */
	static Far prepareFar(LodManager lods, CameraRenderState camera, int sea, PortalScene scene) {
		var solid = OPAQUE_DRAWS;
		var water = WATER_DRAWS;
		var own = transforms;
		int d = drawn, q = quads, b = behindHills;
		double f = farthest, p = farPlaneInUse;
		OPAQUE_DRAWS = new Draws();
		WATER_DRAWS = new Draws();
		cover = scene;
		try {
			var mine = waiting;
			transforms = new GpuBufferSlice[0];
			prepare(lods, camera, sea);
			waiting = mine;
			return new Far(OPAQUE_DRAWS, WATER_DRAWS, transforms);
		} finally {
			cover = null;
			OPAQUE_DRAWS = solid;
			WATER_DRAWS = water;
			transforms = own;
			drawn = d;
			quads = q;
			behindHills = b;
			farthest = f;
			farPlaneInUse = p;
		}
	}

	private static int seaLevel;
	/** The ball as it lies under this camera. */
	static Globe globe(Vec3 cam) { return new Globe(Config.INSTANCE.planet(), flatRadius(), seaLevel, cam); }

	/** Runs before the render pass: uniforms and the shared index buffer must not grow while one is open. */
	static void prepare(LodManager lods, CameraRenderState camera, int sea) {
		OPAQUE_DRAWS.clear();
		WATER_DRAWS.clear();
		if (cover == null) {
			DISSOLVING.clear();
			PLANT_DRAWS.clear();
			LEAVES.clear();
			var mc = Minecraft.getInstance();
			leafy = mc.options.cutoutLeaves().get() && Config.INSTANCE.leaves ? HOLE * mc.getWindow().getHeight() / 1.4 * lods.zoom() : 0;
			stems = mc.getWindow().getHeight() / 1.4 * lods.zoom() / .37;
			meadow = Config.INSTANCE.plants ? Config.INSTANCE.quality() * 160 * lods.zoom() : 0;
			frames++;
			Slab.tick();
		}
		long now = System.nanoTime();
		Vec3 cam = camera.pos;
		double flat = flatRadius();
		var globe = new Globe(Config.INSTANCE.planet(), flat, sea, cam);
		if (cover == null) seaLevel = sea;
		Config.Fog fog = Config.INSTANCE.fog;
		// x: fog start, y: fog end, z: fade start, w: fade end. The shader reads them from ColorModulator.
		// With a shader pack the same uniform is a real colour multiplier.
		float end = (float) lods.range;
		// Where the horizon ends the view, nothing has to be hidden.
		boolean open = lods.range < Config.INSTANCE.distance * 16.0 * .99 && globe.radius() != 0;
		boolean f = !open && (fog == Config.Fog.FOG || fog == Config.Fog.FOG_AND_FADE), a = !open && (fog == Config.Fog.FADE || fog == Config.Fog.FOG_AND_FADE);
		boolean fast = !(cover == null ? SeedHorizon.shadersActive() : PortalRenderer.packed());
		Vector4f params = !fast ? new Vector4f(1, 1, 1, 1)
			: new Vector4f(f ? end * .55f : 1e9f, f ? end : 2e9f, a ? end * .85f : 1e9f, a ? end : 2e9f);
		List<DynamicGpuData.Transform> list = new ArrayList<>();
		// The first one fits all tiles that lie where they are.
		var extras = extras(globe);
		if (cover != null || leafy == 0) extras.m00(-Math.max(extras.m00(), 1));
		var ahead = new Matrix4f(camera.viewRotationMatrix);
		// lod.vsh takes anything but exactly 0 here for an anchor, and with a shader pack the swaying of the view leaves traces (portals).
		if (fast) ahead.setTranslation(0, 0, 0);
		if (fast && cover == null && lods.zoom() > 8) anchor(globe, ahead, extras);
		if (fast) list.add(new DynamicGpuData.Transform(ahead, params, offset(null, cam, 0, 0, 0), extras));
		// The shaders of nearly all packs can be taught to bend, too.
		var anchors = fast || !IrisCompat.bends() ? null : new Anchor[]{below(globe), cover == null && lods.zoom() > 8 ? middle(globe, ahead) : null};
		if (!fast) ahead.scale((float) shrink());
		boolean pulled = anchors != null && lods.face() == Mesher.PULL;
		if (pulled) for (var from : anchors) if (from != null) list.add(new DynamicGpuData.Transform(on(ahead, from), params, new Vector3f(), from.extras(globe)));
		int kept = lods.face();
		face = fast ? kept == Mesher.QUAD ? kept : -1 : pulled ? kept : 0;
		boolean shared = face > 0;
		int most = 0;
		look(camera);
		boolean holds = shared && cover == null && !everything && !narrow, again = holds && Held.fits(lods, camera, now);
		if (!again) {
			quads = behindHills = drawn = 0;
			farthest = 0;
			Arrays.fill(BY_STEP, 0);
			if (cover == null) Held.drop();
		} else {
			quads = Held.quads;
			behindHills = Held.behind;
			drawn = Held.drawn;
			farthest = Held.farthest;
			most = Held.most;
		}
		Arrays.fill(HORIZON, Float.NEGATIVE_INFINITY);
		Arrays.fill(AT_LEAST, Float.NEGATIVE_INFINITY);
		Later.clear();
		if (cover == null) bands = 0;
		boolean arrived = cover == null && PortalRenderer.standsIn((int) Math.floor(cam.x) >> 4, (int) Math.floor(cam.z) >> 4);
		farPlaneInUse = camera.projectionMatrix.m32() / camera.projectionMatrix.m22();
		var picture = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		double move = 0;
		if (holds && !again) {
			picture.scaleLocal(Held.wider(camera), Held.wider(camera), 1);
			move = Held.MOVE;
		}
		var seen = new FrustumIntersection(picture, true);
		// Most tiles are beside or behind the player, so sort them out first of all.
		int n = 0;
		int[] outlines = lods.outlines;
		for (int i = 0, all = again ? Held.count : lods.visible.size(); i < all; i++) {
			if (!everything && !again && beside(outlines, i * LodManager.OUTLINE, seen, globe)) continue;
			LodManager.Tile t = again ? Held.near[i] : lods.visible.get(i);
			if (t.mesh == null || (levels >> t.level & 1) == 0) continue;
			t.sortKey = way(gap(cam.x, t.x0, t.size), gap(cam.z, t.z0, t.size));
			// Right after a portal huge blocks would stand among the copied chunks, until the fine land is ready.
			if (arrived && t.step > 16 && t.sortKey < flat) continue;
			t.place = globe.place(t.x0 + t.size / 2.0 - cam.x, t.z0 + t.size / 2.0 - cam.z);
			globe.box(t.place, t.x0, t.mesh.minY, t.z0, t.x0 + t.size, t.mesh.maxY, t.z0 + t.size, BOX);
			t.inside = seen.intersectAab((float) (BOX[0] - move), (float) (BOX[1] - move), (float) (BOX[2] - move), (float) (BOX[3] + move), (float) (BOX[4] + move), (float) (BOX[5] + move));
			if (t.inside >= 0 && !everything) continue;
			if (n == nearest.length) {
				nearest = Arrays.copyOf(nearest, n * 2);
				order = Arrays.copyOf(order, n * 2);
			}
			nearest[n] = t;
			// The distance in the upper half, so that plain numbers can be sorted.
			order[n] = (long) Float.floatToIntBits((float) t.sortKey) << 32 | n++;
		}
		// Dropped tiles must not stay in memory for this list.
		for (int i = n; i < nearest.length && nearest[i] != null; i++) nearest[i] = null;
		boolean depth = globe.radius() >= 0 && (fast || pulled && Veil.packs()) && cover == null && !everything;
		if (cover == null && !again) {
			if (faced.length < n) faced = new LodManager.Tile[nearest.length];
			else if (inSight > n) Arrays.fill(faced, n, inSight, null);
			System.arraycopy(nearest, 0, faced, 0, inSight = n);
		}
		if (depth) Veil.begin(cam, Minecraft.getInstance().level);
		if (again) {
			Veil.tiles = Held.veiledTiles;
			Veil.parts = Held.veiledParts;
		}
		// Near tiles first: they hide what is behind them, both here and on the graphics card.
		Arrays.sort(order, 0, n);

		// From high up hardly anything hides behind hills, and looking for it takes longer than drawing it.
		boolean hills = globe.radius() >= 0 && (narrow || cover != null || frames >= hillsAgain);
		for (int g = 0; cover == null && g < lods.ghosts.size(); g++) most = Math.max(most, ghost(lods.ghosts.get(g), list, params, camera, ahead, anchors, globe, extras, seen, fast, now));
		for (int o = 0; o < n; o++) {
			LodManager.Tile t = nearest[(int) order[o]];
			if (narrow && cover == null) for (int band = band(t.sortKey); bands <= band; bands++) System.arraycopy(HORIZON, 0, UP_TO[bands], 0, BINS);
			double cx = t.x0 + t.size / 2.0 - cam.x, cz = t.z0 + t.size / 2.0 - cam.z, dist = way(cx, cz), reach = t.size * .7072;
			var place = t.place;
			// Tunnels lead below all hills.
			if (hills && !(lods.below && t.deep) && behindHills(t, cam, globe) && !everything) {
				behindHills++;
				continue;
			}
			farthest = Math.max(farthest, dist + reach);
			int veiled = depth ? Veil.hidden(t) : 0;
			if (veiled == -1) {
				Veil.tiles++;
				continue;
			}

			var mv = fast || pulled ? ahead : new Matrix4f(ahead);
			// From where the camera sees this tile, in the tile's own unbent land.
			double ex = cam.x, ey = cam.y, ez = cam.z;
			if (place != null) {
				var eye = place.invertAffine(BACK).transformPosition(MIDDLE.zero());
				ex += eye.x;
				ey += eye.y;
				ez += eye.z;
			}
			// A pack brings its own shader, so there every tile is a flat piece of the ball. They overlap a little, or the
			// sky would shine through between them. Water would show that.
			var calm = mv;
			boolean near = dist - reach < flat + 32;
			float nudge = nudge(Math.hypot(t.sortKey, Math.max(0, Math.max(cam.y - t.mesh.maxY, t.mesh.minY - cam.y))));
			var way = fast ? extras : IDENTITY;
			var off = offset(fast ? null : t, cam, 0, 0, 0);
			int base = 0;
			if (anchors != null) {
				var from = anchor(anchors, t, cam);
				base = pulled && from != anchors[0] ? 1 : 0;
				calm = mv = pulled ? new Matrix4f(list.get(base).modelView()) : on(ahead, from);
				way = pulled ? (Matrix4f) list.get(base).textureMatrix() : from.extras(t, globe);
				off = new Vector3f();
			} else if (place != null && !fast) {
				double more = 1 + .2 * t.size / Math.abs(globe.radius());
				calm = new Matrix4f(mv).mul(new Matrix4f(place));
				mv.mul(new Matrix4f(new Matrix4d(place).translate(cx, 0, cz).scale(more, 1, more).translate(-cx, 0, -cz)));
			}
			if (!fast && anchors == null && t.mesh.unit > 1) {
				mv = inUnits(mv, t, cam);
				calm = inUnits(calm, t, cam);
			}
			// Where both are drawn, the real blocks have to win. Moved straight away from the eye, nothing of it can stick out beside them.
			if (near) mv = away(mv, 1 + nudge);
			int transform = shared && !near ? base : list.size();
			if (transform == list.size()) list.add(new DynamicGpuData.Transform(mv, params, off, way));

			// Water ends exactly where the real one begins, so it must not move.
			int still = transform;
			if (shared) still = base;
			else if (calm != mv && t.water != null) {
				still = list.size();
				list.add(new DynamicGpuData.Transform(calm, params, off, way));
			}
			drawn++;

			// front: parts without a real chunk yet. Those that are just being built stay behind them, so that nothing jumps.
			int chunks = t.size / Mesher.PARTS >> 4, hidden = t.replaced, wet = 0, front = 0, melting = 0;
			if (near) for (int p = 0; p < Mesher.PARTS * Mesher.PARTS; p++) {
				boolean real = hidden(t, p, chunks, false);
				if (hidden(t, p, chunks, true)) hidden |= 1 << p;
				// Water would show twice, as it is translucent.
				if (real) wet |= 1 << p;
				// Coarse land may still show the purple surface of the portal one looks out of, right before the eyes.
				else if (cover != null && cover.portalIn(t.x0 + p % Mesher.PARTS * (t.size / Mesher.PARTS), t.z0 + p / Mesher.PARTS * (t.size / Mesher.PARTS), t.size / Mesher.PARTS)) {
					wet |= 1 << p;
					veil = t.step;
				}
				if (cover == null && (t.replaced >> p & 1) == 0) {
					if (real) melting |= 1 << p;
					else front |= 1 << p;
				}
			}
			if (dist + reach > lods.range) for (int p = 0; p < Mesher.PARTS * Mesher.PARTS; p++) {
				double s = t.size / (double) Mesher.PARTS, px = t.x0 + (p % Mesher.PARTS + .5) * s - cam.x, pz = t.z0 + (p / Mesher.PARTS + .5) * s - cam.z;
				if (px * px + pz * pz > lods.range * lods.range) hidden |= 1 << p;
			}
			Veil.parts += Integer.bitCount(veiled);
			hidden |= veiled;
			melting &= ~veiled;
			faces(t, ex, ey, ez, t.inside == FrustumIntersection.INTERSECT && !everything ? beside(t, seen, cam) : 0);
			int q0 = quads;
			// Leaving out pixels keeps the card from sorting out early what is hidden, so only tiles that need it are drawn that way.
			float faded = cover == null ? t.faded(now) : 1;
			boolean stays = holds && !again && !near && faded == 1;
			if (holds && !again && !stays) Held.near(t);
			meadows = stays ? FAR_PLANTS : PLANT_DRAWS;
			var land = cover == null && (t.step <= Plants.STEP && Math.max(t.sortKey, cam.y - t.mesh.maxY) < leafy || !solid && (t.mesh.cut || fast && a && dist + reach > end * .85)) ? stays ? FAR_LEAVES : LEAVES : stays ? FAR_LAND : OPAQUE_DRAWS;
			// Nearly all of a tile is solid, even if there is a fence in it.
			var gaps = cover != null || solid || land == LEAVES || land == FAR_LEAVES ? land : stays ? FAR_LEAVES : LEAVES;
			int appearing = faded < 1 ? t.fadeParts & ~melting & ~hidden : 0;
			if (appearing != 0) {
				var at = list.get(transform);
				float nearer = front != 0 ? 1 - nudge : 1;
				int before = list.size();
				list.add(new DynamicGpuData.Transform(front != 0 ? away(calm, nearer) : at.modelView(), params, front != 0 ? off : at.modelOffset(), dissolving(way, fast, 1 + faded)));
				most = Math.max(most, land(DISSOLVING, DISSOLVING, t, before, ~appearing, cam));
				if (t.step <= Plants.STEP) most = Math.max(most, plants(t, before, hidden | wet | ~appearing, cam));
			} else if (faded == 1 && cover == null) t.fadeParts = 0;
			if ((front & ~appearing) != 0) {
				// Seen from the camera this changes nothing but the depth.
				float nearer = 1 - nudge;
				int before = list.size();
				list.add(new DynamicGpuData.Transform(away(calm, nearer), params, off, way));
				most = Math.max(most, land(land, gaps, t, before, hidden | ~front | appearing, cam));
			}
			for (int left = melting; left != 0; left &= left - 1) {
				int p = Integer.numberOfTrailingZeros(left), size = t.size / Mesher.PARTS, x0 = t.x0 + p % Mesher.PARTS * size, z0 = t.z0 + p / Mesher.PARTS * size;
				float remains = remains(x0 >> 4, z0 >> 4, chunks, now);
				double band = band(), dx = gap(cam.x, x0, size), dz = gap(cam.z, z0, size), high = Math.max(0, cam.y - t.mesh.maxY);
				double close = Math.max(Math.hypot(dx, dz), high), farthest = Math.max(Math.hypot(Math.max(Math.abs(x0 - cam.x), Math.abs(x0 + size - cam.x)), Math.max(Math.abs(z0 - cam.z), Math.abs(z0 + size - cam.z))), Math.max(cam.y - t.mesh.minY, t.mesh.maxY - cam.y));
				if (remains == 0 && farthest < flat - band) continue;
				// Where the render distance ends, the fast shader decides for every pixel. A pack gets one value for the whole chunk.
				if (!fast) remains = Math.max(remains, (float) Math.clamp((close - flat + band) / band, 0, 1));
				if (remains == 0) continue;
				float nearer = 1 - nudge(close);
				int melts = list.size();
				list.add(new DynamicGpuData.Transform(away(calm, nearer), params, off,
					fast ? new Matrix4f(extras).m23(1 + remains).m30((float) (flat - band)).m31((float) flat) : new Matrix4f(way).m23(1 + remains)));
				most = Math.max(most, land(DISSOLVING, DISSOLVING, t, melts, ~(1 << p), cam));
				if (t.step <= Plants.STEP) most = Math.max(most, group(meadows, t, Mesher.INSIDE, leafy, melts, ~(1 << p), cam));
			}
			most = Math.max(most, Math.max(t.land.again(land, t.opaque, t.mesh.opaqueParts, transform, hidden | front | appearing), Math.max(stems(land, gaps, t, transform, hidden | front | appearing, cam), group(gaps, t, Mesher.OPEN, Double.MAX_VALUE, transform, hidden | front | appearing, cam))));
			if (cover == null && t.step <= Plants.STEP) most = Math.max(most, plants(t, transform, hidden | wet | appearing, cam));
			if (t.water != null) most = Math.max(most, t.wet.again(stays ? FAR_WATER : WATER_DRAWS, t.water, t.mesh.waterParts, still, hidden | wet));
			if (!again) BY_STEP[t.level] += quads - q0;
			if (stays) Held.quads += quads - q0;
			if (stays) Held.drawn++;
		}
		if (hills && cover == null && !again && behindHills * 25 < n) hillsAgain = frames + 40;
		if (narrow && cover == null) for (; bands < UP_TO.length; bands++) System.arraycopy(HORIZON, 0, UP_TO[bands], 0, BINS);
		if (shared) OPAQUE_DRAWS = gather(OPAQUE_DRAWS);
		if (holds && !again) {
			FAR_LAND = gather(FAR_LAND);
			Held.keep(lods, camera, now, most);
		}
		if (shared && cover == null) commands();
		waiting = list;
		preparedView.set(camera.viewRotationMatrix);
		if (cover != null) upload(camera);
		if (most > 0) {
			var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
			indices.requestIndexCount(most * 6);
			indices.resizeToRequestedIndexCount();
		}
	}

	/** Up to here packs see the height as it is. Real chunks must be out of sight by then, as they are not made smaller. */
	private static double packHeight() { return Math.max(1000, flatRadius() + 320); }

	/**
	 * Packs work out light, air and clouds for the heights one usually plays at; from far above some turn black, or take the
	 * land for sky. What is half as big and half as far away looks the same, so there they get the distant land made smaller
	 * around the camera, and a camera that is never more than twice as high as packHeight. 1: as it is.
	 */
	public static double shrink() {
		if (cover != null || FarView.drawing || !SeedHorizon.active() || !SeedHorizon.shadersActive()) return 1;
		double up = Minecraft.getInstance().gameRenderer.mainCamera().position().y - seaLevel, most = packHeight();
		return up <= most ? 1 : most * (2 - most / up) / up;
	}

	/** How far packs think one can see. From high up all of the land is far away, and must not end up in the fog that hides its rim. */
	public static double packFar() {
		if (FarView.drawing || !SeedHorizon.active()) return SeedHorizon.lodRange();
		return Math.hypot(SeedHorizon.lodRange(), 2 * (Minecraft.getInstance().gameRenderer.mainCamera().position().y - seaLevel)) * shrink();
	}

	/**
	 * How much sky light packs find at the camera, or -1 to look it up. From 2048 blocks on the game gets that wrong and says
	 * now none, now all. Packs take it for how much air there is to look through, and that gets less on the way up.
	 */
	public static int packSky() {
		if (cover != null || !SeedHorizon.active() || Minecraft.getInstance().level == null || !Minecraft.getInstance().level.dimensionType().hasSkyLight()) return -1;
		double up = Minecraft.getInstance().gameRenderer.mainCamera().position().y - seaLevel, most = packHeight();
		return up <= most ? -1 : (int) Math.round(240 * most / up);
	}

	private static final Vector3d packReal = new Vector3d(), packAt = new Vector3d();
	/** Where packs think the camera is. Sideways it goes as far as the land seems to move, as they compare one picture with the next. */
	public static Vector3d packCamera(Vector3d real) {
		double by = shrink();
		if (by == 1) packAt.set(real);
		else packAt.set(packAt.x + (real.x - packReal.x) * by, seaLevel + (real.y - seaLevel) * by, packAt.z + (real.z - packReal.z) * by);
		packReal.set(real);
		return new Vector3d(packAt);
	}

	/** The part by which land is moved towards the eye or away from it, about three hundredths of a block. More, and from high above the ground of the sea would lie in front of the water. */
	private static float nudge(double away) { return (float) Math.clamp(.03 / (away + 8), 1e-7, 2e-3); }

	/** how: 1 and more for how much of it is there, -1 and less for how much of it has gone. */
	private static Matrix4f dissolving(Matrix4f extras, boolean fast, float how) {
		return fast ? new Matrix4f(extras).m23(how).m30(1e9f).m31(2e9f) : new Matrix4f(extras).m23(how);
	}

	/** Much nearer than the middle of the picture, the numbers are better from below the camera. */
	private static Anchor anchor(Anchor[] from, LodManager.Tile t, Vec3 cam) {
		var m = from[1];
		if (m == null) return from[0];
		double x = t.x0 + t.size / 2.0 - cam.x, y = t.mesh.maxY - cam.y, z = t.z0 + t.size / 2.0 - cam.z;
		return (x * x + y * y + z * z) * 4 > m.seen.lengthSquared() ? m : from[0];
	}

	private static Matrix4f on(Matrix4f view, Anchor a) { return new Matrix4f(new Matrix4d(view).translate(a.seen)); }

	/** Draws what is left of parts that gave way to other tiles. */
	private static int ghost(LodManager.Ghost g, List<DynamicGpuData.Transform> list, Vector4f params, CameraRenderState camera, Matrix4f ahead, Anchor[] anchors, Globe globe, Matrix4f extras, FrustumIntersection seen, boolean fast, long now) {
		var t = g.tile();
		float gone = Math.max(0, (now - g.since()) / LodManager.FADE);
		if (t.mesh == null || t.opaque == null || gone >= 1) return 0;
		Vec3 cam = camera.pos;
		t.place = globe.place(t.x0 + t.size / 2.0 - cam.x, t.z0 + t.size / 2.0 - cam.z);
		var box = globe.box(t.place, t.x0, t.mesh.minY, t.z0, t.x0 + t.size, t.mesh.maxY, t.z0 + t.size);
		int in = seen.intersectAab((float) (box.minX - cam.x), (float) (box.minY - cam.y), (float) (box.minZ - cam.z), (float) (box.maxX - cam.x), (float) (box.maxY - cam.y), (float) (box.maxZ - cam.z));
		if (in >= 0) return 0;
		int hidden = ~g.parts();
		// Real chunks have come in the meantime.
		if (way(gap(cam.x, t.x0, t.size), gap(cam.z, t.z0, t.size)) < globe.flat() + 32) for (int p = 0; p < Mesher.PARTS2; p++) if (hidden(t, p, t.size / Mesher.PARTS >> 4, false)) hidden |= 1 << p;
		var mv = new Matrix4f(ahead);
		double ex = cam.x, ey = cam.y, ez = cam.z;
		if (t.place != null) {
			var eye = t.place.invertAffine(new Matrix4d()).transformPosition(new Vector3d());
			ex += eye.x;
			ey += eye.y;
			ez += eye.z;
			if (!fast && anchors == null) mv.mul(new Matrix4f(t.place));
		}
		var way = fast ? extras : IDENTITY;
		var off = offset(fast ? null : t, cam, 0, 0, 0);
		if (anchors != null) {
			var a = anchor(anchors, t, cam);
			mv = on(ahead, a);
			way = face > 0 ? a.extras(globe) : a.extras(t, globe);
			off = new Vector3f();
		} else if (!fast && t.mesh.unit > 1) mv = inUnits(mv, t, cam);
		faces(t, ex, ey, ez, in == FrustumIntersection.INTERSECT && !everything ? beside(t, seen, cam) : 0);
		int transform = list.size();
		list.add(new DynamicGpuData.Transform(mv, params, off, dissolving(way, fast, -1 - gone)));
		return land(DISSOLVING, DISSOLVING, t, transform, hidden, cam);
	}

	private static List<DynamicGpuData.Transform> waiting = List.of();
	private static final Matrix4f preparedView = new Matrix4f();

	/** With a shader pack, Iris only puts the bobbing of the camera into the view after everything was prepared. The distance has to stay with the chunks. */
	public static void upload(CameraRenderState camera) {
		if (waiting.isEmpty()) return;
		var list = waiting;
		waiting = List.of();
		if (!preparedView.equals(camera.viewRotationMatrix)) {
			var moved = new Matrix4f(camera.viewRotationMatrix).mul(preparedView.invertAffine(new Matrix4f()));
			var copy = new ArrayList<DynamicGpuData.Transform>(list.size());
			for (var t : list) copy.add(new DynamicGpuData.Transform(new Matrix4f(moved).mul(t.modelView()), t.colorModulator(), t.modelOffset(), t.textureMatrix()));
			list = copy;
		}
		transforms = RenderSystem.getDynamicUniforms().writeTransforms(list.toArray(DynamicGpuData.Transform[]::new));
	}

	/** Everything seen from the camera moved straight away from it, or towards it. */
	private static Matrix4f away(Matrix4f view, float by) { return new Matrix4f().scaling(by).mul(view); }

	/**
	 * A million blocks away a float is only good for a sixteenth of a block, and through the zoom that is a pixel or more. So
	 * the shader goes out from the place in the middle of the picture, which is worked out here: its way on the map goes into
	 * the extras, and where the camera sees it into the last column of the view.
	 */
	private static void anchor(Globe globe, Matrix4f view, Matrix4f extras) {
		var a = middle(globe, view);
		if (a == null) return;
		var seen = new Matrix4d(view).transformDirection(new Vector3d(a.seen));
		view.m30((float) seen.x).m31((float) seen.y).m32((float) seen.z);
		extras.m12(a.x).m13(a.z);
	}

	/** A place on the sea: blocks from the one the camera is in, the exact way there on the map, and where it is seen from the camera. */
	private record Anchor(int x, int z, double wayX, double wayZ, Vector3d seen) {
		/** The same for all tiles, see pull_place.glsl. Whole numbers in two pieces, each of which a float holds exactly. */
		Matrix4f extras(Globe globe) {
			var cam = globe.cam();
			int ax = (int) Math.floor(cam.x) + x, az = (int) Math.floor(cam.z) + z;
			return new Matrix4f().m02((float) wayX).m03((float) wayZ).m12(ax >> 12).m13(ax & 4095).m22(az >> 12).m33(az & 4095)
				.m20((float) globe.flat()).m21((float) globe.radius()).m32((float) globe.sea() + sink(cam.y - globe.sea()) / 1024);
		}

		/** For the shaders of packs: puts a tile there, see between.glsl. */
		Matrix4f extras(LodManager.Tile t, Globe globe) {
			var cam = globe.cam();
			return new Matrix4f().m02((float) wayX).m03((float) wayZ).m12((float) (t.x0 - Math.floor(cam.x) - x)).m13((float) (t.z0 - Math.floor(cam.z) - z))
				.m20((float) globe.flat()).m21((float) globe.radius()).m22((float) (t.mesh.base - globe.sea()))
				// The whole part is the unit of positions, the rest how much farther away the ground of the sea is.
				.m32(t.mesh.unit + sink(cam.y - globe.sea()) / 1024);
		}
	}

	/**
	 * Packs work out for themselves how deep water is, and from far above the depth they do it with is too rough: they find none at
	 * all, so the ground of the sea shows as if there were no water, or they put foam on it. So all that lies below the sea gets a depth
	 * that is that many blocks farther away.
	 */
	private static float sink(double up) {
		double by = shrink();
		return by == 1 ? 0 : (float) Math.min(1000, .3 * up * by * (1 - by));
	}

	/** Big tiles have positions in bigger units, see Mesh.unit. */
	private static Matrix4f inUnits(Matrix4f m, LodManager.Tile t, Vec3 cam) {
		var o = offset(t, cam, 0, 0, 0);
		return new Matrix4f(m).translate(o).scale(t.mesh.unit).translate(-o.x, -o.y, -o.z);
	}

	/** Below the camera. */
	private static Anchor below(Globe globe) {
		var cam = globe.cam();
		double x = Math.floor(cam.x) - cam.x, z = Math.floor(cam.z) - cam.z;
		return new Anchor(0, 0, x, z, new Vector3d(x, globe.sea() - cam.y, z));
	}

	/** In the middle of the picture. Null if there is none, or it is so close that plain numbers are good enough. */
	private static Anchor middle(Globe globe, Matrix4f view) {
		var cam = globe.cam();
		var d = new Matrix4d(view).transpose().transformDirection(new Vector3d(0, 0, -1)).normalize();
		double side = Math.hypot(d.x, d.z), way = globe.aim(side, d.y);
		if (Double.isNaN(way) || way > 3e7) return null;
		// Whole blocks that a float holds exactly.
		int x = (int) (float) Math.rint(side == 0 ? 0 : d.x / side * way), z = (int) (float) Math.rint(side == 0 ? 0 : d.z / side * way);
		double px = x + Math.floor(cam.x) - cam.x, pz = z + Math.floor(cam.z) - cam.z;
		way = Math.sqrt(px * px + pz * pz);
		double by = way == 0 ? 1 : globe.across(way, globe.sea()) / way;
		var seen = new Vector3d(px * by, globe.up(way, globe.sea()), pz * by);
		return seen.length() < 1000 ? null : new Anchor(x, z, px, pz, seen);
	}

	/** What the fast shader needs: the block the camera is in, in pieces that a float holds exactly, the grass overlay and the ball, onto which it puts every single corner. */
	private static Matrix4f extras(Globe globe) {
		int x = (int) Math.floor(globe.cam().x), z = (int) Math.floor(globe.cam().z);
		return new Matrix4f().m00((float) Math.max(meadow, 1)).m01(x >> 12).m02(x & 4095).m03((float) Math.floor(globe.cam().y)).m10(Looks.overlayU).m11(Looks.overlayV)
			.m20((float) globe.radius()).m21((float) globe.flat()).m22((float) globe.sea()).m32(z >> 12).m33(z & 4095);
	}

	/** From the camera to a tile. Without one: from the camera to the corner of its block, from where the fast shader goes on. */
	private static Vector3f offset(LodManager.Tile t, Vec3 cam, double x, double y, double z) {
		return new Vector3f((float) ((t == null ? Math.floor(cam.x) : t.x0) - cam.x + x), (float) ((t == null ? Math.floor(cam.y) : t.mesh.base) - cam.y + y), (float) ((t == null ? Math.floor(cam.z) : t.z0) - cam.z + z));
	}

	/** Bytes per face in the shared buffers tiles are drawn from right now, 0 if every tile has its own. */
	private static int face;

	/** Whether a tile was made for what is drawn right now. */
	private static boolean fits(Slab.Span s) { return face == (s.slab() == null ? 0 : s.slab().face); }

	private static long[] sorted = new long[4096];
	/** Near land has to come first, as it spares the card what is behind it. Beyond that a rough order will do. */
	private static final int LAYERS = 4;
	/** For tests: called right before and after the draws, with 0 and 1 for land, 2 and 3 for water. */
	public static java.util.function.ObjIntConsumer<RenderPass> timer;

	private static Draws spare = new Draws();

	/** Brings together what lies in the same buffer. */
	private static Draws gather(Draws draws) {
		int n = draws.size;
		if (n > sorted.length) sorted = new long[n * 2];
		for (int i = 0; i < n; i++) sorted[i] = (draws.transform[i] != 0 ? 0 : (1L + (long) i * LAYERS / n) << 48 | (draws.span[i].slab().number & 0xFFFFFFL) << 24) | i;
		Arrays.sort(sorted, 0, n);
		var to = spare;
		for (int i = 0; i < n; i++) {
			int k = (int) (sorted[i] & 0xFFFFFF);
			to.add(draws.span[k], draws.transform[k], draws.first[k], draws.quads[k]);
		}
		draws.clear();
		spare = draws;
		return to;
	}

	/**
	 * What was chosen and written down for one picture is still right for the next ones, as long as the camera moves and turns
	 * only a little and no tile changes. The picture it is chosen for is a little wider for that, the faster it turns the more.
	 * Only near tiles and those that are just appearing are looked at every time.
	 */
	private static final class Held {
		/** Blocks the camera may move, and how far with hills in the way; how long all this holds at most, in ns; and how far the picture may turn. */
		static final double MOVE = .75, HILLS = .02, TURN = Math.toRadians(2.5);
		static final long LONGEST = 80_000_000;
		static LodManager.Tile[] near = new LodManager.Tile[256];
		static int count, quads, drawn, behind, most, veiledTiles, veiledParts;
		static double farthest, range, turned;
		private static final Matrix4f view = new Matrix4f(), projection = new Matrix4f(), last = new Matrix4f();
		private static Vec3 cam = Vec3.ZERO;
		private static LodManager lods;
		private static Object veil, level;
		private static Config.Fog fog;
		private static long version, at;
		private static double leafy, stems, meadow, room;
		private static int levels;
		private static boolean solid;
		private static MappableRingBuffer commands;

		static void near(LodManager.Tile t) {
			if (count == near.length) near = Arrays.copyOf(near, count * 2);
			near[count++] = t;
		}

		/** By how much one view is turned from another. */
		private static double between(Matrix4f a, Matrix4f b) {
			double s = 0;
			for (int c = 0; c < 3; c++) for (int r = 0; r < 3; r++) s += (a.get(c, r) - b.get(c, r)) * (double) (a.get(c, r) - b.get(c, r));
			return Math.sqrt(s / 2);
		}

		static boolean fits(LodManager now, CameraRenderState camera, long time) {
			turned = between(last, camera.viewRotationMatrix);
			last.set(camera.viewRotationMatrix);
			return lods == now && version == now.version && time - at < LONGEST && level == Minecraft.getInstance().level && projection.equals(camera.projectionMatrix)
				&& cam.distanceTo(camera.pos) <= (behind > 0 ? HILLS : MOVE) && between(view, camera.viewRotationMatrix) <= room
				&& leafy == LodRenderer.leafy && stems == LodRenderer.stems && meadow == LodRenderer.meadow && fog == Config.INSTANCE.fog && levels == LodRenderer.levels && solid == LodRenderer.solid
				&& Math.abs(range - now.range) < range * .005 && Veil.holds(veil, camera.pos);
		}

		/** Factor for the picture that makes room for the next ones. */
		static float wider(CameraRenderState camera) {
			room = Math.min(TURN, turned * 3 + 1e-4);
			double half = Math.atan(1 / Math.max(Math.abs(camera.projectionMatrix.m00()), Math.abs(camera.projectionMatrix.m11())));
			return (float) (Math.tan(half) / Math.tan(half + room * 1.02));
		}

		static void keep(LodManager from, CameraRenderState camera, long time, int longest) {
			lods = from;
			version = from.version;
			at = time;
			level = Minecraft.getInstance().level;
			projection.set(camera.projectionMatrix);
			view.set(camera.viewRotationMatrix);
			cam = camera.pos;
			leafy = LodRenderer.leafy;
			stems = LodRenderer.stems;
			meadow = LodRenderer.meadow;
			fog = Config.INSTANCE.fog;
			levels = LodRenderer.levels;
			solid = LodRenderer.solid;
			range = from.range;
			veil = Veil.current();
			veiledTiles = Veil.tiles;
			veiledParts = Veil.parts;
			behind = behindHills;
			farthest = LodRenderer.farthest;
			most = longest;
			commands = write(commands, FAR_LAND, FAR_WATER, FAR_PLANTS, FAR_LEAVES);
		}

		static void drop() {
			lods = null;
			veil = level = null;
			Arrays.fill(near, 0, count, null);
			count = quads = drawn = 0;
			FAR_LAND.clear();
			FAR_WATER.clear();
			FAR_PLANTS.clear();
			FAR_LEAVES.clear();
		}
	}

	/** What to draw, in the form the card reads by itself. Thousands of single calls would cost more time than all the rest. */
	private static MappableRingBuffer COMMANDS;
	private static final int COMMAND = 20;

	/** Whether the card fetches its commands. Where it takes them all in one call anyway there is no need for it. */
	private static boolean fetches() {
		var can = RenderSystem.getDevice().getDeviceInfo().features();
		return can.multiDrawIndirect() && can.drawIndirect() && !can.multiDrawDirectSeparate() && !can.multiDrawDirectInterleaved();
	}

	private static void commands() { COMMANDS = write(COMMANDS, OPAQUE_DRAWS, WATER_DRAWS, DISSOLVING, PLANT_DRAWS, LEAVES); }

	private static MappableRingBuffer write(MappableRingBuffer buffer, Draws... lists) {
		if (!fetches()) return buffer;
		int n = 0;
		for (var d : lists) n += d.size;
		if (n == 0) return buffer;
		if (buffer != null && buffer.size() < n * COMMAND) {
			buffer.close();
			buffer = null;
		}
		if (buffer == null) buffer = new MappableRingBuffer(() -> "SeedHorizon commands", GpuBuffer.USAGE_INDIRECT_PARAMETERS | GpuBuffer.USAGE_MAP_WRITE, Math.max(4096, n * 3 / 2) * COMMAND);
		buffer.rotate();
		try (var view = buffer.currentBuffer().map(false, true)) {
			long to = MemoryUtil.memAddress(view.data());
			int at = 0;
			for (var d : lists) {
				d.commands = at;
				d.in = buffer.currentBuffer();
				for (int i = 0; i < d.size; i++, at++) {
					long p = to + (long) at * COMMAND;
					MemoryUtil.memPutInt(p, d.quads[i] * 6);
					MemoryUtil.memPutInt(p + 4, 1);
					MemoryUtil.memPutInt(p + 8, 0);
					MemoryUtil.memPutInt(p + 12, d.first[i]);
					MemoryUtil.memPutInt(p + 16, 0);
				}
			}
		}
		return buffer;
	}

	/** About as many as there are columns of pixels in the picture. */
	private static final int BINS = 2048;
	/** Per compass direction the steepest slope that is hidden behind terrain already drawn. */
	private static final float[] HORIZON = new float[BINS];

	static double gap(double c, int lo, int size) { return c < lo ? lo - c : Math.max(0, c - lo - size); }

	/** Whether nearer tiles hide this one completely. If not, it hides others in turn. Tiles must come from near to far. */
	private static boolean behindHills(LodManager.Tile t, Vec3 cam, Globe globe) {
		double near = t.sortKey;
		if (near < 1) return false;
		Later.until(near);
		double far = span(t.x0, t.z0, t.size, cam), out = out(t.size, globe);
		if (under(HORIZON, near, far, t.mesh.maxY, out, globe)) return true;
		if (t.mesh.minGround == Integer.MAX_VALUE || t.mesh.holes) return false;
		hides(t, near, far, out, cam, globe);
		return false;
	}

	private static final int LOWS = Mesher.LOWS;
	private static final double[] TURN = new double[(LOWS + 1) * (LOWS + 1)], WAY = new double[(LOWS + 1) * (LOWS + 1)], BESIDE = new double[LOWS], AHEAD = new double[LOWS];

	/** Enters what the ground of this tile hides, square by square. All that is rounded is rounded towards hiding less. */
	private static void hides(LodManager.Tile t, double near, double far, double out, Vec3 cam, Globe globe) {
		// Without zoom the finer look finds hardly more than the tile as a whole.
		int n = narrow ? LOWS : 1, row = n + 1;
		double size = t.size / (double) n, x0 = t.x0 - cam.x, z0 = t.z0 - cam.z, mid = turn(x0 + t.size / 2.0, z0 + t.size / 2.0), from = wrap(mid) * scale + (narrow ? BINS / 2 : 0);
		for (int i = 0; i <= n; i++) for (int k = 0; k <= n; k++) {
			double x = x0 + k * size, z = z0 + i * size;
			TURN[i * row + k] = from + wrap(turn(x, z) - mid) * scale;
			WAY[i * row + k] = way(x, z);
		}
		for (int i = 0; i < n; i++) {
			BESIDE[i] = Math.max(0, Math.max(x0 + i * size, -x0 - (i + 1) * size));
			AHEAD[i] = Math.max(0, Math.max(z0 + i * size, -z0 - (i + 1) * size));
		}
		// The ball bends away ever faster, so a straight line between the two ends of the tile lies below it.
		double sea = globe.sea(), k0 = globe.up(near, sea), k1 = (globe.up(far, sea) - k0) / (far - near), a0 = globe.across(near, sea), a1 = (globe.across(far, sea) - a0) / (far - near), upright = (globe.up(far, sea + 100) - globe.up(far, sea)) / 100;
		for (int i = 0; i < n; i++) for (int k = 0; k < n; k++) {
			int ground = narrow ? t.mesh.low[i * LOWS + k] : t.mesh.minGround, c = i * row + k;
			if (ground == Short.MAX_VALUE) continue;
			double p = TURN[c], q = TURN[c + 1], r = TURN[c + row], s = TURN[c + row + 1];
			// Those whose middle lies in it.
			int b = (int) Math.ceil(Math.min(Math.min(p, q), Math.min(r, s)) - .5), end = (int) Math.floor(Math.max(Math.max(p, q), Math.max(r, s)) - .5);
			if (narrow) {
				b = Math.max(b, 0);
				end = Math.min(end, BINS - 1);
			}
			if (b > end) continue;
			double close = way(BESIDE[k], AHEAD[i]), distant = Math.max(Math.max(WAY[c], WAY[c + 1]), Math.max(WAY[c + row], WAY[c + row + 1]));
			double y = ground - sea, low = k0 + k1 * (distant - near) + (y > 0 ? y * upright : y) - 1 - out, slope = low / (a0 + a1 * ((low > 0 ? distant : close) - near));
			// All the way round, a square can go over the end of the array.
			int turn = Math.floorDiv(b, BINS) * BINS;
			b -= turn;
			end -= turn;
			// The far end of a big tile hides nothing of a small one before it, although the big one begins nearer and comes first.
			if (narrow || low > 0) {
				Later.add(distant, (float) slope, b, end);
				continue;
			}
			raise((float) slope, b, Math.min(end, BINS - 1));
			if (end >= BINS) raise((float) slope, 0, Math.min(end - BINS, BINS - 1));
		}
	}

	/** What hides land, but only land farther away than itself. Kept in steps of a sixteenth of every doubling of the distance. */
	private static final class Later {
		private static final int FIRST = step(1), STEPS = step(1e9) - FIRST + 1;
		private static final int[] head = new int[STEPS];
		private static int[] next = new int[4096], from = new int[4096], to = new int[4096];
		private static float[] slope = new float[4096];
		private static int size, done;

		/** Grows with the distance, evenly enough; the upper bits of a float are nearly a logarithm. */
		private static int step(double way) { return Float.floatToIntBits((float) way) >> 19; }

		static void clear() {
			Arrays.fill(head, -1);
			size = done = 0;
		}

		static void add(double way, float slope, int from, int to) {
			if (size == next.length) {
				int n = size * 2;
				next = Arrays.copyOf(next, n);
				Later.from = Arrays.copyOf(Later.from, n);
				Later.to = Arrays.copyOf(Later.to, n);
				Later.slope = Arrays.copyOf(Later.slope, n);
			}
			int at = Math.clamp(step(way) - FIRST, done, STEPS - 1);
			next[size] = head[at];
			Later.from[size] = from;
			Later.to[size] = to;
			Later.slope[size] = slope;
			head[at] = size++;
		}

		/** From here on nothing nearer than this is asked about. */
		static void until(double way) {
			for (int end = Math.min(step(way) - FIRST, STEPS); done < end; done++) for (int i = head[done]; i >= 0; i = next[i]) {
				raise(slope[i], from[i], Math.min(to[i], BINS - 1));
				if (to[i] >= BINS) raise(slope[i], 0, Math.min(to[i] - BINS, BINS - 1));
			}
		}
	}

	/** Every BLOCK entries of HORIZON are at least this high. Most land lies below that and changes nothing. */
	private static final int BLOCK = 32;
	private static final float[] AT_LEAST = new float[BINS / BLOCK];

	private static void raise(float slope, int from, int to) {
		float[] h = HORIZON;
		for (int b = from; b <= to; ) {
			int block = b / BLOCK, end = Math.min(to, block * BLOCK + BLOCK - 1);
			if (AT_LEAST[block] < slope) {
				if (end - b == BLOCK - 1) AT_LEAST[block] = slope;
				// Without a branch the processor does several at once.
				for (; b <= end; b++) h[b] = Math.max(h[b], slope);
			}
			b = end + 1;
		}
	}

	/** Where the middle of HORIZON looks, as a vector of length 1. */
	private static double aheadX = 1, aheadZ;

	/** A direction as a number from -2 to 2. It grows with the angle, but takes no trigonometry. */
	private static double turn(double x, double z) {
		double ahead = x * aheadX + z * aheadZ, beside = z * aheadX - x * aheadZ, q = beside / (Math.abs(ahead) + Math.abs(beside));
		return ahead >= 0 ? q : beside >= 0 ? 2 - q : -2 - q;
	}

	private static double wrap(double turn) { return turn > 2 ? turn - 4 : turn < -2 ? turn + 4 : turn; }

	/** Zoomed in, all directions kept in HORIZON are around the middle of the screen, or it would lie in one or two of them. */
	private static boolean narrow;
	private static double scale = BINS / 4.0;
	/** The directions that a square covers. */
	private static int first, last;

	private static void look(CameraRenderState camera) {
		var v = camera.viewRotationMatrix;
		var p = camera.projectionMatrix;
		double x = -v.m02(), z = -v.m22(), across = Math.hypot(x, z), corner = Math.sin(Math.atan(Math.hypot(1 / p.m00(), 1 / p.m11())));
		double half = corner < across ? Math.asin(corner / across) * 1.5 : Math.PI;
		narrow = half < Math.PI / 3;
		aheadX = narrow ? x / across : 1;
		aheadZ = narrow ? z / across : 0;
		scale = BINS / (2 * (narrow ? Math.sin(half) / (Math.sin(half) + Math.cos(half)) : 2));
	}

	/** Sets first and last, and returns how far away the farthest corner is. */
	private static double span(int x0, int z0, int size, Vec3 cam) {
		double mid = turn(x0 + size / 2.0 - cam.x, z0 + size / 2.0 - cam.z), lo = 0, hi = 0, far = 0;
		for (int c = 0; c < 4; c++) {
			double x = x0 + (c & 1) * size - cam.x, z = z0 + (c >> 1) * size - cam.z, a = wrap(turn(x, z) - mid);
			lo = Math.min(lo, a);
			hi = Math.max(hi, a);
			far = Math.max(far, way(x, z));
		}
		first = (int) Math.floor((mid + lo) * scale) + (narrow ? BINS / 2 : 0);
		last = (int) Math.floor((mid + hi) * scale) + (narrow ? BINS / 2 : 0);
		return far;
	}

	/** Being flat, tiles stick out of the ball a little. */
	static double out(int size, Globe globe) { return globe.radius() > 0 ? (double) size * size / (4 * globe.radius()) : 0; }

	private static boolean under(float[] horizon, double near, double far, int top, double out, Globe globe) {
		int from = narrow ? Math.max(0, first) : first, to = narrow ? Math.min(BINS - 1, last) : last;
		if (from > to) return false;
		// Seen from above, the middle of a tile can be higher in the picture than both ends.
		double slope = Double.NEGATIVE_INFINITY;
		for (int i = 0; i <= 4; i++) {
			double way = near + (far - near) * i / 4, up = globe.up(way, top) + out;
			slope = Math.max(slope, up / (up > 0 ? globe.across(near, top) : globe.across(far, top)));
		}
		// The ends first, as that is where something is seen most often.
		if (horizon[from & BINS - 1] <= slope || horizon[to & BINS - 1] <= slope) return false;
		for (int b = from; b <= to; b++) if (horizon[b & BINS - 1] <= slope) return false;
		return true;
	}

	/** Zoomed in: what HORIZON was in the last picture when only land nearer than a certain distance had been drawn, two steps per doubling. */
	private static final float[][] UP_TO = new float[48][BINS];
	private static int bands;

	private static int band(double way) { return way <= 1 ? 0 : Math.min(UP_TO.length - 1, (int) (2 * Math.log(way) / Math.log(2))); }

	/** Whether nothing below this height could be seen there in the last picture. */
	private static boolean hiddenBefore(int x0, int z0, int size, int top, Vec3 cam, Globe globe) {
		double near = way(gap(cam.x, x0, size), gap(cam.z, z0, size));
		// A tile as big as this can hold the very hills it would be hidden behind.
		if (!narrow || globe.radius() < 0 || bands < UP_TO.length || near < size * 3.0) return false;
		double far = span(x0, z0, size, cam);
		// Seen from above hills hide next to nothing, and from very high up all slopes are nearly the same number.
		if (cam.y - top > far * .2) return false;
		return under(UP_TO[band(near)], near, far, top, out(size, globe), globe);
	}

	private static LodManager.Tile[] nearest = new LodManager.Tile[1024];
	private static long[] order = new long[1024];
	/** What was on screen in the last picture, if nothing were in front of it. */
	static LodManager.Tile[] faced = {};
	static int inSight;
	/** Per side the parts of the current tile that cannot be seen: they face away or are not on screen. */
	private static final int[] AWAY = new int[6];
	/** Those that are not on screen. */
	private static int offScreen;
	/** Columns and rows of parts, as bits. */
	private static final int COLUMN = 0x1111, ROW = 0xF;

	/** Sides facing away can never be seen, and neither can parts off the screen. */
	private static void faces(LodManager.Tile t, double ex, double ey, double ez, int beside) {
		Arrays.fill(AWAY, beside);
		offScreen = beside;
		int size = t.size / Mesher.PARTS;
		// With room for a camera that moves on a little, see Held.
		if (ey <= t.mesh.minY - 1) AWAY[Mesher.UP] = -1;
		if (ey >= t.mesh.maxY + 1) AWAY[Mesher.DOWN] = -1;
		for (int i = 0; i < Mesher.PARTS; i++) {
			int x = t.x0 + i * size, z = t.z0 + i * size;
			// Things may stick out of their part a little.
			if (ex >= x + size + LEAN + 1) AWAY[Mesher.WEST] |= COLUMN << i;
			if (ex <= x - LEAN - 1) AWAY[Mesher.EAST] |= COLUMN << i;
			if (ez >= z + size + LEAN + 1) AWAY[Mesher.NORTH] |= ROW << i * Mesher.PARTS;
			if (ez <= z - LEAN - 1) AWAY[Mesher.SOUTH] |= ROW << i * Mesher.PARTS;
		}
	}

	private static final double[] BOX = new double[6];
	static final int LEAN = 16;

	/** The parts of a tile at the edge of the screen that are not on it. */
	private static int beside(LodManager.Tile t, FrustumIntersection seen, Vec3 cam) {
		int out = 0;
		float size = t.size / (float) Mesher.PARTS, x0 = (float) (t.x0 - cam.x), z0 = (float) (t.z0 - cam.z), y0 = (float) (t.mesh.minY - cam.y), y1 = (float) (t.mesh.maxY - cam.y);
		for (int p = 0; p < Mesher.PARTS2; p++) {
			float x = x0 + p % Mesher.PARTS * size, z = z0 + p / Mesher.PARTS * size;
			boolean on;
			if (t.place == null) on = seen.testAab(x - LEAN, y0, z - LEAN, x + size + LEAN, y1, z + size + LEAN);
			else {
				// Laid onto the ball a part is still flat, and a sphere around it is found quickly.
				var m = t.place.transformPosition(MIDDLE.set(x + size / 2, (y0 + y1) / 2, z + size / 2));
				on = seen.testSphere((float) m.x, (float) m.y, (float) m.z, (float) Math.sqrt(size * size / 2 + (y1 - y0) * (y1 - y0) / 4) * 1.05f + LEAN);
			}
			if (!on) out |= 1 << p;
		}
		return out;
	}

	/** Whether a tile is certainly not on screen, worked out from a ball around it. Series instead of sines, with room for what they leave out. */
	private static boolean beside(int[] outlines, int i, FrustumIntersection seen, Globe globe) {
		var cam = globe.cam();
		double half = outlines[i + 2] / 2.0, x = outlines[i] + half - cam.x, z = outlines[i + 1] + half - cam.z, way = way(x, z);
		double low = outlines[i + 3], top = outlines[i + 4], high = (low + top) / 2 - globe.sea(), r = globe.radius(), size = half * 1.45 + (top - low) / 2 + LEAN, by = 1;
		if (r != 0 && way > globe.flat()) {
			double a = (way - globe.flat()) / r, a2 = a * a;
			if (Math.abs(a) > .5) return false;
			by = (globe.flat() + (r + high) * a * (1 - a2 / 6)) / way;
			high = high * (1 - a2 / 2) - r * a2 / 2;
			size += (Math.abs(r) + Math.abs(high)) * a2 * a2 / 20;
		}
		return !seen.testSphere((float) (x * by), (float) (high + globe.sea() - cam.y), (float) (z * by), (float) size);
	}

	/** Picture from which on hills are asked again. */
	private static long hillsAgain;
	private static final Vector3d MIDDLE = new Vector3d();
	private static final Matrix4d BACK = new Matrix4d();
	/** Rather a few faces too many than one more call. */
	private static final int BRIDGE = 200;

	static double way(double x, double z) { return Math.sqrt(x * x + z * z); }

	/** Adds one draw per run of visible parts; returns the longest run in quads. hidden: must not be drawn. */
	private static int runs(Draws out, Slab.Span span, int[] parts, int transform, int hidden) {
		int most = 0;
		if (span == null || !fits(span)) return 0;
		// Runs from start to end; end is after the last part that has to be there.
		int start = -1, end = 0;
		for (int f = 0; f < 6; f++) {
			int no = hidden | AWAY[f];
			for (int p = 0, i = f * Mesher.PARTS2; p < Mesher.PARTS2; p++, i++) {
				if (start >= 0 && ((hidden >> p & 1) != 0 && parts[i + 1] > parts[i] || parts[i + 1] - parts[end] > BRIDGE && (no >> p & 1) != 0)) {
					most = Math.max(most, add(out, span, parts, transform, start, end));
					start = -1;
				}
				if ((no >> p & 1) != 0 || parts[i + 1] == parts[i]) continue;
				if (start < 0) start = i;
				end = i + 1;
			}
		}
		return start < 0 ? most : Math.max(most, add(out, span, parts, transform, start, end));
	}

	/** open: for what has open holes. */
	private static int land(Draws out, Draws open, LodManager.Tile t, int transform, int hidden, Vec3 cam) {
		return Math.max(runs(out, t.opaque, t.mesh.opaqueParts, transform, hidden), Math.max(stems(out, open, t, transform, hidden, cam), group(open, t, Mesher.OPEN, Double.MAX_VALUE, transform, hidden, cam)));
	}

	/** Adds the trunks of a tile, if they are wide enough on screen, and its caves where they go on beyond its edge. */
	private static int stems(Draws out, Draws open, LodManager.Tile t, int transform, int hidden, Vec3 cam) {
		int[] parts = t.mesh.opaqueParts;
		if (t.opaque == null || !fits(t.opaque)) return 0;
		int first = Mesher.STEMS * Mesher.PARTS2, most = 0;
		for (int left = t.lone; left != 0; left &= left - 1) {
			int e = Integer.numberOfTrailingZeros(left), s = e / Mesher.PARTS, a = e % Mesher.PARTS;
			int p = s == 0 ? a * Mesher.PARTS : s == 2 ? a * Mesher.PARTS + Mesher.PARTS - 1 : s == 1 ? a : (Mesher.PARTS - 1) * Mesher.PARTS + a, i = (Mesher.BEYOND + s) * Mesher.PARTS2 + p;
			if ((hidden >> p & 1) == 0 && parts[i + 1] > parts[i]) most = Math.max(most, add(out, t.opaque, parts, transform, i, i + 1));
		}
		boolean vines = parts[(Mesher.VINES + 1) * Mesher.PARTS2] > parts[Mesher.VINES * Mesher.PARTS2];
		if (parts[first + 4 * Mesher.PARTS2] == parts[first] && !vines) return most;
		double down = Math.max(0, cam.y - t.mesh.maxY), far = stems * (t.step >= 16 ? 2 : 1);
		if (t.sortKey * t.sortKey + down * down > far * far) return most;
		if (vines) most = Math.max(most, group(open, t, Mesher.VINES, Double.MAX_VALUE, transform, hidden, cam));
		for (int s = 0, i = first; s < 4; s++) for (int p = 0, no = hidden | AWAY[Mesher.SIDES[s]], start = -1; p <= Mesher.PARTS2; p++) {
			boolean seen = p < Mesher.PARTS2 && (no >> p & 1) == 0;
			if (seen && start < 0) start = i + p;
			else if (!seen && start >= 0) {
				if (parts[i + p] > parts[start]) most = Math.max(most, add(out, t.opaque, parts, transform, start, i + p));
				start = -1;
			}
			if (p == Mesher.PARTS2) {
				i += p;
				break;
			}
		}
		return most;
	}

	/** The runs of a tile as they were in the last picture. For most tiles they stay the same for a long time. */
	static final class Runs {
		private long away, more;
		private int[] parts;
		private int[] runs = new int[8];
		private int n, most, all;

		int again(Draws out, Slab.Span span, int[] parts, int transform, int hidden) {
			if (span == null || !fits(span)) return 0;
			long a = 0, b = hidden & 0xFFFF;
			for (int f = 0; f < 3; f++) {
				a = a << 16 | AWAY[f] & 0xFFFF;
				b = b << 16 | AWAY[f + 3] & 0xFFFF;
			}
			if (this.parts != parts || a != away || b != more) {
				int from = out.size, q = quads;
				most = runs(out, span, parts, transform, hidden);
				all = quads - q;
				n = out.size - from;
				if (runs.length < n * 2) runs = new int[n * 2];
				for (int i = 0; i < n; i++) {
					runs[i * 2] = out.first[from + i] - span.first();
					runs[i * 2 + 1] = out.quads[from + i];
				}
				this.parts = parts;
				away = a;
				more = b;
				return most;
			}
			for (int i = 0, first = span.first(); i < n; i++) out.add(span, transform, first + runs[i * 2], runs[i * 2 + 1]);
			quads += all;
			return most;
		}
	}

	/** Adds the grass and flowers of a tile, and what one sees between its leaves. */
	private static int plants(LodManager.Tile t, int transform, int hidden, Vec3 cam) {
		return Math.max(group(meadows, t, Mesher.PLANTS, meadow, transform, hidden, cam), group(meadows, t, Mesher.INSIDE, leafy, transform, hidden, cam));
	}

	/** reach: how far that can be seen. */
	private static int group(Draws out, LodManager.Tile t, int which, double reach, int transform, int hidden, Vec3 cam) {
		int[] parts = t.mesh.opaqueParts;
		int first = which * Mesher.PARTS2, most = 0, start = -1;
		if (t.opaque == null || !fits(t.opaque) || parts[first + Mesher.PARTS2] == parts[first] || Math.max(t.sortKey, cam.y - t.mesh.maxY) > reach) return 0;
		int size = t.size / Mesher.PARTS;
		for (int p = 0; p <= Mesher.PARTS2; p++) {
			boolean seen = p < Mesher.PARTS2 && ((hidden | offScreen) >> p & 1) == 0 && way(gap(cam.x, t.x0 + p % Mesher.PARTS * size, size), gap(cam.z, t.z0 + p / Mesher.PARTS * size, size)) < reach;
			if (seen && start < 0) start = first + p;
			if (!seen && start >= 0) {
				if (parts[first + p] > parts[start]) most = Math.max(most, add(out, t.opaque, parts, transform, start, first + p));
				start = -1;
			}
		}
		return most;
	}

	private static int add(Draws out, Slab.Span span, int[] parts, int transform, int start, int end) {
		int n = parts[end] - parts[start];
		out.add(span, transform, span.first() + parts[start] * 4, n);
		quads += n;
		return n;
	}

	/** Whether shader packs draw something with this. */
	public static boolean forPacks(Object pipeline) { return pipeline == OPAQUE || pipeline == DISSOLVE || pipeline == PLANTS || pipeline == WATER || pulled(pipeline) >= 0 || pipeline == SCENE || pipeline == SCENE_WATER; }

	/** Whether a pack reads these whole faces by itself. */
	private static boolean pulls(Draws d) { return d.size > 0 && d.span[0].slab() != null && d.span[0].slab().face == Mesher.PULL; }

	private static RenderPipeline holes(Draws d) { return !SeedHorizon.shadersActive() ? FAST_OPAQUE_FADE : pulls(d) ? PULL_DISSOLVE : DISSOLVE; }

	private static RenderPipeline plants(Draws d) { return !SeedHorizon.shadersActive() ? FAST_PLANTS : pulls(d) ? PULL_PLANTS : PLANTS; }

	public static void draw(RenderPass pass, boolean water) {
		if (SeedHorizon.shadersActive() && !IrisPortal.drawable()) return;
		var light = Minecraft.getInstance().gameRenderer.levelLightmap();
		if (!water) draw(pass, holes(LEAVES), LEAVES, transforms, light, null);
		if (water || SeedHorizon.shadersActive() || solid) {
			draw(pass, water, water ? WATER_DRAWS : OPAQUE_DRAWS, transforms, light, null);
			draw(pass, water, water ? FAR_WATER : FAR_LAND, transforms, light, null);
		} else {
			draw(pass, FAST_OPAQUE, OPAQUE_DRAWS, transforms, light, null);
			draw(pass, FAST_OPAQUE, FAR_LAND, transforms, light, null);
		}
		if (!water) draw(pass, holes(FAR_LEAVES), FAR_LEAVES, transforms, light, null);
		if (!water) draw(pass, plants(FAR_PLANTS), FAR_PLANTS, transforms, light, null);
		if (!water) draw(pass, holes(DISSOLVING), DISSOLVING, transforms, light, null);
		if (!water) draw(pass, plants(PLANT_DRAWS), PLANT_DRAWS, transforms, light, null);
	}

	/**
	 * All pieces of a tile go to the card in one call. With a shader pack that matters most: Iris sets up its whole program
	 * again for every single call.
	 */
	private static final int TOGETHER = 1024;
	private static final IntBuffer COUNTS = MemoryUtil.memAllocInt(TOGETHER), FIRST = MemoryUtil.memAllocInt(TOGETHER), PARAMETERS = MemoryUtil.memAllocInt(TOGETHER * 3);
	private static final PointerBuffer NO_OFFSETS = MemoryUtil.memCallocPointer(TOGETHER);
	/** For tests. */
	public static int calls;

	/** fog: null for the one of this dimension. */
	static void draw(RenderPass pass, boolean water, Draws draws, GpuBufferSlice[] transforms, GpuTextureView light, GpuBuffer fog) {
		draw(pass, fog == null && SeedHorizon.shadersActive() ? pulls(draws) ? water ? PULL_WATER : PULL_OPAQUE : water ? WATER : OPAQUE : water ? FAST_WATER : Config.INSTANCE.fog == Config.Fog.FADE || Config.INSTANCE.fog == Config.Fog.FOG_AND_FADE ? FAST_OPAQUE_FADE : FAST_OPAQUE, draws, transforms, light, fog);
	}

	private static void draw(RenderPass pass, RenderPipeline pipeline, Draws draws, GpuBufferSlice[] transforms, GpuTextureView light, GpuBuffer fog) {
		if (draws.size == 0) return;
		long t0 = System.nanoTime();
		var mc = Minecraft.getInstance();
		boolean wet = pipeline == FAST_WATER || pipeline == WATER || pipeline == PULL_WATER;
		if (timer != null) timer.accept(pass, wet ? 2 : 0);
		pass.pushDebugGroup(() -> "SeedHorizon");
		pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
		RenderSystem.bindDefaultUniforms(pass);
		if (fog != null) pass.setUniform("Fog", fog);
		pass.setUniform("Sampler0", mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(),
			RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
		pass.setUniform("Sampler2", light, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
		var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		pass.setIndexBuffer(indices.getBuffer(), indices.type());
		var can = RenderSystem.getDevice().getDeviceInfo();
		boolean separate = can.features().multiDrawDirectSeparate(), interleaved = !separate && can.features().multiDrawDirectInterleaved();
		int together = separate ? TOGETHER : interleaved ? Math.min(TOGETHER, can.limits().maxMultiDrawDirectInterleavedDrawCount()) : draws.commands >= 0 ? Integer.MAX_VALUE : 1;
		GpuBuffer vertices = null;
		int transform = -1;
		// Whether Iris has set up its program and may be left out from now on.
		boolean asked = !forPacks(pipeline) || !SeedHorizon.openGl(), ready = false;
		try {
			for (int i = 0, size = draws.size; i < size; ) {
				var span = draws.span[i];
				if (draws.transform[i] != transform) pass.setUniform("DynamicTransforms", transforms[transform = draws.transform[i]]);
				if (span.vertices() != vertices) {
					vertices = span.vertices();
					if (span.slab() == null) pass.setVertexBuffer(0, vertices.slice());
					else {
						// These faces come without a vertex buffer. One left over from before in this pass makes OpenGL in 26.2 fail (portals).
						pass.setVertexBuffer(0, null);
						pass.setUniform(pulled(pipeline) >= 0 ? "seedhorizon_Faces" : "Faces", vertices);
						pass.setUniform(pulled(pipeline) >= 0 ? "seedhorizon_Places" : "Places", span.slab().places);
						// Iris has to pass on the other buffers.
						ready = false;
						asked = !forPacks(pipeline) || !SeedHorizon.openGl();
					}
				}
				int n = 1;
				while (n < together && i + n < size && draws.transform[i + n] == transform && draws.span[i + n].vertices() == vertices) n++;
				IrisFast.skip = ready && IrisFast.move(transforms[transform]);
				IrisFast.asked = false;
				if (n == 1) pass.drawIndexed(draws.quads[i] * 6, 1, 0, draws.first[i], 0);
				else if (draws.commands >= 0) pass.drawIndexedIndirect(draws.in.slice((long) (draws.commands + i) * COMMAND, (long) n * COMMAND), n);
				else if (separate) {
					for (int k = 0; k < n; k++) {
						COUNTS.put(k, draws.quads[i + k] * 6);
						FIRST.put(k, draws.first[i + k]);
					}
					pass.multiDrawIndexed(NO_OFFSETS, COUNTS, FIRST, n);
				} else {
					for (int k = 0; k < n; k++) PARAMETERS.put(k * 3, 0).put(k * 3 + 1, draws.quads[i + k] * 6).put(k * 3 + 2, draws.first[i + k]);
					pass.multiDrawIndexed(PARAMETERS, n, 1, 0);
				}
				if (!asked) {
					asked = true;
					ready = IrisFast.learn(transforms[transform]);
				}
				calls++;
				i += n;
			}
		} finally {
			IrisFast.skip = false;
			if (ready) IrisFast.end();
		}
		pass.popDebugGroup();
		if (timer != null) timer.accept(pass, wet ? 3 : 1);
		SeedHorizon.CPU[2] += System.nanoTime() - t0;
	}

	/** The game's own frustum ends at its render distance, so make one that reaches as far as the LODs. */
	private static Frustum frustum(CameraRenderState camera) {
		var f = new Frustum(camera.viewRotationMatrix, camera.projectionMatrix);
		f.prepare(camera.pos.x, camera.pos.y, camera.pos.z);
		return f;
	}

	public static LodManager.View view(ClientLevel level, CameraRenderState camera) {
		var f = frustum(camera);
		newFrame(level, camera.pos, f);
		double rise = Math.abs(camera.pos.y - level.getSeaLevel()) + 200;
		double real = flatRadius();
		var globe = new Globe(Config.INSTANCE.planet(), real, level.getSeaLevel(), camera.pos);
		// Read from the projection, so it works with any zoom mod, spyglass or field of view setting. Steps keep a
		// smooth zoom from rebuilding tiles all the time.
		double raw = camera.projectionMatrix.m11() * Math.tan(Math.toRadians(35)), zoom = raw < 1.2 ? 1 : Math.pow(1.25, Math.round(Math.log(raw) / Math.log(1.25)));
		var at = BlockPos.containing(camera.pos);
		boolean below = level.hasChunk(at.getX() >> 4, at.getZ() >> 4) && level.getBrightness(net.minecraft.world.level.LightLayer.SKY, at) == 0
			&& level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, at.getX(), at.getZ()) > at.getY() + 4;
		var picture = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
		return new LodManager.View() {
			@Override public double aside(int x0, int z0, int size) {
				var place = globe.place(x0 + size / 2.0 - camera.pos.x, z0 + size / 2.0 - camera.pos.z);
				var box = globe.box(place, x0, level.getSeaLevel(), z0, x0 + size, level.getSeaLevel() + 1, z0 + size);
				var at = picture.transform(new Vector4f((float) (box.minX + box.maxX - 2 * camera.pos.x) / 2, (float) (box.minY + box.maxY - 2 * camera.pos.y) / 2, (float) (box.minZ + box.maxZ - 2 * camera.pos.z) / 2, 1));
				if (at.w <= 0) return 2;
				// Big ones reach far from their middle.
				double half = size / 2.0 * camera.projectionMatrix.m11() / at.w;
				return Math.max(0, Math.max(Math.abs(at.x), Math.abs(at.y)) / at.w - half);
			}
			@Override public double zoom() { return zoom; }
			@Override public Globe inside() { return globe.radius() < 0 ? globe : null; }
			@Override public double real() { return real; }
			@Override public boolean covered(int x0, int z0, int size) { return done(x0 >> 4, z0 >> 4, size >> 4); }
			@Override public double rise() { return rise; }
			@Override public double above(int top) { return top == Integer.MAX_VALUE ? Math.max(0, rise - 456) : Math.max(0, camera.pos.y - top); }
			@Override public long state() {
				// Zoomed in, only what is on screen gets more detail.
				long s = gridState * 31 + Double.hashCode(zoom) + (below ? 7 : 0) + Double.hashCode(Pace.scale) + 17 * Double.hashCode(Pace.finer);
				return zoom > 1 ? s * 31 + camera.viewRotationMatrix.hashCode() : s;
			}
			@Override public long look() { return camera.viewRotationMatrix.hashCode(); }
			@Override public boolean below() { return below; }
			@Override public boolean hidden(int x0, int z0, int size, int top) { return !below && hiddenBefore(x0, z0, size, top, camera.pos, globe); }
			@Override public boolean onScreen(int x0, int z0, int size) {
				var place = globe.place(x0 + size / 2.0 - camera.pos.x, z0 + size / 2.0 - camera.pos.z);
				return f.isVisible(globe.box(place, x0, level.getMinY(), z0, x0 + size, level.getMaxY(), z0 + size));
			}
		};
	}

	private static boolean hidden(LodManager.Tile t, int part, int chunks, boolean around) {
		return chunks <= 8 && covered((t.x0 >> 4) + part % Mesher.PARTS * chunks, (t.z0 >> 4) + part / Mesher.PARTS * chunks, chunks, around);
	}
}
