package dev.seedhorizon;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The space left for the houses of a village: a shape without a list of boxes. The game cuts every box out of the shape itself, which gets slower with each. */
public final class Room extends VoxelShape {
	private static final DiscreteVoxelShape NOTHING = new BitSetDiscreteVoxelShape(1, 1, 1);

	private final VoxelShape whole;
	private final List<AABB> taken = new ArrayList<>();

	private Room(VoxelShape whole) {
		super(NOTHING);
		this.whole = whole;
	}

	/** Whether some of the box is not in the free space. */
	public static boolean sticksOut(VoxelShape free, VoxelShape box) {
		if (!(free instanceof Room r)) return Shapes.joinIsNotEmpty(free, box, BooleanOp.ONLY_SECOND);
		var b = box.bounds();
		for (var t : r.taken) if (t.intersects(b)) return true;
		return Shapes.joinIsNotEmpty(r.whole, box, BooleanOp.ONLY_SECOND);
	}

	/** The free space without the box. */
	public static VoxelShape without(VoxelShape free, VoxelShape box) {
		var r = free instanceof Room a ? a : new Room(free);
		r.taken.add(box.bounds());
		return r;
	}

	@Override public DoubleList getCoords(Direction.Axis axis) { return whole.getCoords(axis); }
}
