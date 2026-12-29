package dev.seedhorizon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.BlockUtil;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.phys.Vec3;

/** The inside of a portal frame. corner is the lowest block, axis the horizontal direction the frame runs in. */
record Opening(BlockPos corner, Direction.Axis axis, int width, int height) {
	/** The portal a block belongs to, or null. */
	static Opening at(BlockGetter level, BlockPos pos) {
		var s = level.getBlockState(pos);
		if (!s.is(Blocks.NETHER_PORTAL)) return null;
		var axis = s.getValue(NetherPortalBlock.AXIS);
		var r = BlockUtil.getLargestRectangleAround(pos, axis, 21, Direction.Axis.Y, 21, p -> level.getBlockState(p) == s);
		return new Opening(r.minCorner.immutable(), axis, r.axis1Size, r.axis2Size);
	}

	boolean alongX() { return axis == Direction.Axis.X; }

	/** Middle of the lower edge. */
	Vec3 foot() { return new Vec3(corner.getX() + (alongX() ? width / 2.0 : .5), corner.getY(), corner.getZ() + (alongX() ? .5 : width / 2.0)); }

	/** Distance from the plane of the portal, with a sign for the side. */
	double side(Vec3 p) { return alongX() ? p.z - corner.getZ() - .5 : p.x - corner.getX() - .5; }

	boolean contains(BlockPos p) {
		int a = alongX() ? p.getX() - corner.getX() : p.getZ() - corner.getZ(), b = alongX() ? p.getZ() - corner.getZ() : p.getX() - corner.getX(), y = p.getY() - corner.getY();
		return a >= 0 && a < width && b == 0 && y >= 0 && y < height;
	}

	/** Whether some of it is in the chunk with this lowest corner. */
	boolean touches(int x, int z) {
		int x0 = corner.getX(), z0 = corner.getZ();
		return x0 < x + 16 && x0 + (alongX() ? width : 1) > x && z0 < z + 16 && z0 + (alongX() ? 1 : width) > z;
	}

	/** Whether a face lies in the opening, not on the frame around it. */
	boolean holds(double x0, double y0, double z0, double x1, double y1, double z1) {
		double a0 = alongX() ? x0 - corner.getX() : z0 - corner.getZ(), a1 = alongX() ? x1 - corner.getX() : z1 - corner.getZ();
		double b0 = alongX() ? z0 - corner.getZ() : x0 - corner.getX(), b1 = alongX() ? z1 - corner.getZ() : x1 - corner.getX();
		return b0 > 0 && b1 < 1 && a0 >= 0 && a1 <= width && y0 >= corner.getY() && y1 <= corner.getY() + height;
	}

	double distance(Vec3 p) {
		double a = Math.abs((alongX() ? p.x - corner.getX() : p.z - corner.getZ()) - width / 2.0) - width / 2.0, y = Math.abs(p.y - corner.getY() - height / 2.0) - height / 2.0;
		return Math.sqrt(Math.max(0, a) * Math.max(0, a) + Math.max(0, y) * Math.max(0, y) + side(p) * side(p));
	}

	/** Between an even and an odd width the middles are half a block off. Blocks have to lie on blocks, there and back alike. */
	private double shift(Opening o) { return (o.width - width & 1) == 0 ? 0 : width > o.width ? .5 : -.5; }

	/** Where something here is on the other side. The game turns people by 90 degrees between frames of different direction. */
	Vec3 to(Opening o, Vec3 p) {
		var v = p.subtract(foot());
		double s = shift(o);
		return o.foot().add(o.axis == axis ? v : new Vec3(-v.z, v.y, v.x)).add(o.alongX() ? s : 0, 0, o.alongX() ? 0 : s);
	}

	/** This opening as it lies on the other side. */
	Opening on(Opening o) {
		int a = (int) Math.round((o.width - width) / 2.0 + shift(o));
		return new Opening(o.corner.offset(o.alongX() ? a : 0, 0, o.alongX() ? 0 : a), o.axis, width, height);
	}
}
