package dev.seedhorizon.compat;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;

/**
 * With a shader pack Iris sets up its whole program again for every single draw call: all textures, uniforms and buffers.
 * From one tile to the next only the small buffer with the place of the tile changes. So the first call is left to Iris,
 * and for the others only that buffer is exchanged. Where anything is not as expected, everything stays with Iris.
 */
public final class IrisFast {
	/** Set while a call needs no setup. */
	public static boolean skip;
	/** Iris has just set up a call, and would have asked us. */
	public static boolean asked;

	private static int slot = -1, handle;
	private static GpuBufferSlice first;

	private IrisFast() {}

	/** After a call that Iris has set up: looks up where the buffer with the place of the tile is bound. */
	public static boolean learn(GpuBufferSlice place) {
		if (!asked) return false;
		first = place;
		// Mostly it is where it was last time.
		if (slot >= 0 && holds(slot, place)) return true;
		slot = -1;
		for (int i = 0, n = GL11C.glGetInteger(GL31C.GL_MAX_UNIFORM_BUFFER_BINDINGS); i < Math.min(n, 96); i++) {
			if (!holds(i, place)) continue;
			// Two that look the same: better not to guess.
			if (slot >= 0) {
				slot = -1;
				return false;
			}
			slot = i;
		}
		return slot >= 0;
	}

	private static boolean holds(int i, GpuBufferSlice place) {
		handle = GL30C.glGetIntegeri(GL31C.GL_UNIFORM_BUFFER_BINDING, i);
		return handle != 0 && GL32C.glGetInteger64i(GL31C.GL_UNIFORM_BUFFER_START, i) == place.offset() && GL32C.glGetInteger64i(GL31C.GL_UNIFORM_BUFFER_SIZE, i) == place.length();
	}

	/** Moves on to another tile; false if that takes Iris. */
	public static boolean move(GpuBufferSlice place) {
		if (place.buffer() != first.buffer() || place.length() != first.length()) return false;
		GL30C.glBindBufferRange(GL31C.GL_UNIFORM_BUFFER, slot, handle, place.offset(), place.length());
		return true;
	}

	/** Everything as Iris left it. */
	public static void end() { move(first); }
}
