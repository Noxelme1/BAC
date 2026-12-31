package dev.seedhorizon;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/** The upright and level faces of a block's real model, in sixteenths of a block. Any thread. */
record Form(boolean full, Face[] faces, boolean known) {
	Form(boolean full, Face[] faces) { this(full, faces, true); }

	/** PLAIN: small parts such as a lantern use a corner of their picture; the average colour of that corner is close enough. */
	static final int CUTOUT = 1, CLEAR = 2, PLAIN = 4;

	/** side: like in Mesher. cull: hidden behind a solid neighbour. */
	record Face(int side, int x0, int y0, int z0, int x1, int y1, int z1, short sprite, int tint, int flags, boolean cull, int color) {
		Face(int side, int x0, int y0, int z0, int x1, int y1, int z1, short sprite, int tint, int flags, boolean cull) { this(side, x0, y0, z0, x1, y1, z1, sprite, tint, flags, cull, 0xFFFFFF); }
	}

	private static final ConcurrentHashMap<BlockState, Form> KNOWN = new ConcurrentHashMap<>();

	static void forget() {
		KNOWN.clear();
		Moulds.forget();
	}

	/** The model of these does not show all of them. */
	private static boolean more(BlockState s) { return s.is(net.minecraft.world.level.block.Blocks.BELL); }

	static Form of(BlockState s) {
		Form f = KNOWN.get(s);
		if (f == null) {
			f = create(s);
			if (Boolean.getBoolean("lodtest.forms") && s.getBlock() instanceof net.minecraft.world.level.block.EntityBlock) System.out.println("LODTEST form " + s + " " + f.faces.length + " " + java.util.Arrays.toString(f.faces).replace("Face", ""));
			// Otherwise it is only for now.
			if (f.known) KNOWN.put(s, f);
		}
		return f;
	}

	static int side(Direction d) {
		return switch (d) {
			case WEST -> Mesher.WEST;
			case EAST -> Mesher.EAST;
			case NORTH -> Mesher.NORTH;
			case SOUTH -> Mesher.SOUTH;
			case UP -> Mesher.UP;
			default -> Mesher.DOWN;
		};
	}

