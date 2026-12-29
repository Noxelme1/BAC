package dev.seedhorizon;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.IndexType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;

/**
 * The list of real chunks to draw, for those who play without Sodium. The game looks up everything again for every picture,
 * though hardly anything changes from one to the next, and draws the faces on the far side of every block, too. Render thread.
 */
public final class Nearby {
	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
	/** Up to so many faces nobody sees are drawn along if that saves a draw call. */
	private static final int GAP = 48;
	/** For tests: as the game does it. */
	public static boolean off;
	/** Goes up when a mesh was replaced, or moved on the card. */
	private static final AtomicInteger CHANGES = new AtomicInteger();

	/** What meshes of the game can remember. */
	public interface Kept {
		Piece[] seedhorizon$pieces();
		Faces seedhorizon$faces(ChunkSectionLayer layer);
	}

	/** What a mesh built by the game can carry to there. */
	public interface Carrier {
		Faces seedhorizon$faces();
		void seedhorizon$faces(Faces faces);
	}

	/** One layer of a section, where it lies on the card. */
	public static final class Piece {
		private GpuBuffer vertices, indices;
		private IndexType type;
		private int first, base, count;
		private DynamicGpuData.ChunkSectionInfo info;
		private Faces faces;
		/** The draws of the last time, for these kinds of faces and this number. */
		private DynamicGpuData.IndexedDraw[] draws = {};
		private int seen = -1, number = -1;

		private void draws(int seen, int number, List<DynamicGpuData.IndexedDraw> to) {
			if (seen != this.seen || number != this.number) {
				this.seen = seen;
				this.number = number;
				draws = faces == null ? new DynamicGpuData.IndexedDraw[]{new DynamicGpuData.IndexedDraw(count, 1, first, base, number)} : runs(seen, number);
			}
			for (var d : draws) to.add(d);
		}

		private DynamicGpuData.IndexedDraw[] runs(int seen, int number) {
			var found = new DynamicGpuData.IndexedDraw[Faces.KINDS];
			int n = 0, from = -1, to = -1;
			for (int k = 0; k <= Faces.KINDS; k++) {
				boolean all = k == Faces.KINDS;
				if (!all && ((seen >> k & 1) == 0 || faces.start[k] == faces.start[k + 1])) continue;
				if (from >= 0 && !all && faces.start[k] - to <= GAP) {
					to = faces.start[k + 1];
					continue;
				}
				if (from >= 0) found[n++] = new DynamicGpuData.IndexedDraw((to - from) * 6, 1, from * 6, base, number);
				if (all) break;
				from = faces.start[k];
				to = faces.start[k + 1];
			}
			return Arrays.copyOf(found, n);
		}
	}

	private Nearby() {}

	/** Any thread. mesh: what lay on the card so far, or null. */
	public static void changed(Object mesh) {
		if (mesh instanceof Kept k) Arrays.fill(k.seedhorizon$pieces(), null);
		CHANGES.incrementAndGet();
	}

	private static Object[] sections = {};
	private static int count, stamp, most, x, y, z;
	private static boolean fits, sorted;
	private static final List<DynamicGpuData.ChunkSectionInfo> INFOS = new ArrayList<>();
	@SuppressWarnings("unchecked")
	private static final List<LevelRenderer.ChunkDrawGroup>[] GROUPS = new List[LAYERS.length];
	static { Arrays.setAll(GROUPS, i -> new ArrayList<>()); }

	/** The world was left. */
	static void forget() {
		sections = new Object[0];
		count = 0;
		fits = false;
		INFOS.clear();
		for (var g : GROUPS) g.clear();
	}

	private static boolean same(List<SectionRenderDispatcher.RenderSection> visible) {
		if (visible.size() != count) return false;
		for (int i = 0; i < count; i++) if (visible.get(i) != sections[i]) return false;
		return true;
	}

	/** Like the game's own way, which fills these lists. sorted: translucent faces have to stay in order. Returns the most indices any draw needs. */
	public static int extract(SectionRenderDispatcher on, List<SectionRenderDispatcher.RenderSection> visible, double fadeSeconds, Vec3 eye, boolean ordered, List<DynamicGpuData.ChunkSectionInfo> infos, Map<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> groups) {
		int now = CHANGES.get(), cx = Mth.floor(eye.x), cy = Mth.floor(eye.y), cz = Mth.floor(eye.z);
		if (!fits || now != stamp || ordered != sorted || cx != x || cy != y || cz != z || !same(visible)) {
			x = cx;
			y = cy;
			z = cz;
			sorted = ordered;
			stamp = now;
			on.lock();
			try {
				collect(on, visible, Util.toMillis(fadeSeconds), Util.getMillis());
			} finally {
				on.unlock();
			}
			if (sections.length < visible.size()) sections = new Object[visible.size() + 256];
			else if (count > visible.size()) Arrays.fill(sections, visible.size(), count, null);
			count = visible.size();
			for (int i = 0; i < count; i++) sections[i] = visible.get(i);
		}
		infos.addAll(INFOS);
		for (int l = 0; l < LAYERS.length; l++) groups.get(LAYERS[l]).addAll(GROUPS[l]);
		return most;
	}

