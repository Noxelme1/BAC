package dev.seedhorizon.gl;

import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import dev.seedhorizon.SeedHorizon;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.ARBClipControl;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/**
 * Draws the distant land with plain OpenGL 3.2. The game's depth has no numbers left for what is further away than its own
 * chunks, so the land gets a depth buffer of its own, in floating point and with the near end at 1. The game's depth is put in
 * there first, and what was drawn is put back afterwards, so that both hide each other as they should.
 */
public final class Painter {
	private Painter() {}

	public enum Kind {
		OPAQUE(false, true), OPAQUE_FADE(true, true), WATER(true, true), PLANTS(true, false);
		final boolean holes, cull;

		Kind(boolean holes, boolean cull) {
			this.holes = holes;
			this.cull = cull;
		}
	}

	/** One of our shaders, and where its settings are. */
	private static final class Program {
		final int id;
		private final String prefix;
		private final Map<String, Integer> places = new HashMap<>();

		/** One that somebody else made and that has our settings among its own. */
		Program(int id) {
			this.id = id;
			prefix = "seedhorizon_";
		}

		Program(String vertex, String fragment, String define) {
			id = GL20C.glCreateProgram();
			prefix = "";
			int v = shader(GL20C.GL_VERTEX_SHADER, vertex, define), f = shader(GL20C.GL_FRAGMENT_SHADER, fragment, define);
			GL20C.glAttachShader(id, v);
			GL20C.glAttachShader(id, f);
			GL20C.glLinkProgram(id);
			if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) throw new IllegalStateException(vertex + ": " + GL20C.glGetProgramInfoLog(id));
			GL20C.glDeleteShader(v);
			GL20C.glDeleteShader(f);
		}

		private static int shader(int type, String name, String define) {
			String text;
			try (InputStream in = Painter.class.getResourceAsStream("/assets/seedhorizon/shaders/" + name)) {
				text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			} catch (IOException e) {
				throw new IllegalStateException(e);
			}
			if (define != null) text = text.replaceFirst("\n", "\n#define " + define + "\n");
			int s = GL20C.glCreateShader(type);
			GL20C.glShaderSource(s, text);
			GL20C.glCompileShader(s);
			if (GL20C.glGetShaderi(s, GL20C.GL_COMPILE_STATUS) == 0) throw new IllegalStateException(name + ": " + GL20C.glGetShaderInfoLog(s));
			return s;
		}

		int at(String name) { return places.computeIfAbsent(name, n -> GL20C.glGetUniformLocation(id, prefix + n)); }
		void set(String name, int v) { GL20C.glUniform1i(at(name), v); }
		void set(String name, float x, float y) { GL20C.glUniform2f(at(name), x, y); }

