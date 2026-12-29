package dev.seedhorizon.gl;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** From where and how the world is seen in this picture. */
public final class CameraRenderState {
	public final Vec3 pos;
	/** projectionMatrix: with a far plane behind all of the distant land. seen: as the game has it. */
	public final Matrix4f viewRotationMatrix, projectionMatrix, seen;

	/** The way the camera bobs is in the projection here. It moves the last two rows, so only their combination says what the game's planes are. */
	public CameraRenderState(Vec3 pos, Matrix4f view, Matrix4f projection, float near, float far) {
		this.pos = pos;
		viewRotationMatrix = new Matrix4f(view);
		seen = new Matrix4f(projection);
		// This differs from -1 by twice near / far. Rounded away, no far plane would be left and nothing at all would count as on screen.
		// So near moves out by a few blocks for a very far one, and rounding always goes outwards.
		double least = 0x1p-23, n = Math.max(near, far * 2.01 * least), more = Math.floor(2 * n / (far - n) / least) * least;
		float a = (float) (-1 - more), b = (float) (-2 * far * n / (far - n));
		projectionMatrix = new Matrix4f(projection).m02(-a * projection.m03()).m12(-a * projection.m13()).m22(-a * projection.m23()).m32(-a * projection.m33() + b);
	}

	/** Depth as the game stores it is a - b / way, scaled from -1..1 to 0..1. */
	public float a() {
		float x = seen.m03(), y = seen.m13(), z = seen.m23();
		return (seen.m02() * x + seen.m12() * y + seen.m22() * z) / (x * x + y * y + z * z);
	}

	public float b() { return a() * seen.m33() - seen.m32(); }
}
