package dev.seedhorizon;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;

/** A list of single blocks above the ground: leaves, logs and the like. Positions are relative to an origin chosen by the owner. */
public final class Voxels {
	/** x and z use 10 bits each (-64..959), y 12 bits (-2048..2047). */
	public final IntArrayList pos;
	/** Added to a tint: the block carries a layer of snow. */
	public static final int SNOWY = 1 << 24;
	/** Added to the tint of a chorus flower that still grows. Those of the world itself have stopped. */
	static final int LIVE = 1 << 25;

	/** Index into looks and tints. */
	public final ShortArrayList kind;
	public final ShortArrayList looks = new ShortArrayList();
	public final IntArrayList tints = new IntArrayList();

	public Voxels() { this(0); }

	/** size: about how many there will be. */
	public Voxels(int size) { this(new IntArrayList(size), new ShortArrayList(size)); }

	private Voxels(IntArrayList pos, ShortArrayList kind) {
		this.pos = pos;
		this.kind = kind;
	}

	/** A copy that takes no more room than it needs. */
	Voxels packed() {
		var v = new Voxels(new IntArrayList(pos), new ShortArrayList(kind));
		v.looks.addAll(looks);
		v.tints.addAll(tints);
		if (plants != null) v.plants = plants.packed();
		if (soil != null) v.soil = soil.packed();
		return v;
	}

	void clear() {
		for (var l : new it.unimi.dsi.fastutil.ints.IntArrayList[]{pos, tints}) l.clear();
		kind.clear();
		looks.clear();
		plants = soil = null;
	}

	public static int pack(int x, int y, int z) { return x + 64 | z + 64 << 10 | y + 2048 << 20; }
	public static int x(int p) { return (p & 1023) - 64; }
	public static int z(int p) { return (p >>> 10 & 1023) - 64; }
	public static int y(int p) { return (p >>> 20) - 2048; }

	/** Grass and flowers, see Plants, or null. Their looks are numbers of pictures. */
	Voxels plants;

	Voxels plants() { return plants == null ? plants = new Voxels() : plants; }

	/** Ground that patches and ponds have changed: the block that lies there now. Its tint is the top of the water or lava above, or NONE. Null for none. */
	Voxels soil;

	Voxels soil() { return soil == null ? soil = new Voxels() : soil; }

	/** Set for a chunk in which a structure stands; not part of the list. */
	House.Blocks house;

	public int kindOf(short look, int tint) {
		int k = 0;
		for (; k < looks.size(); k++) if (looks.getShort(k) == look && tints.getInt(k) == tint) return k;
		looks.add(look);
		tints.add(tint);
		return k;
	}

	public void add(int x, int y, int z, int kind) {
		pos.add(pack(x, y, z));
		this.kind.add((short) kind);
	}

	public int size() { return pos.size(); }
}
