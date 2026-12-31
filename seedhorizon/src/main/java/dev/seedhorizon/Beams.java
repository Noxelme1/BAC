package dev.seedhorizon;

import com.mojang.blaze3d.vertex.PoseStack;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BeaconBeamOwner;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

/** The beams of beacons the player has seen. The game shows them only as far as chunks are loaded, but they are meant to be seen from afar. */
final class Beams {
	/** A server could make up beacons without end. */
	private static final int MOST = 4096, MOST_PIECES = 256;

	/** Colours from the bottom up, and how high each piece is. */
	private record Beam(int[] colors, int[] heights) {
		boolean same(Beam o) { return o != null && java.util.Arrays.equals(colors, o.colors) && java.util.Arrays.equals(heights, o.heights); }
	}

	private final Path file;
	private final Map<Long, Beam> all = new ConcurrentHashMap<>();
	private volatile boolean dirty;

	Beams(Path file) {
		this.file = file;
		if (Files.exists(file)) try (var lines = Files.lines(file)) {
			lines.limit(MOST).forEach(l -> {
				String[] p = l.split(" ");
				int n = Math.min(MOST_PIECES, (p.length - 3) / 2);
				int[] c = new int[n], h = new int[n];
				for (int i = 0; i < n; i++) {
					c[i] = Integer.parseInt(p[3 + i * 2]);
					h[i] = Integer.parseInt(p[4 + i * 2]);
				}
				if (n > 0) all.put(BlockPos.asLong(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])), new Beam(c, h));
			});
		} catch (IOException | RuntimeException e) {
			SeedHorizon.LOG.warn("Ignoring the rest of an unreadable list of beacons", e);
		}
	}

	/** Beacons without a beam, seen once. */
	private final it.unimi.dsi.fastutil.longs.LongOpenHashSet doubt = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

	/** Looks at a loaded chunk: beams that are new, have another colour or are gone. Render thread. */
	void look(LevelChunk chunk, boolean leaving) {
		var here = chunk.getPos();
		if (leaving && !doubt.isEmpty()) doubt.removeIf((long k) -> BlockPos.getX(k) >> 4 == here.x() && BlockPos.getZ(k) >> 4 == here.z());
		if (!all.isEmpty()) for (long k : all.keySet()) {
			if (BlockPos.getX(k) >> 4 != here.x() || BlockPos.getZ(k) >> 4 != here.z()) continue;
			if (!(chunk.getBlockEntity(BlockPos.of(k)) instanceof BeaconBeamOwner)) {
				all.remove(k);
				dirty = true;
			}
		}
		for (var e : chunk.getBlockEntities().entrySet()) {
			if (!(e.getValue() instanceof BeaconBeamOwner b)) continue;
			long k = e.getKey().asLong();
			var parts = b.getBeamSections();
			int n = Math.min(MOST_PIECES, parts.size());
			if (n == 0) {
				// The game needs four seconds for the beam of a chunk that has just arrived, so once is no proof.
				if (!leaving && all.containsKey(k) && !doubt.add(k)) {
					all.remove(k);
					doubt.remove(k);
					dirty = true;
				}
				continue;
			}
			doubt.remove(k);
			int[] c = new int[n], h = new int[n];
			for (int i = 0; i < n; i++) {
				c[i] = parts.get(i).getColor();
				h[i] = parts.get(i).getHeight();
			}
			var beam = new Beam(c, h);
			if (beam.same(all.get(k)) || all.size() >= MOST) continue;
			all.put(k, beam);
			dirty = true;
		}
	}

	/** All chunks around. A beacon takes a while to find out how far up it can shine, so this comes back now and then. */
	void look(ClientLevel level, BlockPos around, int reach) {
		int cx = around.getX() >> 4, cz = around.getZ() >> 4;
		for (int z = cz - reach; z <= cz + reach; z++) for (int x = cx - reach; x <= cx + reach; x++) {
			var chunk = level.getChunkSource().getChunkNow(x, z);
			if (chunk != null) look(chunk, false);
		}
	}

	/** Shows those the game does not show itself, exactly as it would. */
	void draw(ClientLevel level, Vec3 cam, double range, Globe globe, SubmitNodeCollector to) {
		if (all.isEmpty()) return;
		var mc = Minecraft.getInstance();
		double own = mc.options.getEffectiveRenderDistance() * 16;
		float time = Math.floorMod(level.getGameTime(), 40) + mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		for (var e : all.entrySet()) {
			long k = e.getKey();
			int bx = BlockPos.getX(k), y = BlockPos.getY(k), bz = BlockPos.getZ(k);
			double x = bx - cam.x, z = bz - cam.z, way = Math.sqrt(x * x + z * z);
			if (way > range || way < own && level.getChunkSource().getChunkNow(bx >> 4, bz >> 4) != null) continue;
			var pose = new PoseStack();
			var place = globe.place(x + .5, z + .5);
			if (place != null) pose.mulPose(new Matrix4f(new Matrix4d(place)));
			pose.translate(x, y - cam.y, z);
			float wide = mc.player != null && mc.player.isScoping() ? 1 : (float) Math.max(1, way / 96);
			var b = e.getValue();
			for (int i = 0, at = 0; i < b.colors.length; at += b.heights[i++])
				BeaconRenderer.submitBeaconBeam(pose, to, BeaconRenderer.BEAM_LOCATION, 1, time, at, i == b.colors.length - 1 ? BeaconRenderer.MAX_RENDER_Y : b.heights[i], b.colors[i],
					BeaconRenderer.SOLID_BEAM_RADIUS * wide, BeaconRenderer.BEAM_GLOW_RADIUS * wide);
		}
	}

	int size() { return all.size(); }

	synchronized void save() {
		if (!dirty) return;
		dirty = false;
		var lines = new ArrayList<String>();
		all.forEach((k, b) -> {
			var l = new StringBuilder().append(BlockPos.getX(k)).append(' ').append(BlockPos.getY(k)).append(' ').append(BlockPos.getZ(k));
			for (int i = 0; i < b.colors.length; i++) l.append(' ').append(b.colors[i]).append(' ').append(b.heights[i]);
			lines.add(l.toString());
		});
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			Files.createDirectories(file.getParent());
			Files.write(tmp, lines);
			try {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			dirty = true;
			SeedHorizon.LOG.warn("Could not save the list of beacons", e);
		}
	}
}
