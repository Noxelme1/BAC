package dev.seedhorizon.compat;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.seedhorizon.Looks;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.gl.Painter;
import java.util.Arrays;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;

/** Lets a shader pack draw the distant land with its own terrain programs, see PackShaders. Only loaded when Iris is installed. Render thread. */
public final class IrisDraw {
	private IrisDraw() {}

	/** Far above everything Iris and the game use. */
	public static final int FACES = 40, PLACES = 30;
	private static final int IDS = 41;
	/** ON: these are our tiles. SHADED: old packs expect the light of each side in the colour. APART: how open a corner is goes into the alpha. HOLES: some pixels are left out. */
	private static final int ON = 1, SHADED = 2, APART = 4, HOLES = 8;

	private static ExtendedShader active;
	private static ShaderKey key;
	private static int frame, theirs, theirKind;
	private static int ids, idsWide, idsHigh, looks, sprites;
	private static Object idsOf;
	private static final java.util.Set<Object> TOLD = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

	/** As the pack knows them: walking moves the camera in the first one. */
	public static Matrix4f view() { return new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()); }
	public static Matrix4f projection() { return new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferProjection()); }

	private static IrisRenderingPipeline pipeline() { return Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline p ? p : null; }

	/**
	 * The pack's program for this kind of land, ready to draw into the pack's pictures, but with our depth. 0 if it has none that knows our tiles.
	 * seen: puts places onto the screen. a, b: turn our depth into the one the game would have.
	 */
	public static int use(Painter.Kind kind, Matrix4f seen, int depth, float a, float b) {
		var pipeline = pipeline();
		if (pipeline == null) return 0;
		var k = switch (kind) {
			case OPAQUE -> ShaderKey.TERRAIN_SOLID;
			case WATER -> ShaderKey.TERRAIN_TRANSLUCENT;
			default -> ShaderKey.TERRAIN_CUTOUT;
		};
		var program = pipeline.getShaderMap().getShader(k);
		if (!(program instanceof ExtendedShader iris)) return 0;
		int id = program.getId();
		if (k == key) {
			flags(id, kind);
			return id;
		}
		end();
		if (GL20C.glGetUniformLocation(id, "seedhorizon_Flags") < 0) {
			if (TOLD.add(program)) SeedHorizon.LOG.warn("This shader pack has no program for {} that can draw the distant land", k);
			return 0;
		}
		var mc = Minecraft.getInstance();
		var blocks = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
		pipeline.setOverridePhase(kind == Painter.Kind.WATER ? WorldRenderingPhase.TERRAIN_TRANSLUCENT : kind == Painter.Kind.OPAQUE ? WorldRenderingPhase.TERRAIN_SOLID : WorldRenderingPhase.TERRAIN_CUTOUT);
		blocks.setFilter(false, mc.options.mipmapLevels().get() > 0);
		mc.gameRenderer.lightTexture().turnOnLightLayer();
		RenderSystem.setShaderTexture(0, blocks.getId());
		pipeline.onSetShaderTexture(blocks.getId());
		// From far above everything is smaller and as much nearer, see LodRenderer.shrink.
		if (iris.MODEL_VIEW_MATRIX != null) iris.MODEL_VIEW_MATRIX.set(view().scale((float) dev.seedhorizon.LodRenderer.shrink()));
		if (iris.PROJECTION_MATRIX != null) iris.PROJECTION_MATRIX.set(seen);
		if (iris.TEXTURE_MATRIX != null) iris.TEXTURE_MATRIX.set(new Matrix4f());
		if (iris.COLOR_MODULATOR != null) iris.COLOR_MODULATOR.set(1f, 1f, 1f, 1f);
		if (iris.CHUNK_OFFSET != null) iris.CHUNK_OFFSET.set(0f, 0f, 0f);
		if (iris.FOG_START != null) iris.FOG_START.set(RenderSystem.getShaderFogStart());
		if (iris.FOG_END != null) iris.FOG_END.set(RenderSystem.getShaderFogEnd());
		if (iris.FOG_COLOR != null) iris.FOG_COLOR.set(RenderSystem.getShaderFogColor());
		if (iris.FOG_SHAPE != null) iris.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
		if (iris.SCREEN_SIZE != null) iris.SCREEN_SIZE.set((float) mc.getWindow().getWidth(), (float) mc.getWindow().getHeight());
		if (iris.GAME_TIME != null) iris.GAME_TIME.set(RenderSystem.getShaderGameTime());
		iris.apply();
		active = iris;
		key = k;
		frame = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
		theirKind = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
		theirs = theirKind == GL11C.GL_TEXTURE ? GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) : 0;
		GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth, 0);

		int places = GL31C.glGetUniformBlockIndex(id, "seedhorizon_Places");
		if (places >= 0) GL31C.glUniformBlockBinding(id, places, PLACES);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(id, "seedhorizon_Faces"), FACES);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(id, "seedhorizon_Ids"), IDS);
		GL20C.glUniform2f(GL20C.glGetUniformLocation(id, "seedhorizon_Depth"), a, b);
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + IDS);
		GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, blocks.getId());
		ids(GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH), GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT));
		flags(id, kind);
		return id;
	}

	private static void flags(int id, Painter.Kind kind) {
		var s = WorldRenderingSettings.INSTANCE;
		GL20C.glUniform1i(GL20C.glGetUniformLocation(id, "seedhorizon_Flags"), ON | (s.shouldDisableDirectionalShading() ? 0 : SHADED) | (s.shouldUseSeparateAo() ? APART : 0) | (kind == Painter.Kind.OPAQUE ? 0 : HOLES));
	}

	/** What the pack calls the blocks, by where their pictures are in the atlas. It knows water and leaves by that. */
	private static void ids(int wide, int high) {
		var map = WorldRenderingSettings.INSTANCE.getBlockStateIds();
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + IDS);
		if (ids == 0) ids = GL11C.glGenTextures();
		GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, ids);
		GL33C.glBindSampler(IDS, 0);
		if (idsOf != map || idsWide != wide || idsHigh != high || looks != Looks.count() || sprites != Looks.spriteCount()) {
			idsOf = map;
			idsWide = wide;
			idsHigh = high;
			looks = Looks.count();
			sprites = Looks.spriteCount();
			int w = Math.max(1, wide >> 4), h = Math.max(1, high >> 4);
			int[] cells = new int[w * h];
			Arrays.fill(cells, -1);
			if (map != null) {
				for (int i = 0; i < sprites; i++) put(cells, w, h, Looks.sprite(i), SeedHorizon.plant(i), map);
				for (int i = 0; i < looks; i++) {
					var l = Looks.get(i);
					put(cells, w, h, l.top(), l.state(), map);
					put(cells, w, h, l.side(), l.state(), map);
				}
			}
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
			GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
			GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
			GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
			GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
			GL15C.glBindBuffer(org.lwjgl.opengl.GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
			GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32I, w, h, 0, GL30C.GL_RED_INTEGER, GL11C.GL_INT, cells);
		}
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
	}

	private static void put(int[] cells, int w, int h, Looks.Sprite s, BlockState state, it.unimi.dsi.fastutil.objects.Object2IntMap<BlockState> map) {
		if (state == null) return;
		int id = map.getOrDefault(state, -1), at = Math.min(h - 1, Math.round(s.v0() * idsHigh) >> 4) * w + Math.min(w - 1, Math.round(s.u0() * idsWide) >> 4);
		if (id >= 0 || cells[at] < 0) cells[at] = id;
	}

	/** Everything as the pack had it. */
	public static void end() {
		if (active == null) return;
		GL20C.glUniform1i(GL20C.glGetUniformLocation(active.getId(), "seedhorizon_Flags"), 0);
		GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, frame);
		GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, theirs, 0);
		active.clear();
		active = null;
		key = null;
		var p = pipeline();
		if (p != null) p.setOverridePhase(null);
	}
}