		void set(String name, Matrix4f m) {
			m.get(0, MATRIX);
			GL20C.glUniformMatrix4fv(at(name), false, MATRIX);
		}
	}

	private static final FloatBuffer MATRIX = MemoryUtil.memAllocFloat(16);
	private static Program plain, holes, in, back;
	/** Of this picture. */
	public static Vector4fc fogColor = new Vector4f();
	public static float fogStart, fogEnd;
	public static String fogText;
	private static int sharp, smooth, exact;
	public static int sharp() { return sharp; }
	public static int smooth() { return smooth; }

	/** A shader pack draws. Its programs by their numbers. */
	private static boolean pack, again;
	private static final Map<Integer, Program> PACK = new HashMap<>();
	private static Matrix4f onScreen;

	private static int id(GpuTexture t) { return ((GlTexture) t).glId(); }

	private static int sampler(int small, int large) {
		int s = GL33C.glGenSamplers();
		GL33C.glSamplerParameteri(s, GL11C.GL_TEXTURE_MIN_FILTER, small);
		GL33C.glSamplerParameteri(s, GL11C.GL_TEXTURE_MAG_FILTER, large);
		GL33C.glSamplerParameteri(s, GL11C.GL_TEXTURE_WRAP_S, GL13C.GL_CLAMP_TO_EDGE);
		GL33C.glSamplerParameteri(s, GL11C.GL_TEXTURE_WRAP_T, GL13C.GL_CLAMP_TO_EDGE);
		return s;
	}

	private static int vao, empty, indices, held, frame, depth, attached, width, height, mainDepth;
	private static boolean clip, broken;
	private static CameraRenderState camera;
	/** The nearest anything is drawn. */
	private static float near = .05f;
	/** For tests. */
	public static int calls, skip;

	/** Nothing works without it, so problems only show once. */
	private static boolean ready() {
		if (plain != null || broken) return !broken;
		try {
			clip = GL.getCapabilities().GL_ARB_clip_control || GL.getCapabilities().OpenGL45;
			if (!clip) near = 4;
			plain = new Program("lod.vsh", "lod.fsh", null);
			holes = new Program("lod.vsh", "lod.fsh", "HOLES");
			in = new Program("screen.vsh", "depth_in.fsh", null);
			back = new Program("screen.vsh", "depth_back.fsh", null);
			vao = GL30C.glGenVertexArrays();
			empty = GL30C.glGenVertexArrays();
			indices = GL15C.glGenBuffers();
			sharp = sampler(GL11C.GL_NEAREST_MIPMAP_LINEAR, GL11C.GL_NEAREST);
			smooth = sampler(GL11C.GL_LINEAR, GL11C.GL_LINEAR);
			exact = sampler(GL11C.GL_NEAREST, GL11C.GL_NEAREST);
			for (var p : new Program[]{plain, holes}) {
				GL31C.glUniformBlockBinding(p.id, GL31C.glGetUniformBlockIndex(p.id, "Places"), PLACES);
				GlStateManager._glUseProgram(p.id);
				p.set("Sampler0", 0);
				p.set("Sampler2", 2);
				p.set("Faces", 3);
			}
			for (var p : new Program[]{in, back}) {
				GlStateManager._glUseProgram(p.id);
				p.set("Depth", 0);
			}
		} catch (RuntimeException e) {
			broken = true;
			SeedHorizon.LOG.error("The distant land cannot be drawn on this graphics card", e);
		}
		return !broken;
	}

	/** Not one of the first ones, which others may expect to stay as they are. */
	private static final int PLACES = 7;

	/** Before the first draw of a picture. */
	public static boolean begin(CameraRenderState c) { return begin(c, false, false); }

	/** pack: a shader pack draws. again: the land is there already, and the game has added to the picture since then. */
	public static boolean begin(CameraRenderState c, boolean pack, boolean again) {
		if (!ready()) return false;
		Painter.pack = pack;
		Painter.again = again;
		// The numbers are given out anew when the pack changes.
		if (pack && !again) PACK.clear();
		var main = Minecraft.getInstance().getMainRenderTarget();
		int color = id(main.getColorTexture()), far = id(main.getDepthTexture());
		if (frame == 0 || width != main.width || height != main.height || attached != color || mainDepth != far) resize(main.width, main.height, color, far);
		camera = c;
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, frame);
		GlStateManager._viewport(0, 0, width, height);
		GlStateManager._disableBlend();
		GlStateManager._disableCull();
		GlStateManager._colorMask(false, false, false, false);
		GlStateManager._enableDepthTest();
		GlStateManager._depthFunc(again ? GL11C.GL_GREATER : GL11C.GL_ALWAYS);
		GlStateManager._depthMask(true);
		if (again && clip) ARBClipControl.glClipControl(GL20C.GL_LOWER_LEFT, ARBClipControl.GL_ZERO_TO_ONE);
		screen(in, mainDepth);
		GlStateManager._colorMask(true, true, true, true);
		GlStateManager._depthFunc(GL11C.GL_GEQUAL);
		if (clip) ARBClipControl.glClipControl(GL20C.GL_LOWER_LEFT, ARBClipControl.GL_ZERO_TO_ONE);
		var p = new Matrix4f(c.seen);
		if (clip) p.m02(0).m12(0).m22(0).m32(near);
		else p.m02(0).m12(0).m22(0).m32(near);
		onScreen = p;
		if (pack) return true;
		dress();
		// Only the rows that make a place on the screen. How far away something is comes straight from the fourth one.
		for (var program : new Program[]{plain, holes}) {
			GlStateManager._glUseProgram(program.id);
			program.set("ProjMat", p);
			GL20C.glUniform4f(program.at("FogColor"), fogColor.x(), fogColor.y(), fogColor.z(), fogColor.w());
			program.set("FogRange", fogStart, fogEnd);
		}
		return true;
	}

	/** What our own programs read. */
	private static void dress() {
		GlStateManager._glBindVertexArray(vao);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE2);
		GlStateManager._bindTexture(id(Minecraft.getInstance().gameRenderer.lightTexture().getTextureView().texture()));
		GL33C.glBindSampler(2, smooth);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		var blocks = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
		GlStateManager._bindTexture(id(blocks.getTexture()));
		GL33C.glBindSampler(0, sharp);
	}

	/** Between solid land and water: tells Veil what there is. Not with a shader pack. */
	public static void look(Object level, Look veil) {
		// near / way, or half of that and a half where the card can only do that.
		veil.take(depth, width, height, clip ? 0 : .5f, clip ? near : near / 2, camera, level);
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, frame);
		GlStateManager._viewport(0, 0, width, height);
		GlStateManager._enableDepthTest();
		GlStateManager._depthFunc(GL11C.GL_GEQUAL);
		dress();
	}

	public interface Look { void take(int depth, int w, int h, float a, float b, CameraRenderState camera, Object level); }

	/** For passes over the whole picture. */
	public static void empty() { GlStateManager._glBindVertexArray(empty); }

	public static int program(String vertex, String fragment, String define) { return new Program(vertex, fragment, define).id; }

	/** For texelFetch. */
	public static void picture(int unit, int texture) {
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + unit);
		GlStateManager._bindTexture(texture);
		GL33C.glBindSampler(unit, exact);
	}

	/** After the last one: everything as the game had it, and its depth knows about the land. */
	public static void end() {
		if (pack) dev.seedhorizon.compat.IrisDraw.end();
		GL13C.glActiveTexture(GL13C.GL_TEXTURE3);
		GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, 0);
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		if (clip) ARBClipControl.glClipControl(GL20C.GL_LOWER_LEFT, ARBClipControl.GL_NEGATIVE_ONE_TO_ONE);
		var main = Minecraft.getInstance().getMainRenderTarget();
		var device = (GlDevice) RenderSystem.getDevice();
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, ((GlTexture) main.getColorTexture()).getFbo(device.directStateAccess(), main.getDepthTexture()));
		GlStateManager._disableBlend();
		GlStateManager._disableCull();
		GlStateManager._colorMask(false, false, false, false);
		GlStateManager._depthMask(true);
		// Only where the land is in front of what the game had, so rounding cannot move anything of its own.
		GlStateManager._depthFunc(GL11C.GL_LESS);
		screen(back, depth);
		GlStateManager._colorMask(true, true, true, true);
		GlStateManager._depthFunc(GL11C.GL_LEQUAL);
		GlStateManager._enableCull();
		GL33C.glBindSampler(0, 0);
		GL33C.glBindSampler(2, 0);
		GlStateManager._glUseProgram(0);
		GlStateManager._glBindVertexArray(0);
		// It would take its own settings to be still in place.
		var encoder = (GlCommandEncoder) device.createCommandEncoder();
		encoder.lastPipeline = null;
		encoder.lastProgram = null;
	}

	private static void screen(Program p, int texture) {
		GlStateManager._glUseProgram(p.id);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		GlStateManager._bindTexture(texture);
		GL33C.glBindSampler(0, exact);
		p.set("Planes", camera.a(), camera.b());
		p.set("Near", near, clip ? 1 : 0);
		if (p == in) GL20C.glUniform1f(p.at("Again"), again ? 1 : 0);
		GlStateManager._glBindVertexArray(empty);
		GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
	}

	private static void resize(int w, int h, int color, int gameDepth) {
		if (frame == 0) frame = GL30C.glGenFramebuffers();
		if (depth == 0) depth = GL11C.glGenTextures();
		width = w;
		height = h;
		attached = color;
		mainDepth = gameDepth;
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		GlStateManager._bindTexture(depth);
		GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
		GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
		GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL13C.GL_CLAMP_TO_EDGE);
		GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL13C.GL_CLAMP_TO_EDGE);
		GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, w, h, 0, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
		GlStateManager._glBindFramebuffer(GL30C.GL_FRAMEBUFFER, frame);
		GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, color, 0);
		GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth, 0);
		int state = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
		if (state != GL30C.GL_FRAMEBUFFER_COMPLETE) SeedHorizon.LOG.error("The buffer for the distant land is not complete: {}", state);
	}

	private static final int TOGETHER = 1024;
	private static final IntBuffer COUNTS = MemoryUtil.memAllocInt(TOGETHER), FIRST = MemoryUtil.memAllocInt(TOGETHER);
	private static final PointerBuffer NO_OFFSETS = MemoryUtil.memCallocPointer(TOGETHER);

	/** n pieces in the order they come. first: vertex. */
	public static void draw(Kind kind, int n, int[] transform, GpuBuffer[] faces, GpuBuffer[] places, int[] first, int[] quads, DynamicGpuData.Transform[] transforms) {
		if (n == 0 || (skip >> kind.ordinal() & 1) != 0) return;
		var p = kind.holes ? holes : plain;
		if (kind.cull) GlStateManager._enableCull();
		else GlStateManager._disableCull();
		if (kind == Kind.WATER) {
			GlStateManager._enableBlend();
			GlStateManager._blendFuncSeparate(GL11C.GL_SRC_ALPHA, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ONE, GL11C.GL_ZERO);
		} else GlStateManager._disableBlend();
		int texture = 3, block = PLACES;
		if (pack) {
			// Theirs goes from 0 to 1, and is a + b * ours.
			float near = clip ? Painter.near : Painter.near / 2, from = clip ? 0 : .5f, b = -camera.b() * .5f / near;
			int id = dev.seedhorizon.compat.IrisDraw.use(kind, onScreen, depth, camera.a() * .5f + .5f - b * from, b);
			if (id == 0) return;
			p = PACK.computeIfAbsent(id, Program::new);
			texture = dev.seedhorizon.compat.IrisDraw.FACES;
			block = dev.seedhorizon.compat.IrisDraw.PLACES;
			GlStateManager._glBindVertexArray(vao);
		} else GlStateManager._glUseProgram(p.id);
		int most = 0;
		for (int i = 0; i < n; i++) most = Math.max(most, quads[i]);
		index(most);
		GpuBuffer bound = null;
		int t = -1;
		for (int i = 0; i < n; ) {
			if (transform[i] != t) {
				var m = transforms[t = transform[i]];
				p.set("ModelViewMat", m.modelView());
				p.set("TextureMat", m.textureMatrix());
				GL20C.glUniform4f(p.at("ColorModulator"), m.colorModulator().x, m.colorModulator().y, m.colorModulator().z, m.colorModulator().w);
				GL20C.glUniform3f(p.at("ModelOffset"), m.modelOffset().x, m.modelOffset().y, m.modelOffset().z);
			}
			if (faces[i] != bound) {
				bound = faces[i];
				GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + texture);
				GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, bound.texture());
				GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
				GL30C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, block, places[i].id);
			}
			int k = 0;
			for (; k < TOGETHER && i + k < n && transform[i + k] == t && faces[i + k] == bound; k++) {
				COUNTS.put(k, quads[i + k] * 6);
				FIRST.put(k, first[i + k]);
			}
			GL32C.nglMultiDrawElementsBaseVertex(GL11C.GL_TRIANGLES, MemoryUtil.memAddress(COUNTS), GL11C.GL_UNSIGNED_INT, MemoryUtil.memAddress(NO_OFFSETS), k, MemoryUtil.memAddress(FIRST));
			calls++;
			i += k;
		}
	}

	/** Two triangles for each face, the same for all. */
	private static void index(int quads) {
		GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, indices);
		if (quads <= held) return;
		held = Math.max(quads * 3 / 2, 16384);
		var b = MemoryUtil.memAllocInt(held * 6);
		for (int i = 0; i < held; i++) b.put(i * 4).put(i * 4 + 1).put(i * 4 + 2).put(i * 4 + 2).put(i * 4 + 3).put(i * 4);
		GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, b.flip(), GL15C.GL_STATIC_DRAW);
		MemoryUtil.memFree(b);
	}

	/** Compiles the shaders while a loading screen is open. */
	public static void warm() {
		if (ready()) GlStateManager._glUseProgram(0);
	}
}
