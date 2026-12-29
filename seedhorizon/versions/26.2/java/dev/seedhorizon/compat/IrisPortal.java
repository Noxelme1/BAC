package dev.seedhorizon.compat;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Iris for this version compiles the shaders of another dimension all at once, which would stop the game for seconds. So the land behind portals is drawn without the pack. */
public final class IrisPortal {
	private IrisPortal() {}

	public interface Scene {
		void sky();
		void shadows(Matrix4f view, float reach, boolean water);
		void solid();
		void water();
	}

	public static boolean draw(ClientLevel level, Matrix4f view, Vector3f fogColor, GpuBufferSlice fog, Scene scene) throws ReflectiveOperationException { return false; }
	public static boolean keeps() { return false; }
	public static void change() {}
	public static void changed() {}
	public static boolean ready(ClientLevel level) throws ReflectiveOperationException { return false; }
	public static boolean drawable() { return true; }
}
