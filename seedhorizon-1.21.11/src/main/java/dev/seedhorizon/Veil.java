package dev.seedhorizon;

import com.mojang.blaze3d.opengl.GlStateManager;
import dev.seedhorizon.gl.CameraRenderState;
import dev.seedhorizon.gl.GpuBuffer;
import dev.seedhorizon.gl.Painter;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/**
 * Finds land that is hidden behind trees, houses and hills. After the solid blocks of a picture the graphics card shrinks the
 * depth step by step, keeping the farthest and the nearest thing in each square, and looks up for every part of every tile
 * whether all of its box lies behind that. Only the answers come back, one pixel per tile, two or three pictures later.
 * All doubts count as visible: what a moving camera may uncover, blocks that were taken away, the edge of the screen.
 * Animals are not in this depth, as they run about. The main version does the same by the game's own means, here it is plain OpenGL.
 */
public final class Veil {
	/** Shots on the way at once, steps of the depth (the first one halves it), tiles in a row of the answer, and the most tiles; also in veil.fsh. */
	private static final int SHOTS = 4, STEPS = 6, ROW = 64, MOST = 8000, ROWS = (MOST + ROW - 1) / ROW + 1 & ~1;
	/** Pairs of numbers before the first tile, and for each tile. */
	private static final int HEAD = 16, EACH = 8;
	/** Blocks that the bobbing view moves the camera, and at most how often to look, in ns. */
	private static final double BOB = .15;
	private static final long PAUSE = 25_000_000;
	/** The pause right now: longer where hardly anything is hidden, as from high up, since looking takes the card some time, too. */
	private static long pause = PAUSE;

	private static final class Shot {
		/** What was asked, and where the answer goes. */
		final GpuBuffer asked = new GpuBuffer((HEAD + MOST * EACH) * 8L, GL15C.GL_STREAM_DRAW), answer = new GpuBuffer(ROW * ROWS * 4L, GL15C.GL_STREAM_READ);
		/** Until the card is done. */
		long fence;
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
	private static final int[] small = new int[STEPS], frames = new int[STEPS];
	private static int found, foundFrame;
	private static int first, next, look;
	private static final ByteBuffer ASK = MemoryUtil.memAlloc((HEAD + MOST * EACH) * 8), HEARD = MemoryUtil.memAlloc(ROW * ROWS * 4);
	private static int screenW, screenH, number, changes;
	private static long last;
	private static boolean broken;
	/** How long after its picture an answer came, in ns. */
	public static long took = 50_000_000;
	private static Vec3 before = Vec3.ZERO;

	/** What is known. Tile.veil holds the answer for each tile. */
	private record Answer(int number, Vec3 cam, double reach, long at, long window, Object level, int changes) {}
	private static Answer answer, current;

	/** For tests: how many tiles and parts were left out, whether to work at all, and whether to keep the last answer. */
	public static int tiles, parts;
	public static boolean off, frozen;

	private Veil() {}

	/** For tests: how far the camera may move until a new answer is needed. */
	public static double reach() { return answer == null ? 0 : answer.reach; }

	/** A block changed. If one is gone that was in the way, wait for a new look. Seaweed grows and leaves count their way to the trunk all the time, which uncovers nothing. */
	public static void changed(BlockState old, BlockState now) {
		if (old.isAir() || now.canOcclude() || old.getBlock() instanceof LiquidBlock) return;
		var was = old.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		if (!was.isEmpty() && (old.getBlock() != now.getBlock() || was != now.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO))) changes++;
	}

	static void forget() {
		answer = null;
		for (var s : ring) if (s != null) s.number = 0;
	}