	private static void collect(SectionRenderDispatcher on, List<SectionRenderDispatcher.RenderSection> visible, long fade, long now) {
		INFOS.clear();
		for (var g : GROUPS) g.clear();
		most = 0;
		fits = true;
		for (int i = 0, n = visible.size(); i < n; i++) {
			var section = visible.get(i);
			if (!(section.getSectionMesh() instanceof Kept mesh)) continue;
			var pieces = mesh.seedhorizon$pieces();
			float there = -1;
			for (int l = 0; l < LAYERS.length; l++) {
				var piece = pieces[l];
				if (piece == null && (piece = pieces[l] = piece(on, section, (SectionMesh) mesh, LAYERS[l])) == null) continue;
				if (there < 0) there = section.getVisibility(now, fade);
				// Until it has faded in, a section looks different in every picture.
				if (there < 1) fits = false;
				int number = INFOS.size();
				INFOS.add(there < 1 ? info(section.getRenderOrigin(), there, piece.info) : piece.info);
				if (piece.indices == null) most = Math.max(most, piece.count);
				int seen = -1;
				if (piece.faces != null) {
					var o = section.getRenderOrigin();
					// Walking sways the camera a little. Within a block, the list stays the same.
					float ex = x - o.getX(), ey = y - o.getY(), ez = z - o.getZ();
					seen = piece.faces.seen(ex - .5F, ey - .5F, ez - .5F, ex + 1.5F, ey + 1.5F, ez + 1.5F);
				}
				piece.draws(seen, number, group(GROUPS[l], piece, sorted && LAYERS[l].translucent()).draws());
			}
		}
	}

	private static LevelRenderer.ChunkDrawGroup group(List<LevelRenderer.ChunkDrawGroup> all, Piece p, boolean ordered) {
		for (int i = all.size() - 1; i >= 0; i--) {
			var g = all.get(i);
			if (g.vertexBuffer().buffer() == p.vertices && (g.indexBuffer() == null ? p.indices == null : g.indexBuffer().buffer() == p.indices) && g.indexType() == p.type) return g;
			if (ordered) break;
		}
		var g = new LevelRenderer.ChunkDrawGroup(p.vertices.slice(), p.indices == null ? null : p.indices.slice(), p.type, new ArrayList<>());
		all.add(g);
		return g;
	}

	private static DynamicGpuData.ChunkSectionInfo info(BlockPos o, float there, DynamicGpuData.ChunkSectionInfo like) {
		return new DynamicGpuData.ChunkSectionInfo(o.getX(), o.getY(), o.getZ(), there, like.bufferStartOffset(), like.bakedBufferOffset());
	}

	private static Piece piece(SectionRenderDispatcher on, SectionRenderDispatcher.RenderSection section, SectionMesh mesh, ChunkSectionLayer layer) {
		var draw = mesh.getSectionDraw(layer);
		if (draw == null) return null;
		var slice = on.getRenderSectionSlice(mesh, layer);
		if (slice == null || draw.hasCustomIndexBuffer() && slice.indexBuffer() == null) return null;
		var p = new Piece();
		p.vertices = slice.vertexBuffer();
		p.count = draw.indexCount();
		if (draw.hasCustomIndexBuffer()) {
			p.indices = slice.indexBuffer();
			p.type = draw.indexType();
			p.first = (int) (slice.indexBufferOffset() / p.type.bytes);
		} else p.faces = ((Kept) mesh).seedhorizon$faces(layer);
		var o = section.getRenderOrigin();
		int texel = BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT.blockSize();
		long at = slice.vertexBufferOffset(), shapes = at + p.count / 6L * layer.vertexBufferFaceSize();
		p.info = new DynamicGpuData.ChunkSectionInfo(o.getX(), o.getY(), o.getZ(), 1, (int) (at / texel), (int) (shapes / texel));
		return p;
	}
}
