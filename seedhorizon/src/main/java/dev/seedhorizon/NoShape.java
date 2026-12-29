package dev.seedhorizon;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;

/** Stays empty. The game enters blocks of trees by their distance from a corner, which for our trees is far away and would take a lot of memory. */
public final class NoShape extends DiscreteVoxelShape {
	public static final NoShape INSTANCE = new NoShape();

	private NoShape() { super(1, 1, 1); }

	@Override public boolean isFull(int x, int y, int z) { return false; }
	@Override public void fill(int x, int y, int z) {}
	@Override public boolean isEmpty() { return true; }
	@Override public int firstFull(Direction.Axis a) { return 1; }
	@Override public int lastFull(Direction.Axis a) { return 0; }
}
