package dev.seedhorizon;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.seedhorizon.compat.IrisPortal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

/** Draws the other dimension into a picture of its own and shows it in the portal. */
public final class PortalRenderer {
	static final RenderPipeline SOLID = pipeline("solid", ColorTargetState.DEFAULT, "SOLID");
	static final RenderPipeline CLEAR = pipeline("clear", new ColorTargetState(BlendFunction.TRANSLUCENT), "CLEAR");
	static final RenderPipeline WINDOW = pipeline("window", ColorTargetState.DEFAULT, "WINDOW");
	static final RenderPipeline SKY = pipeline("sky", ColorTargetState.DEFAULT, "SKY");

	private static RenderPipeline pipeline(String name, ColorTargetState color, String define) {
		return RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withLocation(SeedHorizon.id("pipeline/portal_" + name))
			.withVertexShader(SeedHorizon.id("core/portal"))
			.withFragmentShader(SeedHorizon.id("core/portal"))
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER2)
			.withVertexBinding(0, PortalScene.FORMAT)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withColorTargetState(color)
			.withDepthStencilState(define.equals("SKY") ? new DepthStencilState(CompareOp.ALWAYS_PASS, false) : DepthStencilState.DEFAULT)
			.withCull(false)
			.withShaderDefine(define)
			.build();
	}

	private static final ConcurrentLinkedQueue<PortalScene> GONE = new ConcurrentLinkedQueue<>();
	private static TextureTarget picture;
	private static Lightmap light;
	private static GpuBuffer quad;
	private static Opening quadFor;
	/** On servers the ordinary surface stays in the chunk, so the view goes just in front of it. */
	private static float quadAt;
	private static GpuBufferSlice quadTransform;
	/** For the test. */
	public static int drawnSections;
	public static boolean shown;

	static void leave(PortalScene s) { GONE.add(s); }

	/** No world is open. Nothing of the last one must stay in memory. */
	static void forget() {
		for (var l : new Portals.Link[]{current, arrival}) if (l != null) l.scene.close();
		current = arrival = marked = null;
		through = null;
		standIn = null;
		PortalScene s;
		while ((s = GONE.poll()) != null) s.free();
		FarView.forget();
		if (picture != null) picture.destroyBuffers();
		picture = null;
	}

	/** The portal on screen last. */
	private static Portals.Link current;
	private static long currentAt;
	/** For the test: what was drawn right after stepping through. */
	public static final StringBuilder log = new StringBuilder();
	/** Whether the game has handled enough packets for this frame, begun at the given time. */
	public static boolean busy(long since) {
		if (arrival == null) return false;
		long now = System.nanoTime();
		return now - since > 6_000_000 && now - arrivedAt < 1_500_000_000L;
	}

	/** Lets the player move as soon as there is ground to walk on. */
	public interface Loads { void seedhorizon$loaded(LocalPlayer p); }

	/** The one the player just stepped through: its scene stays until the real chunks are built. */
	private static Portals.Link arrival;
	private static long arrivedAt;
	/** A portal the player stands in or just came out of. It is open, not a view back, until somebody has passed its middle. */
	private static Opening through;
	private static double throughSide;

	/** Whether the new dimension is on screen already, so that nothing needs to be loaded behind a screen. */
	public static boolean arrive(ClientLevel level) {
		var l = current;
		if (l == null || !l.ready() || !Portals.replaced() || level.dimension() != l.to) return false;
		if (arrival != null && arrival != l) GONE.add(arrival.scene);
		arrival = l;
		arrivedAt = System.nanoTime();
		through = l.there;
		throughSide = 0;
		return true;
	}

	/** The game's server is a step behind. Taking its position would pull the player back for a moment. */
	public static boolean walksOn(net.minecraft.world.entity.Entity who, Vec3 told, boolean relative) {
		if (arrival == null || relative || System.nanoTime() - arrivedAt > 1_000_000_000L || who.level().dimension() != arrival.to) return false;
		return Math.abs(told.y - who.getY()) < 1.5 && told.subtract(who.position()).horizontalDistance() < 1.5;
	}

	/**
	 * The game keeps the player from moving until the first chunk is built, which nobody notices behind its loading screen.
	 * Here it is enough that the blocks around are known.
	 */
	public static boolean mayGo(LocalPlayer p) {
		if (arrival == null || p.level().dimension() != arrival.to || System.nanoTime() - arrivedAt > 5_000_000_000L) return false;
		int x = p.getBlockX(), z = p.getBlockZ();
		// The client's world says of every chunk that it is there.
		for (int cz = z - 2 >> 4; cz <= z + 2 >> 4; cz++) for (int cx = x - 2 >> 4; cx <= x + 2 >> 4; cx++) if (p.level().getChunkSource().getChunkNow(cx, cz) == null) return false;
		return true;
	}

	private static Vec3 lastPos = Vec3.ZERO, lastOld = Vec3.ZERO, lastMotion = Vec3.ZERO;
	private static boolean lastSprint;
	private static float lastYaw, lastPitch;

	/** Until the game's server says where exactly the player is, the new one stands at the origin. */
	public static void place(LocalPlayer p) {
		if (arrival == null || p == null || p.level().dimension() != arrival.to || System.nanoTime() - arrivedAt > 1_000_000_000L) return;
		var at = arrival.here.to(arrival.there, lastPos);
		boolean turned = arrival.here.axis() != arrival.there.axis();
		p.snapTo(at.x, at.y, at.z, lastYaw + (turned ? 90 : 0), lastPitch);
		p.setDeltaMovement(turned ? new Vec3(-lastMotion.z, lastMotion.y, lastMotion.x) : lastMotion);
		p.setSprinting(lastSprint);
		p.setYHeadRot(p.getYRot());
		p.setOldPosAndRot();
		// The frames until the next tick go on between the last two places.
		var old = arrival.here.to(arrival.there, lastOld);
		p.xo = p.xOld = old.x;
		p.yo = p.yOld = old.y;
		p.zo = p.zOld = old.z;
		// Light and fog of the old dimension would stay for a moment.
		Minecraft.getInstance().gameRenderer.mainCamera().attributeProbe().reset();
		settle(p);
	}

	private static void settle(LocalPlayer p) {
		var gr = Minecraft.getInstance().gameRenderer;
		gr.mainCamera().attributeProbe().tick(p.level(), p.getEyePosition());
		gr.lightmapRenderStateExtractor.tick();
	}

	/** The game forgets the colours of light and fog once more while it changes the world, and would only look for them in its next tick. */
	static void beforeFrame(LocalPlayer p) {
		if (arrival != null && p != null && p.level().dimension() == arrival.to && System.nanoTime() - arrivedAt < 200_000_000L) settle(p);
	}

	/** The biome where the player just arrived, or null. In quarters of blocks, like the game asks. */
	public static net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome(net.minecraft.client.multiplayer.ClientLevel level, int x, int y, int z) {
		return arrival == null || level.dimension() != arrival.to ? null : arrival.scene.biome(x, y, z);
	}

	/** Whether the scene shows this chunk in place of the real one. */
	static boolean standsIn(int cx, int cz) { return arrival != null && arrival.scene.complete(cx, cz); }

	private static Portals.Link marked;
	/** Only for tests: from now on way() counts for the portal in sight. */
	public static void mark() { marked = Portals.link; }
	/** Only for tests: how far the camera has got through the marked portal, in the direction it was entered, or NaN. */
	public static double way(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, Vec3 cam, double side) {
		if (marked == null) return Double.NaN;
		if (dimension == marked.from) return -side * marked.here.side(cam);
		var back = marked.there.to(marked.here, cam);
		return -side * marked.here.side(back);
	}
	public static double side(Vec3 cam) { return marked == null ? 0 : Math.signum(marked.here.side(cam)); }

	/** Only for tests. */
	public static String window() { return "window at " + quadAt + " of " + quadFor + " drawn " + (quadTransform != null) + " veil in land of " + LodRenderer.veil; }

	/** Only for tests: how far from the middle of the portal just used somebody stands. */
	public static double past(Vec3 p) { return arrival == null ? Double.NaN : Math.abs(arrival.there.side(p)); }

	/** Only for tests: what must be gone once the world is left. */
	public static Object[] held() { return new Object[]{Portals.link, Portals.link == null ? null : Portals.link.scene, FarView.level}; }
	public static long onCard() { return PortalScene.onCard; }

	/** Only for tests: where the portal leads. */
	public static Vec3 exit() { return Portals.link == null ? null : Portals.link.there.foot(); }

	/** Whether the player just came through, so the usual dizziness is out of place. */
	public static boolean smooth() { return Portals.replaced() && (through != null || current != null && current.ready()); }

	private static Batch standIn;

	private static void standIn(ClientLevel level, CameraRenderState camera) {
		standIn = null;
		if (arrival == null) return;
		var scene = arrival.scene;
		long now = System.nanoTime();
		if (level.dimension() != arrival.to || now - arrivedAt > 30_000_000_000L || !scene.fits()) {
			GONE.add(scene);
			arrival = null;
			return;
		}
		var cam = camera.pos;
		int rd = Minecraft.getInstance().options.getEffectiveRenderDistance(), missing = 0;
		var left = new ArrayList<PortalScene.Section>();
		for (var s : scene.sections) {
			int cx = s.x >> 4, cz = s.z >> 4;
			if (LodRenderer.built(level, cx, s.y + 8, cz, cam, rd)) {
				if (s.real == 0) s.real = now;
				if (now - s.real > 200_000_000) continue;
			} else s.real = 0;
			left.add(s);
			double d = Math.hypot(s.x + 8 - cam.x, s.z + 8 - cam.z);
			if (d < Math.min(rd - 2, 5) * 16) missing++;
		}
		if (missing == 0 && now - arrivedAt > 1_000_000_000L) {
			GONE.add(scene);
			arrival = null;
			return;
		}
		if (log.length() < 600) log.append("[").append(left.size()).append(" of ").append(scene.sections.size()).append(" at ").append(cam).append(" yaw ").append(camera.yRot).append("]");
		standIn = batch(left, new Matrix4f(camera.viewRotationMatrix), projection(camera), cam, new Vector4f(0, 0, 0, 1), arrival.air);
	}

	/** Within the pass that draws the world, in place of chunks that are still on their way. */
	public static void standIn(RenderPass pass, boolean water) {
		if (standIn == null || SeedHorizon.shadersActive() && !packed()) return;
		run(pass, pipeline(water), standIn, water, Minecraft.getInstance().gameRenderer.levelLightmap());
	}

	/** Packs draw it with their programs for blocks. */
	private static RenderPipeline pipeline(boolean water) {
		if (packed()) return water ? LodRenderer.SCENE_WATER : LodRenderer.SCENE;
		return water ? CLEAR : SOLID;
	}

	/** Whether the view back stays off for now. */
	private static boolean justThrough(Opening o, Vec3 cam) {
		if (through == null) return false;
		double side = through.side(cam);
		if (throughSide == 0) throughSide = side;
		if (through.distance(cam) > 4 || side * throughSide < 0) through = null;
		return o.equals(through);
	}

	private record Draw(GpuBuffer vertices, int transform, int quads) {}

	/** Before the frame's own passes, when its projection is already set. */
	public static void frame(CameraRenderState camera) {
		PortalScene old;
		for (int n = GONE.size(); n > 0 && (old = GONE.poll()) != null; n--) if (arrival != null && arrival.scene == old || current != null && current.scene == old && System.nanoTime() - currentAt < 2_000_000_000L) GONE.add(old); else old.free();
		shown = false;
		quadTransform = null;
		var mc = Minecraft.getInstance();
		PortalScene.style = SeedHorizon.packLayout();
		if (mc.level != null) standIn(mc.level, camera);
		if (mc.player != null) {
			lastPos = mc.player.position();
			lastOld = new Vec3(mc.player.xo, mc.player.yo, mc.player.zo);
			lastMotion = mc.player.getDeltaMovement();
			lastSprint = mc.player.isSprinting();
			lastYaw = mc.player.getYRot();
			lastPitch = mc.player.getXRot();
		}
		var l = Portals.link;
		// The game's server changes the dimension a little earlier, but the old scene is still needed then.
		if (l != null && mc.level != null && l.from == mc.level.dimension()) {
			current = l;
			currentAt = System.nanoTime();
		}
		boolean here = l != null && mc.level != null && mc.level.dimension() == l.from && Portals.shows() && (Portals.own || l.here.distance(camera.pos) < 64);
		var lods = SeedHorizon.beyond(here ? l : null);
		if (!here) {
			if (l == null) FarView.forget();
			return;
		}
		var scene = l.scene;
		scene.upload();
		boolean ready = true;
		if (packed()) try {
			FarView.look(l, l.here.to(l.there, camera.pos), camera.yRot, camera.xRot);
			ready = IrisPortal.ready(FarView.level);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.error("This shader pack or version of Iris cannot draw the world behind portals", e);
			broken = true;
			return;
		}
		var cam = camera.pos;
		var o = l.here;
		var foot = o.foot();
		double w = o.width() / 2.0;
		var box = o.alongX() ? new AABB(foot.x - w, foot.y, foot.z, foot.x + w, foot.y + o.height(), foot.z) : new AABB(foot.x, foot.y, foot.z - w, foot.x, foot.y + o.height(), foot.z + w);
		var frustum = new Frustum(camera.viewRotationMatrix, projection(camera));
		frustum.prepare(cam.x, cam.y, cam.z);
		if (justThrough(o, cam) || !frustum.isVisible(box)) return;
		window(o, cam);
		float part = 0;
		if (scene.nearDone && ready) {
			if (scene.shownAt == 0) scene.shownAt = System.nanoTime();
			part = Math.min(1, (System.nanoTime() - scene.shownAt) / 4e8f);
			if (!picture(l, camera, lods, box)) part = 0;
		}
		quadTransform = RenderSystem.getDynamicUniforms().writeTransforms(new DynamicGpuData.Transform(new Matrix4f(camera.viewRotationMatrix), new Vector4f(part, 0, 0, 0),
			new Vector3f((float) (o.corner().getX() - cam.x), (float) (o.corner().getY() - cam.y), (float) (o.corner().getZ() - cam.z)), new Matrix4f()))[0];
		shown = part >= 1;
	}

	/** One rectangle per block of the opening, with the ordinary portal texture. */
	private static void window(Opening o, Vec3 cam) {
		float at = Portals.own ? .5f : o.side(cam) > 0 ? .7f : .3f;
		if (o.equals(quadFor) && quad != null && at == quadAt) return;
		quadAt = at;
		if (quad != null) quad.close();
		var sprite = Minecraft.getInstance().getModelManager().getBlockStateModelSet().getParticleMaterial(net.minecraft.world.level.block.Blocks.NETHER_PORTAL.defaultBlockState()).sprite();
		var b = MemoryUtil.memAlloc(o.width() * o.height() * 4 * 28);
		for (int y = 0; y < o.height(); y++) for (int a = 0; a < o.width(); a++) for (int i = 0; i < 4; i++) {
			int u = i == 1 || i == 2 ? 1 : 0, v = i > 1 ? 1 : 0;
			b.putFloat(o.alongX() ? a + u : at).putFloat(y + v).putFloat(o.alongX() ? at : a + u).putInt(-1).putFloat(sprite.getU(u)).putFloat(sprite.getV(1 - v)).putInt(0);
		}
		quad = RenderSystem.getDevice().createBuffer(() -> "SeedHorizon portal window", GpuBuffer.USAGE_VERTEX, b.flip());
		MemoryUtil.memFree(b);
		quadFor = o;
		indices(o.width() * o.height());
	}

	private static void indices(int quads) {
		var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		indices.requestIndexCount(quads * 6);
		indices.resizeToRequestedIndexCount();
	}

	/** Set when a pack or a version of Iris does something unexpected. Portals keep their ordinary surface then. */
	private static boolean broken;

	/** Whether the world behind portals is drawn with the pack in use. */
	static boolean packed() { return Config.INSTANCE.portalShaders && !broken && SeedHorizon.shadersActive(); }

	/** Set every frame: how walking moves the camera a little. */
	public static final Matrix4f BOB = new Matrix4f();

	/** What the game draws this frame with. With a pack Iris moves the view instead. */
	private static Matrix4f projection(CameraRenderState camera) {
		var m = new Matrix4f(camera.projectionMatrix);
		return SeedHorizon.shadersActive() ? m : m.mul(BOB);
	}

	private static boolean picture(Portals.Link l, CameraRenderState camera, LodManager lods, AABB box) {
		var mc = Minecraft.getInstance();
		var main = mc.gameRenderer.mainRenderTarget();
		if (picture == null) picture = new TextureTarget("SeedHorizon portal", main.width, main.height, main.getColorTexture().getFormat(), main.getDepthTexture().getFormat());
		else if (picture.width != main.width || picture.height != main.height) picture.resize(main.width, main.height);
		var a = l.air;
		light(a);
		var cam = l.here.to(l.there, camera.pos);
		var view = new Matrix4f(camera.viewRotationMatrix);
		// Turns directions there back into directions here, the opposite of Opening.to.
		if (l.here.axis() != l.there.axis()) view.mul(new Matrix4f(0, 0, -1, 0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1));
		double side = l.there.side(cam);
		float s = side > 0 ? -1 : 1;
		// The seam is the middle of the frame: this half of it belongs to this world, the other half to the other.
		// On servers the view lies in front of the ordinary surface, see quadAt.
		var plane = new Vector4f(l.there.alongX() ? 0 : s, 0, l.there.alongX() ? s : 0, (float) (s * side + (Portals.own ? 0 : .2)));
		// Only what can be seen in the opening.
		float[] r = area(box, camera);
		var crop = new Matrix4f().m00(2 / (r[2] - r[0])).m11(2 / (r[3] - r[1])).m30((r[0] + r[2]) / (r[0] - r[2])).m31((r[1] + r[3]) / (r[1] - r[3])).mul(projection(camera));
		var batch = batch(l.scene.sections, view, crop, cam, plane, a);
		var sky = a.fog();
		LodRenderer.Far far = null;
		if (lods != null) {
			var c = new CameraRenderState();
			c.pos = cam;
			c.viewRotationMatrix = view;
			c.projectionMatrix = crop;
			c.cullFrustum = new Frustum(view, crop);
			c.cullFrustum.prepare(cam.x, cam.y, cam.z);
			lods.update(cam.x, cam.z, LodRenderer.range(cam.y, 63), view(l.scene, c.cullFrustum, cam));
			far = LodRenderer.prepareFar(lods, c, l.sea, l.scene);
			fog(a, (float) lods.range * .9f, (float) lods.range);
		}
		if (packed()) return shaded(l, camera, view, cam, batch, far, lods, r);
		var backdrop = lods == null ? null : backdrop(view, a);
		int left = Math.clamp((int) Math.floor((r[0] + 1) / 2 * main.width), 0, main.width - 1), right = Math.clamp((int) Math.ceil((r[2] + 1) / 2 * main.width), left + 1, main.width);
		drawnSections = batch.transforms.length;
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "SeedHorizon portal", RenderPassLayouts.COLOR_DEPTH, picture.getColorTextureView(), Optional.of(new Vector4f(sky.x, sky.y, sky.z, 1)),
			picture.getDepthTextureView(), OptionalDouble.of(0))) {
			pass.enableScissor(left, 0, right - left, main.height);
			if (backdrop != null) {
				run(pass, SKY, backdrop, false, light.getTextureView());
				LodRenderer.draw(pass, false, far.solid(), far.transforms(), light.getTextureView(), fog);
			}
			run(pass, SOLID, batch, false, light.getTextureView());
			if (backdrop != null) LodRenderer.draw(pass, true, far.water(), far.transforms(), light.getTextureView(), fog);
			run(pass, CLEAR, batch, true, light.getTextureView());
		}
		return true;
	}

	private static RenderPass open(float[] r) {
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "SeedHorizon portal", RenderPassLayouts.COLOR_DEPTH, main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty());
		if (r != null) {
			int left = Math.clamp((int) Math.floor((r[0] + 1) / 2 * main.width), 0, main.width - 1), right = Math.clamp((int) Math.ceil((r[2] + 1) / 2 * main.width), left + 1, main.width);
			pass.enableScissor(left, 0, right - left, main.height);
		}
		return pass;
	}

	/** The same with the pack in use, which needs the picture to itself for a while. The frame begins afterwards. */
	private static boolean shaded(Portals.Link l, CameraRenderState camera, Matrix4f view, Vec3 cam, Batch batch, LodRenderer.Far far, LodManager lods, float[] r) {
		var mc = Minecraft.getInstance();
		var main = mc.gameRenderer.mainRenderTarget();
		var a = l.air;
		FarView.look(l, cam, camera.yRot + (l.here.axis() == l.there.axis() ? 0 : 90), camera.xRot);
		FarView.range = lods == null ? 0 : lods.range;
		if (lods == null) fog(a, a.fogStart(), a.fogEnd());
		FarView.fog = new float[]{a.fog().x, a.fog().y, a.fog().z, lods == null ? a.fogStart() : (float) lods.range * .9f, lods == null ? a.fogEnd() : (float) lods.range};
		drawnSections = batch.transforms.length;
		var texture = light.getTextureView();
		try {
			boolean done = IrisPortal.draw(FarView.level, view, a.fog(), fog.slice(), new IrisPortal.Scene() {
				@Override public void sky() { PortalRenderer.sky(a); }
				@Override public void shadows(Matrix4f sun, float reach, boolean water) {
					var near = new ArrayList<PortalScene.Section>();
					for (var s : l.scene.sections) if (Math.abs(s.x + 8 - cam.x) < reach + 8 && Math.abs(s.z + 8 - cam.z) < reach + 8 && (water ? s.clear : s.solid) != null) near.add(s);
					var all = batch(near, sun, null, cam, new Vector4f(0, 0, 0, 1), a);
					try (var pass = open(null)) { run(pass, PortalRenderer.pipeline(water), all, water, texture); }
				}
				@Override public void solid() {
					try (var pass = open(r)) {
						if (far != null) LodRenderer.draw(pass, false, far.solid(), far.transforms(), texture, null);
						run(pass, PortalRenderer.pipeline(false), batch, false, texture);
					}
				}
				@Override public void water() {
					try (var pass = open(r)) {
						if (far != null) LodRenderer.draw(pass, true, far.water(), far.transforms(), texture, null);
						run(pass, PortalRenderer.pipeline(true), batch, true, texture);
					}
				}
			});
			var encoder = RenderSystem.getDevice().createCommandEncoder();
			if (done) encoder.copyTextureToTexture(main.getColorTexture(), picture.getColorTexture(), 0, 0, 0, 0, 0, main.width, main.height);
			encoder.clearColorAndDepthTextures(main.getColorTexture(), new Vector4f(), main.getDepthTexture(), 0);
			return done;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			SeedHorizon.LOG.error("This shader pack or version of Iris cannot draw the world behind portals", e);
			broken = true;
			return false;
		}
	}

	/** Sun, moon and stars, for packs that do not paint their own. */
	private static void sky(Portals.Air a) {
		var mc = Minecraft.getInstance();
		var sky = mc.levelRenderer.skyRenderer();
		if (sky == null || FarView.level.dimensionType().skybox() == net.minecraft.world.level.dimension.DimensionType.Skybox.NONE) return;
		var state = new net.minecraft.client.renderer.state.level.SkyRenderState();
		sky.extractRenderState(FarView.level, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false), FarView.camera, state);
		sky.prepare(state);
		try (var pass = open(null)) {
			RenderSystem.bindDefaultUniforms(pass);
			sky.render(state, pass, new Vector4f(a.fog(), 1));
		}
	}

	/** The part of the screen a box takes up, from -1 to 1: left, bottom, right, top. */
	private static float[] area(AABB b, CameraRenderState camera) {
		var m = projection(camera).mul(camera.viewRotationMatrix);
		float[] r = {1, 1, -1, -1};
		for (int i = 0; i < 8; i++) {
			var v = m.transform(new Vector4f((float) (((i & 1) == 0 ? b.minX : b.maxX) - camera.pos.x), (float) (((i & 2) == 0 ? b.minY : b.maxY) - camera.pos.y), (float) (((i & 4) == 0 ? b.minZ : b.maxZ) - camera.pos.z), 1));
			if (v.w < .1f) return new float[]{-1, -1, 1, 1};
			// A walking player's view sways a little, which this matrix does not know of.
			r[0] = Math.min(r[0], v.x / v.w - .05f);
			r[1] = Math.min(r[1], v.y / v.w - .05f);
			r[2] = Math.max(r[2], v.x / v.w + .05f);
			r[3] = Math.max(r[3], v.y / v.w + .05f);
		}
		r[0] = Math.clamp(r[0], -1, .99f);
		r[1] = Math.clamp(r[1], -1, .99f);
		r[2] = Math.clamp(r[2], r[0] + .01f, 1);
		r[3] = Math.clamp(r[3], r[1] + .01f, 1);
		return r;
	}

	private static LodManager.View view(PortalScene scene, Frustum seen, Vec3 cam) {
		return new LodManager.View() {
			@Override public double real() { return 0; }
			@Override public double rise() { return Math.abs(cam.y - 63) + 200; }
			@Override public double zoom() { return 1; }
			@Override public boolean covered(int x0, int z0, int size) { return scene.covers(x0 >> 4, z0 >> 4, size >> 4, true); }
			@Override public boolean onScreen(int x0, int z0, int size) { return seen.isVisible(new AABB(x0, -64, z0, x0 + size, 320, z0 + size)); }
		};
	}

	private static GpuBuffer fog, box;

	/** Laid out like in the game's fog.glsl. */
	private static void fog(Portals.Air a, float start, float end) {
		var b = MemoryUtil.memAlloc(48);
		b.putFloat(a.fog().x).putFloat(a.fog().y).putFloat(a.fog().z).putFloat(1).putFloat(start).putFloat(end).putFloat(start).putFloat(end).putFloat(end).putFloat(end).putFloat(0).putFloat(0).flip();
		var device = RenderSystem.getDevice();
		if (fog == null) fog = device.createBuffer(() -> "SeedHorizon portal fog", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, b);
		else device.createCommandEncoder().writeToBuffer(fog.slice(), b);
		MemoryUtil.memFree(b);
	}

	/** A box around the camera for the colours of the sky. */
	private static Batch backdrop(Matrix4f view, Portals.Air a) {
		if (box == null) {
			var b = MemoryUtil.memAlloc(24 * 28);
			for (int side = 0; side < 6; side++) for (int i = 0; i < 4; i++) {
				float u = i == 1 || i == 2 ? 50 : -50, v = i > 1 ? 50 : -50, w = side < 3 ? 50 : -50;
				b.putFloat(side % 3 == 0 ? w : u).putFloat(side % 3 == 1 ? w : side % 3 == 0 ? u : v).putFloat(side % 3 == 2 ? w : v).putInt(-1).putFloat(0).putFloat(0).putInt(0);
			}
			box = RenderSystem.getDevice().createBuffer(() -> "SeedHorizon portal sky", GpuBuffer.USAGE_VERTEX, b.flip());
			MemoryUtil.memFree(b);
		}
		indices(6);
		var extras = new Matrix4f().setColumn(0, new Vector4f(a.fog(), 1)).setColumn(1, new Vector4f(a.sky(), 1));
		return new Batch(List.of(new Draw(box, 0, 6)), List.of(), RenderSystem.getDynamicUniforms().writeTransforms(new DynamicGpuData.Transform(view, new Vector4f(1, 1, 1, 1), new Vector3f(), extras)));
	}

	private record Batch(List<Draw> solid, List<Draw> clear, GpuBufferSlice[] transforms) {}

	/** Collects what of a scene is on screen, near parts first. */
	private static Batch batch(List<PortalScene.Section> sections, Matrix4f view, Matrix4f projection, Vec3 cam, Vector4f plane, Portals.Air a) {
		List<Draw> solid = new ArrayList<>(), clear = new ArrayList<>();
		var frustum = projection == null ? null : new Frustum(view, projection);
		if (frustum != null) frustum.prepare(cam.x, cam.y, cam.z);
		var seen = new ArrayList<PortalScene.Section>();
		for (var s : sections) {
			// Completely in front of the portal.
			double front = plane.x * (s.x - cam.x + (plane.x > 0 ? 16 : 0)) + plane.z * (s.z - cam.z + (plane.z > 0 ? 16 : 0)) + plane.w;
			if (front >= 0 && s.side * (plane.x + plane.z) >= 0 && (frustum == null || frustum.isVisible(new AABB(s.x, s.y, s.z, s.x + 16, s.y + 16, s.z + 16)))) seen.add(s);
		}
		seen.sort(java.util.Comparator.comparingDouble(s -> (s.x + 8 - cam.x) * (s.x + 8 - cam.x) + (s.y + 8 - cam.y) * (s.y + 8 - cam.y) + (s.z + 8 - cam.z) * (s.z + 8 - cam.z)));
		var list = new DynamicGpuData.Transform[seen.size()];
		var extras = packed() ? new Matrix4f() : new Matrix4f().setColumn(0, plane).setColumn(1, new Vector4f(a.fog().x, a.fog().y, a.fog().z, a.fogStart())).setColumn(2, new Vector4f(a.fogEnd(), 0, 0, 0));
		int most = 0;
		for (int i = 0; i < list.length; i++) {
			var s = seen.get(i);
			list[i] = new DynamicGpuData.Transform(view, new Vector4f(1, 1, 1, 1), new Vector3f((float) (s.x - cam.x), (float) (s.y - cam.y), (float) (s.z - cam.z)), extras);
			if (s.solid != null) solid.add(new Draw(s.solid, i, s.solidQuads));
			if (s.clear != null) clear.addFirst(new Draw(s.clear, i, s.clearQuads));
			most = Math.max(most, Math.max(s.solidQuads, s.clearQuads));
		}
		var transforms = list.length == 0 ? new GpuBufferSlice[0] : RenderSystem.getDynamicUniforms().writeTransforms(list);
		if (most > 0) indices(most);
		return new Batch(solid, clear, transforms);
	}

	private static void run(RenderPass pass, RenderPipeline pipeline, Batch batch, boolean water, GpuTextureView light) {
		var draws = water ? batch.clear : batch.solid;
		if (draws.isEmpty()) return;
		pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
		RenderSystem.bindDefaultUniforms(pass);
		pass.setUniform("Sampler0", Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
		pass.setUniform("Sampler2", light, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
		var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		pass.setIndexBuffer(indices.getBuffer(), indices.type());
		for (var d : draws) {
			pass.setUniform("DynamicTransforms", batch.transforms[d.transform]);
			pass.setVertexBuffer(0, d.vertices.slice());
			pass.drawIndexed(d.quads * 6, 1, 0, 0, 0);
		}
	}

	private static void light(Portals.Air a) {
		if (light == null) light = new Lightmap();
		var mc = Minecraft.getInstance();
		var s = new LightmapRenderState();
		s.needsUpdate = true;
		s.blockFactor = 1.4f;
		s.blockLightTint = a.blockTint();
		s.skyFactor = a.skyFactor();
		s.skyLightColor = a.skyLight();
		s.ambientColor = a.ambient();
		s.brightness = mc.options.gamma().get().floatValue();
		s.nightVisionColor = new Vector3f(1, 1, 1);
		light.render(s);
	}

	/** Within the pass that draws the world. */
	public static void window(RenderPass pass) {
		if (SeedHorizon.shadersActive()) return;
		drawWindow(pass);
	}

	/** With a shader pack: on top of its finished picture, but only where nothing is in front. */
	public static void after() {
		boolean late = standIn != null && !packed();
		if (!SeedHorizon.shadersActive() || quadTransform == null && !late) return;
		var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "SeedHorizon portal", RenderPassLayouts.COLOR_DEPTH, main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty())) {
			if (late) for (int i = 0; i < 2; i++) run(pass, pipeline(i > 0), standIn, i > 0, Minecraft.getInstance().gameRenderer.levelLightmap());
			drawWindow(pass);
		}
	}

	private static void drawWindow(RenderPass pass) {
		if (quadTransform == null || quad == null) return;
		pass.setPipeline(RenderSystem.getCompiledPipeline(WINDOW, pass.activeSubpass()));
		RenderSystem.bindDefaultUniforms(pass);
		var atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
		pass.setUniform("Sampler0", atlas, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
		pass.setUniform("Sampler2", picture == null ? atlas : picture.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		pass.setIndexBuffer(indices.getBuffer(), indices.type());
		pass.setUniform("DynamicTransforms", quadTransform);
		pass.setVertexBuffer(0, quad.slice());
		pass.drawIndexed(quadFor.width() * quadFor.height() * 6, 1, 0, 0, 0);
	}
}
