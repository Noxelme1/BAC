package dev.seedhorizon.gubby;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.seedhorizon.SeedHorizon;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Every mob is a rabbit too, as large as the mob that it stands for. */
public final class GubbyMob {
	/** Height of the hips, and how far behind and in front of the middle the legs are, for a rabbit one block high. */
	private static final float HIP = 0.304f, BACK = -0.313f, FRONT = 0.208f, WIDE = 0.624f;
	/** The model first, then lighter ones for the distance; the body and four legs each. */
	private static Part[][] model;
	/** How far each of them is from the real one at most. The lighter ones are only used where that is less than a pixel. */
	private static float[] off;

	/** Eight numbers for every corner, four corners for every face, and the planes of both halves of it: direction and distance. */
	private record Part(float[] corners, short[] faces, float[] planes, float[] ready, int[] when) {}

	/** Counts what has been drawn, so that every corner is worked out only once each time. */
	private static int time;

	private GubbyMob() {}

	/** The pose stands at the mob's feet, with the front to -z. The scale is what the pose has in it already. */
	public static void submit(EntityRenderState mob, PoseStack pose, SubmitNodeCollector out, CameraRenderState camera, int overlay, float scale, float walked, float speed) {
		if (model == null) load();
		float high = mob.boundingBoxHeight / scale, wide = (float) Math.sqrt(high * mob.boundingBoxWidth / scale / WIDE);
		float swing = (float) Math.cos(walked * 0.6662f) * Math.min(speed, 1), hop = Math.abs((float) Math.sin(walked * 0.6662f)) * Math.min(speed, 1);
		int light = mob.lightCoords;
		double size = Math.max(mob.boundingBoxHeight, wide * scale), pixels = Minecraft.getInstance().getWindow().getHeight() / 2.0 * Math.abs(camera.projectionMatrix.m11()) * size / Math.max(Math.sqrt(mob.distanceToCameraSq) - size, 0.1);
		int step = off.length - 1;
		// The shadow map cannot show three centimetres. A little thinner, it throws no jagged shadow on itself.
		boolean shadow = GubbyIris.shadow();
		float thin = shadow ? 0.02f : 0;
		while (step > 0 && (shadow ? off[step] * size > 0.035 : off[step] * pixels > 1)) step--;
		var parts = model[step];
		RenderType type = RenderTypes.entityCutout(SeedHorizon.id("textures/gubby.png"));
		pose.pushPose();
		pose.scale(-wide, high, -wide);
		pose.translate(0, hop * 0.08f, 0);
		pose.mulPose(new Matrix4f().rotateZ(swing * 0.08f));
		out.submitCustomGeometry(pose, type, (at, to) -> GubbyIris.round(() -> {
			// Only in the world is the eye where the poses begin. The sun is far away: only its direction counts.
			var back = at.pose().invert(new Matrix4f());
			var eye = shadow ? back.transformDirection(GubbyIris.light()) : !GubbySun.drawing ? null : back.transformPosition(new Vector3f());
			for (int i = 0; i < parts.length; i++) part(at, to, parts[i], i, eye, shadow ? 0 : 1, swing, thin, overlay, light);
		}));
		pose.popPose();
	}

	private static void part(PoseStack.Pose at, VertexConsumer to, Part part, int which, Vector3f eye, float near, float swing, float thin, int overlay, int light) {
		// Legs opposite each other go together.
		float turn = which == 0 ? 0 : (which == 1 || which == 4 ? swing : -swing) * 0.9f, middle = which > 2 ? FRONT : BACK;
		var pose = at.pose();
		var turned = at.normal();
		float ex = 0, ey = 0, ez = 0;
		if (eye != null) {
			ex = eye.x;
			ey = eye.y;
			ez = eye.z;
		}
		if (which > 0) {
			pose = new Matrix4f(pose).translate(0, HIP, middle).rotateX(turn).translate(0, -HIP, -middle);
			turned = new Matrix3f(turned).rotateX(turn);
			float sin = (float) Math.sin(turn), cos = (float) Math.cos(turn), y = ey - HIP * near, z = ez - middle * near;
			ey = HIP * near + y * cos + z * sin;
			ez = middle * near - y * sin + z * cos;
		}
		float[] v = part.corners, planes = part.planes, ready = part.ready;
		int[] when = part.when;
		short[] faces = part.faces;
		var p = new Vector3f();
		int now = ++time;
		for (int q = 0, f = 0; q < faces.length; q += 4, f += 8) {
			// The side that looks away.
			if (eye != null && planes[f] * ex + planes[f + 1] * ey + planes[f + 2] * ez <= planes[f + 3] * near && planes[f + 4] * ex + planes[f + 5] * ey + planes[f + 6] * ez <= planes[f + 7] * near) continue;
			for (int k = q; k < q + 4; k++) {
				int c = faces[k], i = c * 8, o = c * 6;
				if (when[c] != now) {
					when[c] = now;
					pose.transformPosition(v[i] - thin * v[i + 3], v[i + 1] - thin * v[i + 4], v[i + 2] - thin * v[i + 5], p).get(ready, o);
					turned.transform(v[i + 3], v[i + 4], v[i + 5], p).normalize().get(ready, o + 3);
				}
				to.addVertex(ready[o], ready[o + 1], ready[o + 2], -1, v[i + 6], v[i + 7], overlay, light, ready[o + 3], ready[o + 4], ready[o + 5]);
			}
		}
	}

	private static Part read(ByteBuffer b) {
		var v = new float[b.getInt() * 8];
		var faces = new short[b.getInt() * 4];
		b.asFloatBuffer().get(v);
		b.position(b.position() + v.length * 4);
		b.asShortBuffer().get(faces);
		b.position(b.position() + faces.length * 2);
		var planes = new float[faces.length * 2];
		for (int q = 0, f = 0; q < faces.length; q += 4) for (int h = 0; h < 2; h++, f += 4) {
			int i = faces[q] * 8, j = faces[q + 1 + h] * 8, k = faces[q + 2 + h] * 8;
			var n = new Vector3f(v[j] - v[i], v[j + 1] - v[i + 1], v[j + 2] - v[i + 2]).cross(v[k] - v[i], v[k + 1] - v[i + 1], v[k + 2] - v[i + 2]);
			if (n.dot(v[i + 3] + v[j + 3] + v[k + 3], v[i + 4] + v[j + 4] + v[k + 4], v[i + 5] + v[j + 5] + v[k + 5]) < 0) n.negate();
			n.get(planes, f);
			planes[f + 3] = n.dot(v[i], v[i + 1], v[i + 2]);
		}
		return new Part(v, faces, planes, new float[v.length / 8 * 6], new int[v.length / 8]);
	}

	private static void load() {
		var m = new Part[0][];
		var far = new float[0];
		try (var in = GubbyMob.class.getResourceAsStream("/assets/seedhorizon/gubby_mob.mesh")) {
			var b = ByteBuffer.wrap(in.readAllBytes()).order(ByteOrder.LITTLE_ENDIAN);
			m = new Part[b.getInt()][5];
			far = new float[m.length];
			for (int s = 0; s < m.length; s++) {
				far[s] = b.getFloat();
				for (int i = 0; i < 5; i++) m[s][i] = read(b);
			}
		} catch (IOException | RuntimeException e) {
			SeedHorizon.LOG.warn("No rabbits today", e);
			m = new Part[][]{{}};
			far = new float[1];
		}
		off = far;
		model = m;
	}
}
