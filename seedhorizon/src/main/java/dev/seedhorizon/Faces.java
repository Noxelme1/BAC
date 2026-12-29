package dev.seedhorizon;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;

/** The faces of a real chunk section, sorted by where they look, so that those that look away from the camera need not be drawn. */
public final class Faces {
	/** In this order what can be seen mostly lies together: never more than three pieces, usually one or two. */
	static final int WEST = 0, NORTH = 1, ANY = 2, UP = 3, SOUTH = 4, EAST = 5, DOWN = 6, KINDS = 7;
	private static final int[] NEGATIVE = {WEST, DOWN, NORTH}, POSITIVE = {EAST, UP, SOUTH};
	private static final int CORNERS = 4;

	/** Where each kind begins, in faces. */
	final int[] start = new int[KINDS + 1];
	/** The face of each kind that is seen first, in blocks from the corner of the section. */
	final float[] edge = {Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, 0, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};

	private Faces() { edge[SOUTH] = Float.POSITIVE_INFINITY; }

	/** Bytes of a face. */
	private static int stride() { return net.minecraft.client.renderer.chunk.ChunkSectionLayer.SOLID.vertexBufferFaceSize(); }

	/** The corners of a face: x, y and z of each. The game writes a place for every face, and after all of them the shapes they share. */
	private static void corners(long data, int faces, int face, float[] to) {
		long at = data + (long) face * 32;
		int place = MemoryUtil.memGetInt(at);
		long shape = data + (long) faces * 32 + (long) MemoryUtil.memGetInt(at + 20) * 128;
		for (int c = 0; c < CORNERS; c++) for (int a = 0; a < 3; a++) to[c * 3 + a] = ((place >> a * 8 & 255) - 7) / 15F + MemoryUtil.memGetFloat(shape + c * 32 + a * 4);
	}

	/** Sorts in place. Faces that look the same way keep their order, as some lie exactly on top of others. */
	public static Faces sort(ByteBuffer buffer, int faces) {
		var f = new Faces();
		int stride = stride();
		long data = MemoryUtil.memAddress(buffer);
		var kinds = new byte[faces];
		var p = new float[CORNERS * 3];
		for (int i = 0; i < faces; i++) {
			corners(data, faces, i, p);
			int kind = kinds[i] = (byte) kind(p);
			f.start[kind + 1]++;
			if (kind == ANY) continue;
			float at = p[kind == WEST || kind == EAST ? 0 : kind == UP || kind == DOWN ? 1 : 2];
			f.edge[kind] = kind == EAST || kind == UP || kind == SOUTH ? Math.min(f.edge[kind], at) : Math.max(f.edge[kind], at);
		}
		for (int k = 0; k < KINDS; k++) f.start[k + 1] += f.start[k];
		long sorted = MemoryUtil.nmemAllocChecked((long) faces * stride);
		var next = f.start.clone();
		for (int i = 0; i < faces; i++) MemoryUtil.memCopy(data + (long) i * stride, sorted + (long) next[kinds[i]]++ * stride, stride);
		MemoryUtil.memCopy(sorted, data, (long) faces * stride);
		MemoryUtil.nmemFree(sorted);
		return f;
	}

	/** Only what lies exactly in a plane of the grid counts, seen from the side the card would draw it from. */
	private static int kind(float[] p) {
		for (int a = 0; a < 3; a++) {
			if (p[a] != p[3 + a] || p[a] != p[6 + a] || p[a] != p[9 + a]) continue;
			int b = (a + 1) % 3, c = (a + 2) % 3;
			float turn = (p[6 + b] - p[b]) * (p[9 + c] - p[3 + c]) - (p[6 + c] - p[c]) * (p[9 + b] - p[3 + b]);
			return turn > 0 ? POSITIVE[a] : turn < 0 ? NEGATIVE[a] : ANY;
		}
		return ANY;
	}

	/** The kinds that can be seen from anywhere in a box, given from the corner of the section. */
	int seen(float x0, float y0, float z0, float x1, float y1, float z1) {
		int seen = 1 << ANY;
		if (x0 < edge[WEST]) seen |= 1 << WEST;
		if (x1 > edge[EAST]) seen |= 1 << EAST;
		if (y0 < edge[DOWN]) seen |= 1 << DOWN;
		if (y1 > edge[UP]) seen |= 1 << UP;
		if (z0 < edge[NORTH]) seen |= 1 << NORTH;
		if (z1 > edge[SOUTH]) seen |= 1 << SOUTH;
		return seen;
	}
}
