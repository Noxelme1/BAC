package dev.seedhorizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import org.lwjgl.system.MemoryUtil;

/**
 * A big buffer of faces shared by many tiles, so that one call draws them all. The shader finds out where a tile lies by the
 * page its faces are in. For our own shader and for packs that have learnt it; other packs get a buffer per tile. Render thread.
 */
public final class Slab {
	/** Corners per page, four to a face, and pages per buffer at most: as many places as a uniform buffer holds on every card. Also in lod.vsh. */
	private static final int PAGE = 4096, PAGES = 1024;
	/** Pages stay reserved for some frames after their tile has gone, as the card may still be drawing them. */
	private static final int REST = 4;

	private static final List<Slab> LAND = new ArrayList<>(), WATER = new ArrayList<>();
	private record Gone(Span span, int frame) {}
	private static final ArrayDeque<Gone> GONE = new ArrayDeque<>();
	private static int frame, count;
	/** See VulkanCommandEncoderMixin. */
	public static boolean writing;

	/** The vertices of a tile: part of a shared buffer, or slab is null and the buffer is all its own. */
	public record Span(GpuBuffer vertices, Slab slab, int page, int pages) {
		int first() { return page * PAGE; }

		void close() {
			if (slab == null) vertices.close();
			else GONE.add(new Gone(this, frame));
		}

		int bytes() { return slab == null ? (int) vertices.size() : pages * slab.page; }
	}

	final GpuBuffer vertices, places;
	/** Different for every one there has been. */
	final int number = count++;
	private final int size;
	/** Bytes per face and per page. */
	final int face;
	private final int page;
	private final BitSet used = new BitSet();
	private int empty;

	private Slab(int pages, int face) {
		size = pages;
		this.face = face;
		page = PAGE / 4 * face;
		vertices = RenderSystem.getDevice().createBuffer(() -> "SeedHorizon land", GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST, (long) pages * page);
		places = RenderSystem.getDevice().createBuffer(() -> "SeedHorizon places", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, PAGES * 16L);
	}

	/** unit: blocks per step of the vertices' x and z; from bit 24 on, how often two is taken times itself for the size of a block's picture. */
	static Span put(ByteBuffer data, boolean water, int face, int x0, int y0, int z0, int unit) {
		int bytes = PAGE / 4 * face, n = Math.ceilDiv(data.remaining(), bytes), at = -1;
		var home = water ? WATER : LAND;
		Slab s = null;
		for (int i = 0; i < home.size() && at < 0; i++) if ((s = home.get(i)).face == face) at = s.room(n);
		if (at < 0) {
			// The first one is small, for those who do not look far.
			home.add(s = new Slab(Math.max(n, home.isEmpty() ? PAGES / 4 : PAGES), face));
			at = 0;
		}
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		var place = MemoryUtil.memAlloc(n * 16);
		for (int i = 0; i < n; i++) place.putInt(x0).putInt(y0).putInt(z0).putInt(unit);
		// Nobody reads these pages yet, and no two writes touch the same ones, so the card need not wait for them.
		writing = true;
		try {
			encoder.writeToBuffer(s.vertices.slice((long) at * bytes, data.remaining()), data);
			encoder.writeToBuffer(s.places.slice(at * 16L, n * 16L), place.flip());
		} finally {
			writing = false;
			MemoryUtil.memFree(place);
		}
		s.used.set(at, at + n);
		return new Span(s.vertices, s, at, n);
	}

	private int room(int n) {
		for (int from = used.nextClearBit(0); from + n <= size; ) {
			int end = used.nextSetBit(from);
			if (end < 0 || end - from >= n) return from;
			from = used.nextClearBit(end);
		}
		return -1;
	}

	/** Once per frame. */
	static void tick() {
		frame++;
		while (!GONE.isEmpty() && frame - GONE.peek().frame > REST) free(GONE.poll().span);
		for (var home : List.of(LAND, WATER)) {
			// One stays in reserve: on the move it is needed again soon, and a new one can take the driver 25 ms.
			boolean spare = false;
			for (int i = home.size() - 1; i >= 0; i--) {
				var s = home.get(i);
				if (!s.used.isEmpty()) s.empty = 0;
				else if (!spare) spare = true;
				else if (++s.empty > 600) {
					s.close();
					home.remove(i);
				}
			}
		}
	}

	private static void free(Span s) { s.slab.used.clear(s.page, s.page + s.pages); }

	/** The world was left. */
	static void drop() {
		while (!GONE.isEmpty()) free(GONE.poll().span);
		for (var home : List.of(LAND, WATER)) home.removeIf(s -> {
			if (s.used.isEmpty()) s.close();
			return s.used.isEmpty();
		});
	}

	private void close() {
		vertices.close();
		places.close();
	}
}
