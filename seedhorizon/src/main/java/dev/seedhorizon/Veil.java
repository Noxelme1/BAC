package dev.seedhorizon;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

/**
 * Finds land that is hidden behind trees, houses and hills. After the solid blocks of a picture the graphics card shrinks the
 * depth step by step, keeping the farthest and the nearest thing in each square, and looks up for every part of every tile
 * whether all of its box lies behind that. Only the answers come back, one pixel per tile, two or three pictures later.
 * All doubts count as visible: what a moving camera may uncover, blocks that were taken away, the edge of the screen.
 * Animals are not in this depth, as they run about.
 */
public final class Veil {
	/** Shots on the way at once, steps of the depth (the first one halves it), tiles in a row of the answer, and the most tiles; also in veil.fsh. */
	private static final int SHOTS = 4, STEPS = 6, ROW = 64, MOST = 8000;
	/** Pairs of numbers before the first tile, and for each tile. */
	private static final int HEAD = 16, EACH = 8;
	private static final GpuFormat FORMAT = GpuFormat.RG32_FLOAT, ANSWER = GpuFormat.RGBA8_UNORM;
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("SeedHorizon depth", FORMAT);
	private static final RenderPassLayout ANSWERS = RenderPassLayout.simple("SeedHorizon hidden", ANSWER);
	private static final String[] NAMES = {"Depth0", "Depth1", "Depth2", "Depth3", "Depth4", "Depth5"};
	private static final RenderPipeline FIRST = shrink("depth", "FIRST"), NEXT = shrink("depth_next");
	private static final RenderPipeline LOOK = look();

