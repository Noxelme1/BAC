package dev.seedhorizon;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Chests, signs, banners, heads and the like have no model of blocks; the game draws them by code, with pictures of their own.
 * So it is asked to draw one, and what it would send to the graphics card is caught here. As these pictures are not among
 * those of the blocks, each side becomes a few plain patches in its colours, which is what one sees of them from afar.
 */
final class Moulds {
	private Moulds() {}

	/** The most patches for one side, and what another cut has to bring, as the sum over all pixels of the squared error. */
	private static final int MOST = 9;
	private static final double WORTH = 9000;
	/** Far outside, where no chunk is ever loaded. */
	private static final BlockPos NOWHERE = new BlockPos(29_999_000, 64, 29_999_000);
	private static final Pattern FILE = Pattern.compile("([a-z0-9_.-]+):(textures/[a-z0-9_./-]+\\.png)");

	private record Corner(float x, float y, float z, float u, float v) {}
	private record Quad(Corner[] at, Picture on, int tint) {}
	/** Pixels from the upper left corner on, 0 where nothing is. */
	private record Picture(int w, int h, int[] pixels) {}

	private static final Map<Object, Picture> PICTURES = new HashMap<>();

	static void forget() { Minecraft.getInstance().execute(PICTURES::clear); }

	/** Any thread. Null if the game had no time to answer; empty if there is nothing to be seen. */
	static List<Form.Face> of(BlockState s) {
		if (!(s.getBlock() instanceof EntityBlock)) return List.of();
		var mc = Minecraft.getInstance();
		// The models belong to the game, which moves their parts while it draws.
		if (mc.isSameThread()) return make(s);
		try {
			// While a world opens there is none yet to put the block into.
			for (int i = 0; i < 40; i++) {
				var made = mc.submit(() -> make(s)).get(6, TimeUnit.SECONDS);
				if (made != null) return made;
				Thread.sleep(50);
			}
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (java.util.concurrent.TimeoutException e) {
			return null;
		} catch (Exception e) {
			return List.of();
		}
	}

	private static List<Form.Face> make(BlockState s) {
		var mc = Minecraft.getInstance();
		if (mc.level == null) return null;
		try {
			var thing = ((EntityBlock) s.getBlock()).newBlockEntity(NOWHERE, s);
			if (thing == null) return List.of();
			thing.setLevel(mc.level);
			var quads = new ArrayList<Quad>();
			draw(mc.getBlockEntityRenderDispatcher().getRenderer(thing), thing, quads);
			var out = new ArrayList<Form.Face>();
			short sprite = Looks.sprite(mc.getModelManager().getBlockStateModelSet().getParticleMaterial(s).sprite());
			for (var q : quads) patches(q, sprite, out);
			return out;
		} catch (Throwable e) {
			// Things of mods may need a world around them.
			SeedHorizon.LOG.debug("Cannot tell what {} looks like", s, e);
			return List.of();
		}
	}

	private static <E extends BlockEntity, S extends BlockEntityRenderState> void draw(BlockEntityRenderer<E, S> by, E thing, List<Quad> out) {
		if (by == null) return;
		S state = by.createRenderState();
		by.extractRenderState(thing, state, 0, Vec3.ZERO, null);
		by.submit(state, new PoseStack(), catcher(out), new CameraRenderState());
	}

	/** Takes note of models and lets everything else go. What the methods look like differs between versions, so it goes by what they are given. */
	private static SubmitNodeCollector catcher(List<Quad> out) {
		return (SubmitNodeCollector) Proxy.newProxyInstance(Moulds.class.getClassLoader(), new Class<?>[]{SubmitNodeCollector.class}, (me, method, given) -> {
			if (method.getDeclaringClass() == Object.class) return method.getName().equals("equals") ? me == given[0] : method.getName().equals("hashCode") ? (Object) System.identityHashCode(me) : "catcher";
			if (method.getReturnType().isInstance(me)) return me;
			if (given != null && given.length > 3) {
				if (given[0] instanceof Model<?> model && given[2] instanceof PoseStack pose) model(model, given, pose, out);
				else if (given[0] instanceof ModelPart part && given[1] instanceof PoseStack pose) {
					var to = corners(given, 4, out);
					if (to != null) part.render(pose, to, 0, 0, -1);
				}
			}
			return null;
		});
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void model(Model model, Object[] given, PoseStack pose, List<Quad> out) {
		var to = corners(given, 3, out);
		if (to == null) return;
		model.setupAnim(given[1]);
		model.renderToBuffer(pose, to, 0, 0, -1);
	}

	/** Which picture is on it. The last number is the colour of an outline; one before it is a tint only if there are more than light, overlay and that. */
	private static Corners corners(Object[] given, int tintedFrom, List<Quad> out) {
		Picture on = null;
		SpriteId id = null;
		SpriteGetter sprites = null;
		TextureAtlasSprite sprite = null;
		String file = null;
		int numbers = 0, third = -1;
		for (var g : given) {
			if (g instanceof SpriteId i) id = i;
			else if (g instanceof SpriteGetter i) sprites = i;
			else if (g instanceof TextureAtlasSprite i) sprite = i;
			else if (g instanceof RenderType || g instanceof Identifier) file = g.toString();
			else if (g instanceof Integer i && ++numbers == 3) third = i;
		}
		if (id != null && sprites != null) sprite = sprites.get(id);
		if (sprite != null) on = of(sprite);
		else if (file != null) on = of(file);
		return on == null ? null : new Corners(out, on, numbers > tintedFrom || tintedFrom == 4 && numbers >= 3 ? third : -1);
	}

	private static Picture of(TextureAtlasSprite s) {
		return PICTURES.computeIfAbsent(s.contents().name(), k -> picture(s.contents().originalImage, s.contents().width(), s.contents().height()));
	}

	private static Picture of(String type) {
		var m = FILE.matcher(type);
		if (!m.find()) return null;
		var id = Identifier.fromNamespaceAndPath(m.group(1), m.group(2));
		return PICTURES.computeIfAbsent(id, k -> {
			try (var in = Minecraft.getInstance().getResourceManager().open(id); var image = NativeImage.read(in)) {
				return picture(image, image.getWidth(), image.getHeight());
			} catch (java.io.IOException e) {
				return null;
			}
		});
	}

	private static Picture picture(NativeImage image, int w, int h) {
		int[] p = new int[w * h];
		for (int i = 0; i < p.length; i++) {
			int c = image.getPixel(i % w, i / w);
			p[i] = c >>> 24 < 100 ? 0 : c | 0xFF000000;
		}
		return new Picture(w, h, p);
	}

	/** Gathers corners, four at a time. */
	private static final class Corners implements VertexConsumer {
		private final List<Quad> out;
		private final Picture on;
		private final int tint;
		private float x, y, z;
		private Corner[] some = new Corner[4];
		private int n;

		Corners(List<Quad> out, Picture on, int tint) {
			this.out = out;
			this.on = on;
			this.tint = tint;
		}

		@Override public VertexConsumer addVertex(float x, float y, float z) {
			this.x = x;
			this.y = y;
			this.z = z;
			return this;
		}

		@Override public VertexConsumer setUv(float u, float v) {
			some[n++] = new Corner(x, y, z, u, v);
			if (n == 4) {
				out.add(new Quad(some, on, tint));
				some = new Corner[4];
				n = 0;
			}
			return this;
		}

		@Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
		@Override public VertexConsumer setColor(int c) { return this; }
		@Override public VertexConsumer setUv1(int u, int v) { return this; }
		@Override public VertexConsumer setUv2(int u, int v) { return this; }
		@Override public VertexConsumer setUv3(float u, float v) { return this; }
		@Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
		@Override public VertexConsumer setLineWidth(float w) { return this; }
	}

	/** One side of a box as patches of one colour each. */
	private static void patches(Quad q, short sprite, List<Form.Face> out) {
		var c = q.at;
		// Which way it looks: counter-clockwise seen from outside.
		float ax = c[1].x - c[0].x, ay = c[1].y - c[0].y, az = c[1].z - c[0].z, bx = c[2].x - c[1].x, by = c[2].y - c[1].y, bz = c[2].z - c[1].z;
		float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx, most = Math.max(Math.abs(nx), Math.max(Math.abs(ny), Math.abs(nz)));
		if (most < 1e-6f) return;
		int axis = most == Math.abs(nx) ? 0 : most == Math.abs(ny) ? 1 : 2;
		int side = axis == 0 ? nx > 0 ? Mesher.EAST : Mesher.WEST : axis == 1 ? ny > 0 ? Mesher.UP : Mesher.DOWN : nz > 0 ? Mesher.SOUTH : Mesher.NORTH;
		float u0 = 9, v0 = 9, u1 = -9, v1 = -9, lo = 99, hi = -99;
		for (var k : c) {
			u0 = Math.min(u0, k.u);
			v0 = Math.min(v0, k.v);
			u1 = Math.max(u1, k.u);
			v1 = Math.max(v1, k.v);
			float a = axis == 0 ? k.x : axis == 1 ? k.y : k.z;
			lo = Math.min(lo, a);
			hi = Math.max(hi, a);
		}
		if (hi - lo > .4f) return;
		var o = nearest(c, u0, v0);
		var r = nearest(c, u1, v0);
		var d = nearest(c, u0, v1);
		int px0 = Math.clamp(Math.round(u0 * q.on.w), 0, q.on.w), py0 = Math.clamp(Math.round(v0 * q.on.h), 0, q.on.h), px1 = Math.clamp(Math.round(u1 * q.on.w), px0, q.on.w), py1 = Math.clamp(Math.round(v1 * q.on.h), py0, q.on.h);
		int w = px1 - px0, h = py1 - py0;
		if (w == 0 || h == 0) return;
		for (var p : cut(q.on, px0, py0, px1, py1)) {
			if (p.color == 0) continue;
			float a = (p.x0 - px0) / (float) w, b = (p.x1 - px0) / (float) w, e = (p.y0 - py0) / (float) h, f = (p.y1 - py0) / (float) h, mid = (lo + hi) / 2;
			float x0 = o.x + (r.x - o.x) * a + (d.x - o.x) * e, x1 = o.x + (r.x - o.x) * b + (d.x - o.x) * f, y0 = o.y + (r.y - o.y) * a + (d.y - o.y) * e, y1 = o.y + (r.y - o.y) * b + (d.y - o.y) * f;
			float z0 = o.z + (r.z - o.z) * a + (d.z - o.z) * e, z1 = o.z + (r.z - o.z) * b + (d.z - o.z) * f;
			if (axis == 0) x0 = x1 = mid;
			if (axis == 1) y0 = y1 = mid;
			if (axis == 2) z0 = z1 = mid;
			int xa = within(Math.min(x0, x1)), xb = within(Math.max(x0, x1)), za = within(Math.min(z0, z1)), zb = within(Math.max(z0, z1)), ya = high(Math.min(y0, y1)), yb = high(Math.max(y0, y1));
			int flat = (xb == xa ? 1 : 0) + (yb == ya ? 1 : 0) + (zb == za ? 1 : 0);
			if (flat == 1) out.add(new Form.Face(side, xa, ya, za, xb, yb, zb, sprite, -1, Form.PLAIN, false, Looks.mul(p.color & 0xFFFFFF, q.tint & 0xFFFFFF)));
		}
	}

	private static Corner nearest(Corner[] of, float u, float v) {
		var best = of[0];
		for (var c : of) if (Math.abs(c.u - u) + Math.abs(c.v - v) < Math.abs(best.u - u) + Math.abs(best.v - v)) best = c;
		return best;
	}

	private static int within(float v) { return Math.clamp(Math.round(v * 16), 0, 16); }

	/** Banners are higher than a block, and signs hang below theirs. */
	private static int high(float v) { return Math.clamp(Math.round(v * 16), -32, 48); }

	private record Patch(int x0, int y0, int x1, int y1, int color, double error) {}

	/** Cuts a picture where that brings the most, until the pieces are about even. */
	private static List<Patch> cut(Picture on, int x0, int y0, int x1, int y1) {
		var out = new ArrayList<Patch>();
		out.add(patch(on, x0, y0, x1, y1));
		while (out.size() < MOST) {
			double best = WORTH;
			int which = -1;
			Patch one = null, two = null;
			for (int i = 0; i < out.size(); i++) {
				var p = out.get(i);
				if (p.error < best) continue;
				for (int k = p.x0 + 1; k < p.x1 + p.y1 - p.y0 - 1; k++) {
					boolean down = k >= p.x1;
					int y = p.y0 + k - p.x1 + 1;
					var a = down ? patch(on, p.x0, p.y0, p.x1, y) : patch(on, p.x0, p.y0, k, p.y1);
					var b = down ? patch(on, p.x0, y, p.x1, p.y1) : patch(on, k, p.y0, p.x1, p.y1);
					double gain = p.error - a.error - b.error;
					if (gain <= best) continue;
					best = gain;
					which = i;
					one = a;
					two = b;
				}
			}
			if (which < 0) break;
			out.set(which, one);
			out.add(two);
		}
		return out;
	}

	private static Patch patch(Picture on, int x0, int y0, int x1, int y1) {
		long r = 0, g = 0, b = 0, squares = 0;
		int there = 0, all = (x1 - x0) * (y1 - y0);
		for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
			int c = on.pixels[y * on.w + x], cr = c >> 16 & 255, cg = c >> 8 & 255, cb = c & 255;
			if (c == 0) continue;
			there++;
			r += cr;
			g += cg;
			b += cb;
			squares += cr * cr + cg * cg + cb * cb;
		}
		double error = there == 0 ? 0 : squares - (double) (r * r + g * g + b * b) / there;
		// A hole next to something solid is the worst that can be mixed up.
		error += (double) there * (all - there) / all * 60_000;
		return new Patch(x0, y0, x1, y1, there * 2 < all ? 0 : 0xFF000000 | (int) (r / there) << 16 | (int) (g / there) << 8 | (int) (b / there), error);
	}
}
