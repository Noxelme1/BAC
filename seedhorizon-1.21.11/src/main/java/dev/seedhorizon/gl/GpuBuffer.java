package dev.seedhorizon.gl;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.system.MemoryUtil;

/** Memory on the graphics card. Render thread. */
public final class GpuBuffer {
	public final int id = GL15C.glGenBuffers();
	private final long size;
	private int texture;

	public GpuBuffer(long size) { this(size, GL15C.GL_STATIC_DRAW); }

	/** use: what OpenGL is told about it, which decides whose memory it lies in. */
	public GpuBuffer(long size, int use) {
		this.size = size;
		// A target nothing else keeps in mind.
		GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, id);
		while (GL15C.glGetError() != 0) ;
		GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, size, use);
		if (GL15C.glGetError() == GL15C.GL_OUT_OF_MEMORY) {
			GL15C.glDeleteBuffers(id);
			throw new IllegalStateException("The graphics card has no memory left for " + size + " bytes");
		}
	}

	public GpuBuffer(ByteBuffer data) {
		this(data.remaining());
		write(0, data);
	}

	public long size() { return size; }

	/** Only for places the card does not read any more: it is not asked to wait. */
	public void write(long at, ByteBuffer data) {
		if (!data.hasRemaining()) return;
		GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, id);
		long to = GL30C.nglMapBufferRange(GL31C.GL_COPY_WRITE_BUFFER, at, data.remaining(), GL30C.GL_MAP_WRITE_BIT | GL30C.GL_MAP_UNSYNCHRONIZED_BIT | GL30C.GL_MAP_INVALIDATE_RANGE_BIT);
		if (to == 0) {
			GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, at, data);
			return;
		}
		MemoryUtil.memCopy(MemoryUtil.memAddress(data), to, data.remaining());
		// False: it was lost while it was open, which only happens when the screen mode changes.
		if (!GL15C.glUnmapBuffer(GL31C.GL_COPY_WRITE_BUFFER)) GL15C.glBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, at, data);
	}

	/** Its contents as pairs of whole numbers, for shaders. */
	public int texture() {
		if (texture != 0) return texture;
		texture = GL15C.glGenTextures();
		GL15C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, texture);
		GL31C.glTexBuffer(GL31C.GL_TEXTURE_BUFFER, GL30C.GL_RG32UI, id);
		return texture;
	}

	public void close() {
		if (texture != 0) GL15C.glDeleteTextures(texture);
		GL15C.glDeleteBuffers(id);
	}
}
