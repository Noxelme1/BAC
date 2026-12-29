package dev.seedhorizon;

import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Leaves out faces deep within the crowns of real trees, where the game draws each leaf from all sides. */
public final class Foliage {
	private Foliage() {}

	/** ALL also leaves out what can be seen through the holes, so crowns look thinner. */
	public enum Way { OFF, HIDDEN, ALL }

	/** For tests: how many faces there were between two leaves, how many of them are left out, and all faces of the chunks that were built. */
	public static final LongAdder ASKED = new LongAdder(), LEFT = new LongAdder(), FACES = new LongAdder();
	public static boolean counting;
	private static final Direction[] ALL = Direction.values();

	/** Whether nobody misses the face of a leaf at pos that looks this way. */
	public static boolean hidden(BlockGetter level, BlockState state, BlockPos pos, Direction to) {
		var way = Config.INSTANCE.foliage;
		if (way == Way.OFF && !counting || !(state.getBlock() instanceof LeavesBlock)) return false;
		int x = pos.getX() + to.getStepX(), y = pos.getY() + to.getStepY(), z = pos.getZ() + to.getStepZ();
		var at = new BlockPos.MutableBlockPos(x, y, z);
		if (!(level.getBlockState(at).getBlock() instanceof LeavesBlock)) return false;
		boolean r = way == Way.ALL || way == Way.HIDDEN && enclosed(level, at, x, y, z, pos, to);
		if (counting) {
			ASKED.increment();
			if (r) LEFT.increment();
		}
		return r;
	}

	/** Whether the leaf in front has something dense on all other sides, too. Whoever looks in from outside then has two more layers in front of this face. */
	private static boolean enclosed(BlockGetter level, BlockPos.MutableBlockPos at, int x, int y, int z, BlockPos pos, Direction to) {
		// When a leaf further away falls, only the section next to it is built again, so ours must not depend on it.
		if (x >> 4 != pos.getX() >> 4 || y >> 4 != pos.getY() >> 4 || z >> 4 != pos.getZ() >> 4) return false;
		for (var d : ALL) if (d != to.getOpposite() && !dense(level.getBlockState(at.set(x + d.getStepX(), y + d.getStepY(), z + d.getStepZ())))) return false;
		return true;
	}

	private static boolean dense(BlockState s) { return s.getBlock() instanceof LeavesBlock || s.isSolidRender(); }
}