	private static Form create(BlockState s) {
		// What stands askew, such as a sign, is turned to the next side.
		var turned = net.minecraft.world.level.block.state.properties.BlockStateProperties.ROTATION_16;
		if (s.hasProperty(turned)) s = s.setValue(turned, (s.getValue(turned) + 2) / 4 * 4 & 15);
		var out = new ArrayList<Face>();
		if (!s.getFluidState().isEmpty() && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
			short sprite = Looks.sprite(net.minecraft.resources.Identifier.withDefaultNamespace(s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) ? "block/lava_still" : "block/water_still"));
			int h = s.getFluidState().isSource() ? 14 : Math.max(2, s.getFluidState().getAmount() * 2 - 2), flags = s.getFluidState().is(net.minecraft.tags.FluidTags.WATER) ? CLEAR : 0;
			out.add(new Face(Mesher.UP, 0, h, 0, 16, h, 16, sprite, 0, flags, true));
			out.add(new Face(Mesher.WEST, 0, 0, 0, 0, 16, 16, sprite, 0, flags, true));
			out.add(new Face(Mesher.EAST, 16, 0, 0, 16, 16, 16, sprite, 0, flags, true));
			out.add(new Face(Mesher.NORTH, 0, 0, 0, 16, 16, 0, sprite, 0, flags, true));
			out.add(new Face(Mesher.SOUTH, 0, 0, 16, 16, 16, 16, sprite, 0, flags, true));
			return new Form(false, out.toArray(Face[]::new));
		}
		var models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
		List<BlockStateModelPart> parts = new ArrayList<>();
		try {
			models.get(s).collectParts(RandomSource.create(42), parts);
			for (var p : parts) {
				for (Direction d : Direction.values()) for (BakedQuad q : p.getQuads(d)) add(out, q, true, s.getLightEmission() > 0);
				for (BakedQuad q : p.getQuads(null)) add(out, q, false, s.getLightEmission() > 0);
			}
		} catch (RuntimeException e) {
			SeedHorizon.LOG.debug("No model for {}", s, e);
		}
		boolean full = s.isSolidRender();
		if (full) {
			// One face per side is enough; more are overlays.
			var one = new Face[6];
			for (Face f : out) if (one[f.side] == null) one[f.side] = f;
			full = !List.of(0, 1, 2, 3, 4, 5).stream().anyMatch(i -> one[i] == null);
			if (full) return new Form(true, one);
		}
		var made = out.isEmpty() || more(s) ? Moulds.of(s) : List.<Face>of();
		if (made != null) out.addAll(made);
		if (out.isEmpty()) {
			// Where nobody can tell, the outline has to do.
			short sprite = Looks.sprite(models.getParticleMaterial(s).sprite());
			for (var b : s.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) for (int side = 0; side < 6; side++) {
				int[] c = {at(b.minX), at(b.minY), at(b.minZ), at(b.maxX), at(b.maxY), at(b.maxZ)};
				int axis = side == Mesher.WEST || side == Mesher.EAST ? 0 : side == Mesher.UP || side == Mesher.DOWN ? 1 : 2;
				if (side == Mesher.EAST || side == Mesher.UP || side == Mesher.SOUTH) c[axis] = c[axis + 3];
				else c[axis + 3] = c[axis];
				out.add(new Face(side, c[0], c[1], c[2], c[3], c[4], c[5], sprite, -1, 0, false));
			}
		}
		return new Form(false, out.toArray(Face[]::new), made != null);
	}

	private static int at(double v) { return Math.clamp(Math.round(v * 16), 0, 16); }

	private static int corner(BakedQuad q) {
		float u0 = 1, v0 = 1, u1 = 0, v1 = 0;
		for (int i = 0; i < 4; i++) {
			long uv = q.packedUV(i);
			float u = UVPair.unpackU(uv), v = UVPair.unpackV(uv);
			u0 = Math.min(u0, u); v0 = Math.min(v0, v);
			u1 = Math.max(u1, u); v1 = Math.max(v1, v);
		}
		return Looks.average(q.materialInfo().sprite(), u0, v0, u1, v1);
	}

	private static void add(List<Face> out, BakedQuad q, boolean cull, boolean lit) {
		float x0 = 9, y0 = 9, z0 = 9, x1 = -9, y1 = -9, z1 = -9;
		for (int i = 0; i < 4; i++) {
			var p = q.position(i);
			x0 = Math.min(x0, p.x()); y0 = Math.min(y0, p.y()); z0 = Math.min(z0, p.z());
			x1 = Math.max(x1, p.x()); y1 = Math.max(y1, p.y()); z1 = Math.max(z1, p.z());
		}
		int side = side(q.direction());
		float thick = side == Mesher.WEST || side == Mesher.EAST ? x1 - x0 : side == Mesher.UP || side == Mesher.DOWN ? y1 - y0 : z1 - z0;
		// Slightly tilted ones, as of torches on walls, are put upright. Crossed ones, as of plants, are too small to matter.
		if (thick > .4f) return;
		if (thick > .01f) switch (side) {
			case Mesher.WEST, Mesher.EAST -> x0 = x1 = (x0 + x1) / 2;
			case Mesher.UP, Mesher.DOWN -> y0 = y1 = (y0 + y1) / 2;
			default -> z0 = z1 = (z0 + z1) / 2;
		}
		var m = q.materialInfo();
		int flags = m.layer() == ChunkSectionLayer.TRANSLUCENT ? CLEAR : m.layer() == ChunkSectionLayer.CUTOUT ? CUTOUT : 0;
		if ((flags == CUTOUT || lit && flags == 0) && Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0)) <= .5f) flags = PLAIN;
		var f = new Face(side, at(x0), at(y0), at(z0), at(x1), at(y1), at(z1), Looks.sprite(m.sprite()), m.isTinted() ? m.tintIndex() : -1, flags, cull, flags == PLAIN ? corner(q) : 0xFFFFFF);
		int a = Math.max(f.x1 - f.x0, f.z1 - f.z0);
		if (a > 0 && (side == Mesher.UP || side == Mesher.DOWN ? f.x1 > f.x0 && f.z1 > f.z0 : f.y1 > f.y0)) out.add(f);
	}
}