	/** Looks whether the card has answered. */
	static void listen() {
		for (var s : ring) {
			if (s == null || s.fence == 0) continue;
			int state = GL32C.glClientWaitSync(s.fence, 0, 0);
			if (state == GL32C.GL_TIMEOUT_EXPIRED) continue;
			GL32C.glDeleteSync(s.fence);
			s.fence = 0;
			if (s.number != 0 && state != GL32C.GL_WAIT_FAILED) {
				GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, s.answer.id);
				// The card is done with it, so nobody has to wait.
				long from = GL30C.nglMapBufferRange(GL31C.GL_COPY_READ_BUFFER, 0, s.count * 4L, GL30C.GL_MAP_READ_BIT);
				if (from != 0) {
					MemoryUtil.memCopy(from, MemoryUtil.memAddress(HEARD), s.count * 4L);
					if (GL15C.glUnmapBuffer(GL31C.GL_COPY_READ_BUFFER)) answered(s, HEARD);
				}
				GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
			}
			Arrays.fill(s.tiles, null);
			Arrays.fill(s.meshes, null);
			s.level = null;
		}
	}

	/** Whether it is time for another look. */
	static boolean wants() {
		if (off || frozen || broken || Config.INSTANCE.planet() < 0 || SeedHorizon.shadersActive() || System.nanoTime() - last < pause) return false;
		for (var s : ring) if (s == null || s.fence == 0) return true;
		return false;
	}

	/**
	 * After the solid land of a picture and before water and everything that moves. depth: what there is, for which a + b / way holds.
	 * The caller puts its own things back in place afterwards.
	 */
	static void take(int depth, int w, int h, float a, float b, CameraRenderState camera, Object level) {
		if (small[0] == 0 || w != screenW || h != screenH) resize(w, h);
		if (broken) return;
		Shot s = null;
		for (var r : ring) if (r.fence == 0) s = r;
		if (s == null) return;
		long time = System.nanoTime();
		// The answer has to last until the next one is there: this pause and a few pictures.
		double frame = 1e9 / Math.max(5, Minecraft.getInstance().getFps()), gone = (time - last) / 1e9;
		double speed = camera.pos.distanceTo(before) / gone;
		s.window = (long) Math.min(6e8, pause * (speed == 0 ? 8 : 3) + frame * 2 + took * 2);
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
		ask(s, camera, a, b);

		GlStateManager._disableDepthTest();
		GlStateManager._disableBlend();
		GlStateManager._disableCull();
		Painter.empty();
		for (int i = 0; i < STEPS; i++) {
			GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, frames[i]);
			GlStateManager._viewport(0, 0, step(screenW, i), step(screenH, i));
			GlStateManager._glUseProgram(i == 0 ? first : next);
			Painter.picture(0, i == 0 ? depth : small[i - 1]);
			GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
		}
		GlStateManager._glUseProgram(look);
		for (int i = 0; i < STEPS; i++) Painter.picture(i, small[i]);
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + STEPS);
		GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, s.asked.texture());
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		int rows = (s.count + ROW - 1) / ROW;
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, foundFrame);
		GlStateManager._viewport(0, 0, ROW, ROWS);
		GlStateManager._enableScissorTest();
		GlStateManager._scissorBox(0, 0, ROW, rows);
		GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
		GlStateManager._disableScissorTest();
		GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, s.answer.id);
		GlStateManager._pixelStore(GL11C.GL_PACK_ROW_LENGTH, 0);
		GL11C.glReadPixels(0, 0, ROW, rows, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 0L);
		GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
		for (int i = STEPS; i >= 0; i--) {
			GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + i);
			if (i == STEPS) GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, 0);
			else GL33C.glBindSampler(i, 0);
		}
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		s.fence = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
	}

	/** Writes down the camera and the boxes of all tiles, for veil.fsh. */
	private static void ask(Shot s, CameraRenderState camera, float a, float b) {
		var cam = camera.pos;
		var globe = LodRenderer.globe(cam);
		var p = camera.seen;
		var view = new Matrix4f(p).mul(camera.viewRotationMatrix);
		// Bent land moves a little more than the camera does.
		double shift = s.reach * Math.max(Math.abs(p.m00()) * screenW, Math.abs(p.m11()) * screenH) / 2 * (globe.radius() > 0 ? 1.5 : 1) * 1.4;
		long to = MemoryUtil.memAddress(ASK);
		for (int i = 0; i < 16; i++) MemoryUtil.memPutFloat(to + i * 4L, view.get(i >> 2, i & 3));
		float[] more = {-a, b, screenW, screenH, (float) globe.radius(), (float) globe.flat(), (float) (globe.sea() - cam.y), (float) shift, (float) s.reach, s.count};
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
		s.asked.write(0, ASK.position(0).limit((HEAD + s.count * EACH) * 8));
		ASK.clear();
	}

	private static void answered(Shot s, ByteBuffer data) {
		int hidden = 0;
		for (int i = 0; i < s.count; i++) {
			var t = s.tiles[i];
			int bits = data.get(i * 4) & 255 | (data.get(i * 4 + 1) & 255) << 8;
			hidden += Integer.bitCount(bits);
			t.veiled[s.number & 1] = s.meshes[i];
			t.veil[s.number & 1] = (long) s.number << 32 | (bits == (1 << Mesher.PARTS2) - 1 ? -1 : bits) & 0xFFFFFFFFL;
		}
		pause = hidden * 6 < s.count * Mesher.PARTS2 ? PAUSE * 4 : PAUSE;
		long needed = System.nanoTime() - s.at;
		took = Math.max(needed, took - (took >> 3));
		answer = new Answer(s.number, s.cam, s.reach, s.at, s.window, s.level, s.changes);
	}

	/** How big the picture is after some steps. */
	private static int step(int size, int i) { return (size + (2 << i) - 1) >> i + 1; }

	private static void resize(int w, int h) {
		screenW = w;
		screenH = h;
		forget();
		try {
			for (int i = 0; i < STEPS; i++) {
				if (small[i] == 0) {
					small[i] = GL11C.glGenTextures();
					frames[i] = GL30C.glGenFramebuffers();
				}
				target(small[i], frames[i], GL30C.GL_RG32F, step(w, i), step(h, i), GL30C.GL_RG, GL11C.GL_FLOAT);
			}
			if (found != 0) return;
			target(found = GL11C.glGenTextures(), foundFrame = GL30C.glGenFramebuffers(), GL11C.GL_RGBA8, ROW, ROWS, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
			first = Painter.program("depth.vsh", "depth.fsh", "FIRST");
			next = Painter.program("depth.vsh", "depth.fsh", null);
			look = Painter.program("depth.vsh", "veil.fsh", null);
			for (int p : new int[]{first, next, look}) {
				GlStateManager._glUseProgram(p);
				GL20C.glUniform1i(GL20C.glGetUniformLocation(p, "InSampler"), 0);
				for (int i = 0; i < STEPS; i++) GL20C.glUniform1i(GL20C.glGetUniformLocation(p, "Depth" + i), i);
				GL20C.glUniform1i(GL20C.glGetUniformLocation(p, "Tiles"), STEPS);
			}
			for (int i = 0; i < SHOTS; i++) ring[i] = new Shot();
		} catch (RuntimeException e) {
			// Everything is drawn then, as it always was.
			broken = true;
			SeedHorizon.LOG.warn("Cannot look for land that is hidden on this graphics card", e);
		}
	}

	private static void target(int texture, int frame, int format, int w, int h, int order, int kind) {
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		GlStateManager._bindTexture(texture);
		for (int filter : new int[]{GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_TEXTURE_MAG_FILTER}) GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, filter, GL11C.GL_NEAREST);
		GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, format, w, h, 0, order, kind, (ByteBuffer) null);
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, frame);
		GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, texture, 0);
		int state = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
		if (state != GL30C.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("frame buffer " + state);
	}

	/** What hidden() goes by for this picture. */
	static Object current() { return current; }

	/** Whether what was found out with an answer, or without one, still holds for a camera there. */
	static boolean holds(Object with, Vec3 cam) {
		if (off) return with == null;
		if (with instanceof Answer a) return a.changes == changes && (frozen || System.nanoTime() - a.at < a.window) && cam.distanceTo(a.cam) <= a.reach;
		return answer == null || System.nanoTime() - answer.at > answer.window;
	}

	/** Before the land of a picture is drawn. */
	static void begin(Vec3 cam, Object level) {
		tiles = parts = 0;
		var a = answer;
		current = a != null && !off && a.level == level && a.changes == changes && (frozen || System.nanoTime() - a.at < a.window) && cam.distanceTo(a.cam) <= a.reach ? a : null;
	}

	/** The parts of a tile that lie behind something. All bits: nothing of it can be seen. */
	static int hidden(LodManager.Tile t) {
		// A tile that was built anew since then may be higher.
		if (current == null || t.veiled[current.number & 1] != t.mesh) return 0;
		long v = t.veil[current.number & 1];
		return (int) (v >> 32) == current.number ? (int) v : 0;
	}
}
