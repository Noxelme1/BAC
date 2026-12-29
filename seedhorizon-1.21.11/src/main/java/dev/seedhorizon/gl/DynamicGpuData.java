package dev.seedhorizon.gl;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class DynamicGpuData {
	private DynamicGpuData() {}

	/** What the shader is told before some draws. */
	public record Transform(Matrix4f modelView, Vector4f colorModulator, Vector3f modelOffset, Matrix4f textureMatrix) {}
}