	private static RenderPipeline shrink(String name, String... defines) {
		var b = RenderPipeline.builder()
			.withLocation(SeedHorizon.id("pipeline/" + name))
			.withVertexShader(SeedHorizon.id("core/depth"))
			.withFragmentShader(SeedHorizon.id("core/depth"))
			.withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL));
		for (String d : defines) b.withShaderDefine(d);
		return b.build();
	}

	private static RenderPipeline look() {
		var in = BindGroupLayout.builder();
		for (String n : NAMES) in.withUniform(n, UniformType.COMBINED_IMAGE_SAMPLER);
		return RenderPipeline.builder()
			.withLocation(SeedHorizon.id("pipeline/veil"))
			.withVertexShader(SeedHorizon.id("core/depth"))
			.withFragmentShader(SeedHorizon.id("core/veil"))
			.withBindGroupLayout(in.withUniform("Tiles", UniformType.TEXEL_BUFFER, GpuFormat.RG32_UINT).build())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL))
			.build();
	}

	/** Blocks that the bobbing view moves the camera, and at most how often to look, in ns. */
	private static final double BOB = .15;
	private static final long PAUSE = 25_000_000;

	private static final class Shot {
		GpuBuffer buffer;
		boolean busy;
		Vec3 cam;
		Object level;
		/** The answer holds for so many blocks around the camera, and for so many ns. */
		double reach;
		long at, window;
		int number, changes, count;
		LodManager.Tile[] tiles = {};
		Mesher.Mesh[] meshes = {};
	}

	private static final Shot[] ring = new Shot[SHOTS];
	private static final GpuTexture[] small = new GpuTexture[STEPS];
	private static final GpuTextureView[] smallView = new GpuTextureView[STEPS];
	private static GpuTexture found;
	private static GpuTextureView foundView;
	private static MappableRingBuffer asked;
	private static int screenW, screenH, number, changes;
	private static long last;
	/** How long after its picture an answer came, in ns. */
	public static long took = 50_000_000;
	private static Vec3 before = Vec3.ZERO;

	/** What is known. Tile.veil holds the answer for each tile. */
	private record Answer(int number, Vec3 cam, double reach, long at, long window, Object level, int changes) {}
	private static Answer answer, current;
	private static Vec3 eye = Vec3.ZERO;
	/** What the land of a picture was chosen by. */
	private record Chosen(Answer by, int changes) {}

	/** For tests: how many tiles and parts were left out, whether to work at all, and whether to keep the last answer. */
	public static int tiles, parts;
	public static boolean off, frozen;

	/** With a pack as well, as long as it draws into the same depth as the game. Not for the other dimension behind a portal, which has a camera of its own. */
	static boolean packs() { return !FarView.drawing && !dev.seedhorizon.compat.IrisFar.ON; }

	private Veil() {}

	/** For tests: how far the camera may move until a new answer is needed. */
	public static double reach() { return answer == null ? 0 : answer.reach; }

	/**
	 * A block changed. If one is gone that was in the way, everything in that direction counts as visible until there is a new look. Seaweed grows and leaves count their way to the trunk all the time, which uncovers nothing.
	 * Nor does what happens in dark caves, like gravel that falls right after the land was made: whoever looks in from outside sees only more rock behind it.
	 */
	public static void changed(Level level, BlockPos p, BlockState old, BlockState now) {
		if (old.isAir() || now.canOcclude() || old.getBlock() instanceof LiquidBlock) return;
		var was = old.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		if (!was.isEmpty() && (old.getBlock() != now.getBlock() || was != now.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) && (lit(level, p) || !lit(level, BlockPos.containing(before)))) gone[changes++ % MOST_GONE] = p.immutable();
	}

	/** The last blocks that are gone, the newest at changes - 1. With more of them since the last look nothing counts as hidden. */
	private static final int MOST_GONE = 64;
	private static final BlockPos[] gone = new BlockPos[MOST_GONE];
	/** For this picture, for each of them: the way there along the ground, and how fast what it may have uncovered gets wider with the distance. */
	private static final double[] goneX = new double[MOST_GONE], goneZ = new double[MOST_GONE], goneWide = new double[MOST_GONE];
	private static int since;

	/** Notes the blocks that went away after an answer. False if there are too many or one is too close. */
	private static boolean uncovered(Answer a, Vec3 cam) {
		since = 0;
		if (changes - a.changes >= MOST_GONE) return false;
		for (int i = a.changes; i < changes; i++) {
			var p = gone[i % MOST_GONE];
			double x = p.getX() + .5 - cam.x, z = p.getZ() + .5 - cam.z, way = Math.sqrt(x * x + z * z), wide = 1 + a.reach;
			if (way < wide * 1.5) return false;
			goneX[since] = x / way;
			goneZ[since] = z / way;
			goneWide[since++] = wide / (way - wide);
		}
		return true;
	}

	private static boolean uncovered(LodManager.Tile t, Vec3 cam) {
		double x = t.x0 + t.size / 2.0 - cam.x, z = t.z0 + t.size / 2.0 - cam.z, half = t.size * .7072 + 4;
		for (int i = 0; i < since; i++) {
			double ahead = x * goneX[i] + z * goneZ[i] + half;
			if (ahead > 0 && Math.abs(x * goneZ[i] - z * goneX[i]) < half + ahead * goneWide[i]) return true;
		}
		return false;
	}

	/** Whether daylight gets to one of the blocks around. */
	private static boolean lit(Level level, BlockPos p) {
		if (level.getBrightness(LightLayer.SKY, p) > 0) return true;
		for (var d : net.minecraft.core.Direction.values()) if (level.getBrightness(LightLayer.SKY, p.relative(d)) > 0) return true;
		return false;
	}

	static void forget() {
		answer = null;
		for (var s : ring) if (s != null) s.number = 0;
	}

	/** Whether it is time for another look. */
	public static boolean wants() {
		if (off || frozen || Config.INSTANCE.planet() < 0 || SeedHorizon.shadersActive() && !packs() || !SeedHorizon.active() || System.nanoTime() - last < PAUSE) return false;
		for (var s : ring) if (s == null || !s.busy) return true;
		return false;
	}

	/** After the solid blocks of a picture and before everything that moves, with no pass open. */
	public static void take(RenderTarget main, CameraRenderState camera, Object level) {
		var lods = SeedHorizon.lods();
		if (main.getDepthTexture() == null || lods == null) return;
		if (small[0] == null || main.width != screenW || main.height != screenH) resize(main.width, main.height);
		Shot s = null;
		for (var r : ring) if (!r.busy) s = r;
		if (s == null) return;
		long time = System.nanoTime();
		// The answer has to last until the next one is there: this pause and a few pictures.
		double frame = 1e9 / Math.max(5, net.minecraft.client.Minecraft.getInstance().getFps()), gone = (time - last) / 1e9;
		double speed = camera.pos.distanceTo(before) / gone;
		s.window = (long) Math.min(6e8, PAUSE * (speed == 0 ? 8 : 3) + frame * 2 + took * 2);
		s.reach = speed == 0 ? .1 : .1 + BOB + speed * 1.3 * s.window / 1e9;
		s.at = last = time;
		before = camera.pos;
		// So fast that anything may come into view.
		if (s.reach > 16) return;
		s.number = ++number;
		s.changes = changes;
		s.cam = camera.pos;
		s.level = level;
		s.count = Math.min(MOST, LodRenderer.inSight);
		if (s.tiles.length < s.count) {
			s.tiles = new LodManager.Tile[s.count * 5 / 4];
			s.meshes = new Mesher.Mesh[s.count * 5 / 4];
		}
		if (s.count == 0) return;
		s.busy = true;
		if (asked == null) asked = new MappableRingBuffer(() -> "SeedHorizon parts", GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_MAP_WRITE, (HEAD + MOST * EACH) * 8);
		asked.rotate();
		ask(s, camera);
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		for (int i = 0; i < STEPS; i++) try (var pass = encoder.createRenderPass(() -> "SeedHorizon depth", LAYOUT, smallView[i], Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(i == 0 ? FIRST : NEXT, pass.activeSubpass()));
			pass.setUniform("InSampler", i == 0 ? main.getDepthTextureView() : smallView[i - 1], sampler);
			pass.draw(3, 1, 0, 0);
		}
		try (var pass = encoder.createRenderPass(() -> "SeedHorizon hidden", ANSWERS, foundView, Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(LOOK, pass.activeSubpass()));
			for (int i = 0; i < STEPS; i++) pass.setUniform(NAMES[i], smallView[i], sampler);
			pass.setUniform("Tiles", asked.currentBuffer());
			int rows = Math.ceilDiv(s.count, ROW);
			pass.enableScissor(0, 0, ROW, rows);
			pass.draw(3, 1, 0, 0);
		}
		encoder.copyTextureToBuffer(found, s.buffer, 0, 0);
		var shot = s;
		RenderSystem.queueFencedTask(() -> {
			if (shot.number != 0 && !shot.buffer.isClosed()) try (var view = shot.buffer.map(true, false)) {
				answered(shot, view.data());
			}
			Arrays.fill(shot.tiles, null);
			Arrays.fill(shot.meshes, null);
			shot.level = null;
			shot.busy = false;
		});
	}

	/** Writes down the camera and the boxes of all tiles, for veil.fsh. */
	private static void ask(Shot s, CameraRenderState camera) {
		var cam = camera.pos;
		var globe = LodRenderer.globe(cam);
		var p = camera.projectionMatrix;
		var view = new Matrix4f(p).mul(camera.viewRotationMatrix);
		// Bent land moves a little more than the camera does.
		double shift = s.reach * Math.max(Math.abs(p.m00()) * screenW, Math.abs(p.m11()) * screenH) / 2 * (globe.radius() > 0 ? 1.5 : 1) * 1.4;
		try (var map = asked.currentBuffer().map(false, true)) {
			long to = MemoryUtil.memAddress(map.data());
			for (int i = 0; i < 16; i++) MemoryUtil.memPutFloat(to + i * 4L, view.get(i >> 2, i & 3));
			float[] more = {p.m22(), p.m32(), screenW, screenH, (float) globe.radius(), (float) globe.flat(), (float) (globe.sea() - cam.y), (float) shift, (float) s.reach, s.count};
			for (int i = 0; i < more.length; i++) MemoryUtil.memPutFloat(to + 64 + i * 4L, more[i]);
			for (int i = 0; i < s.count; i++) {
				var t = LodRenderer.faced[i];
				var mesh = t.mesh;
				s.tiles[i] = t;
				s.meshes[i] = mesh;
				long at = to + (HEAD + (long) i * EACH) * 8;
				boolean near = mesh == null || LodRenderer.way(LodRenderer.gap(cam.x, t.x0, t.size), LodRenderer.gap(cam.z, t.z0, t.size)) < 1;
				// Size 0: do not look.
				MemoryUtil.memPutFloat(at + 8, near ? 0 : t.size);
				if (near) continue;
				MemoryUtil.memPutFloat(at, (float) (t.x0 - cam.x));
				MemoryUtil.memPutFloat(at + 4, (float) (t.z0 - cam.z));
				MemoryUtil.memPutFloat(at + 12, (float) (mesh.minY - cam.y));
				MemoryUtil.memPutFloat(at + 16, (float) (LodRenderer.out(t.size, globe) + .1));
				for (int k = 0; k < Mesher.PARTS2; k++) MemoryUtil.memPutShort(at + 24 + k * 2L, (short) (mesh.tops[k] == Integer.MIN_VALUE ? 65535 : Math.clamp(mesh.tops[k] - mesh.minY, 0, 65534)));
			}
		}
	}

	private static void answered(Shot s, ByteBuffer data) {
		for (int i = 0; i < s.count; i++) {
			var t = s.tiles[i];
			int bits = data.get(i * 4) & 255 | (data.get(i * 4 + 1) & 255) << 8;
			t.veiled[s.number & 1] = s.meshes[i];
			t.veil[s.number & 1] = (long) s.number << 32 | (bits == (1 << Mesher.PARTS2) - 1 ? -1 : bits) & 0xFFFFFFFFL;
		}
		long needed = System.nanoTime() - s.at;
		took = Math.max(needed, took - (took >> 3));
		answer = new Answer(s.number, s.cam, s.reach, s.at, s.window, s.level, s.changes);
	}

	private static void resize(int w, int h) {
		if (small[0] != null) {
			for (int i = 0; i < STEPS; i++) {
				smallView[i].close();
				small[i].close();
			}
		}
		screenW = w;
		screenH = h;
		var device = RenderSystem.getDevice();
		for (int i = 0; i < STEPS; i++) {
			w = Math.ceilDiv(w, 2);
			h = Math.ceilDiv(h, 2);
			small[i] = device.createTexture("SeedHorizon depth", GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, FORMAT, w, h, 1, 1);
			smallView[i] = device.createTextureView(small[i]);
		}
		forget();
		if (found != null) return;
		int rows = Math.ceilDiv(MOST, ROW) + 1 & ~1;
		found = device.createTexture("SeedHorizon hidden", GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC, ANSWER, ROW, rows, 1, 1);
		foundView = device.createTextureView(found);
		for (int i = 0; i < SHOTS; i++) {
			var s = ring[i] = new Shot();
			s.buffer = device.createBuffer(() -> "SeedHorizon hidden", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, ROW * rows * 4L);
		}
	}

	/** What hidden() goes by for this picture. */
	static Object current() { return current == null ? null : new Chosen(current, changes); }

	/** Whether what was found out with an answer, or without one, still holds for a camera there. */
	static boolean holds(Object with, Vec3 cam) {
		if (off) return with == null;
		if (with instanceof Chosen(var a, int then)) return then == changes && (frozen || System.nanoTime() - a.at < a.window) && cam.distanceTo(a.cam) <= a.reach;
		return answer == null || System.nanoTime() - answer.at > answer.window;
	}

	/** Before the land of a picture is drawn. */
	static void begin(Vec3 cam, Object level) {
		tiles = parts = 0;
		var a = answer;
		current = a != null && !off && a.level == level && uncovered(a, eye = cam) && (frozen || System.nanoTime() - a.at < a.window) && cam.distanceTo(a.cam) <= a.reach ? a : null;
	}

	/** The parts of a tile that lie behind something. All bits: nothing of it can be seen. */
	static int hidden(LodManager.Tile t) {
		// A tile that was built anew since then may be higher.
		if (current == null || t.veiled[current.number & 1] != t.mesh) return 0;
		long v = t.veil[current.number & 1];
		return (int) (v >> 32) == current.number && (int) v != 0 && !uncovered(t, eye) ? (int) v : 0;
	}
}
