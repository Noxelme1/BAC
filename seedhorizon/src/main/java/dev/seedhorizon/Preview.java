package dev.seedhorizon;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.chunk.ChunkGenerator;

/** Marks stand-in worlds whose blocks are only looked at from afar, so the game may skip finishing touches. */
public interface Preview {
	/** Whether this thread is planting. Mods must not reach the real world from there, see ServerChunkCacheMixin. */
	ThreadLocal<Boolean> PLANTING = ThreadLocal.withInitial(() -> false);

	ChunkGenerator generator();

	/** Whether this can be the highest solid block of its column, leaves aside. */
	boolean top(BlockPos p);

	/** Sorts positions by height. Those of the same height stay in order, exactly as when compared one by one. */
	@SuppressWarnings("unchecked")
	static void byHeight(ObjectArrayList<?> list, Comparator<?> order) {
		int n = list.size();
		if (n < 2) return;
		Object[] a = list.elements();
		int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
		for (int i = 0; i < n; i++) {
			int y = ((Vec3i) a[i]).getY();
			low = Math.min(low, y);
			high = Math.max(high, y);
		}
		if (low == high) return;
		if (high - low > 1000) {
			((ObjectArrayList<Object>) list).sort((Comparator<Object>) order);
			return;
		}
		int[] next = new int[high - low + 2];
		for (int i = 0; i < n; i++) next[((Vec3i) a[i]).getY() - low + 1]++;
		for (int i = 1; i < next.length; i++) next[i] += next[i - 1];
		Object[] from = java.util.Arrays.copyOf(a, n, Object[].class);
		for (int i = 0; i < n; i++) a[next[((Vec3i) from[i]).getY() - low]++] = from[i];
	}
}
