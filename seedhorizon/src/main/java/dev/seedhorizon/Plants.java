package dev.seedhorizon;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Grass, flowers and the like: two crossed pictures, or one that lies on the ground. Voxels.plants lists them, with the
 * picture instead of the look, as both halves of tall ones are the same block. Any thread.
 */
final class Plants {
	/** Added to a tint: it has the colour of the grass below it; and from bit QUARTERS on, which quarters of the block something lying on the ground covers, none for upright ones. */
	static final int GRASSY = 1 << 26, QUARTERS = 28;
	/** Added to a tint: it hangs on sides of its block, in the place of the quarters: west, north, east, south, as in Mesher.SIDES. */
	static final int HANGING = 1 << 27;
	/** The coarsest cells that carry plants. */
	static final int STEP = 2;

	/** tint: number of the tint in the block's model, or -1. quarters: by x and z. high: in sixteenths, for those lying on the ground. */
	record Kind(BlockState state, short sprite, int tint, int quarters, int high) {
		boolean hanging() { return state.getBlock() instanceof VineBlock; }
		boolean grassy() { return tint >= 0 && !hanging() && !state.is(Blocks.LEAF_LITTER) && !state.is(Blocks.LILY_PAD); }
		/** color: what the game would give it. */
		int tint(int color) { return (tint < 0 ? 0xFFFFFF : color & 0xFCFCFC) | quarters << QUARTERS | (grassy() ? GRASSY : 0) | (hanging() ? HANGING : 0); }
	}

	private static final ConcurrentHashMap<BlockState, Optional<Kind>> KNOWN = new ConcurrentHashMap<>();
	private static final ConcurrentHashMap<Short, BlockState> BY_SPRITE = new ConcurrentHashMap<>();
	private static volatile boolean complete;

	static void forget() {
		complete = false;
		bamboo = null;
		KNOWN.clear();
		BY_SPRITE.clear();
	}

	/** Null for everything else. */
	static Kind of(BlockState s) {
		var k = KNOWN.get(s);
		if (k == null) {
			// The model of a sign that stands askew looks like a plant.
			KNOWN.put(s, k = Optional.ofNullable(s.getBlock() instanceof net.minecraft.world.level.block.EntityBlock ? null : create(s)));
			k.ifPresent(p -> BY_SPRITE.putIfAbsent(p.sprite, s));
		}
		return k.orElse(null);
	}

	/** A block with this picture. */
	static BlockState state(short sprite) {
		var s = BY_SPRITE.get(sprite);
		if (s != null) return s;
		// Read from disk, and no such plant has been met since the start.
		if (!complete) {
			for (Block b : BuiltInRegistries.BLOCK) for (BlockState o : b.getStateDefinition().getPossibleStates()) of(o);
			complete = true;
		}
		return BY_SPRITE.getOrDefault(sprite, Blocks.SHORT_GRASS.defaultBlockState());
	}

	/** Pictures of bamboo: the stalk, small leaves, large leaves. Null without them. */
	static Looks.Sprite[] bamboo() {
		var b = bamboo;
		if (b == null) {
			b = new Looks.Sprite[3];
			var s = Blocks.BAMBOO.defaultBlockState();
			var leaves = net.minecraft.world.level.block.state.properties.BlockStateProperties.BAMBOO_LEAVES;
			try {
				b[0] = picture(s, false);
				b[1] = picture(s.setValue(leaves, net.minecraft.world.level.block.state.properties.BambooLeaves.SMALL), true);
				b[2] = picture(s.setValue(leaves, net.minecraft.world.level.block.state.properties.BambooLeaves.LARGE), true);
			} catch (RuntimeException e) {
				SeedHorizon.LOG.debug("No bamboo", e);
			}
			bamboo = b;
		}
		return b[0] == null || b[1] == null || b[2] == null ? null : b;
	}

	private static volatile Looks.Sprite[] bamboo;

	/** The picture of the first upright face that is as wide as a block, or that is not. */
	private static Looks.Sprite picture(BlockState s, boolean wide) {
		List<BlockStateModelPart> parts = new ArrayList<>();
		Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(s).collectParts(RandomSource.create(42), parts);
		for (var p : parts) for (BakedQuad q : p.getQuads(null)) {
			float x0 = 9, x1 = -9, z0 = 9, z1 = -9;
			for (int i = 0; i < 4; i++) {
				var v = q.position(i);
				x0 = Math.min(x0, v.x()); z0 = Math.min(z0, v.z());
				x1 = Math.max(x1, v.x()); z1 = Math.max(z1, v.z());
			}
			if (Math.max(x1 - x0, z1 - z0) > .4f == wide) return Looks.sprite(Looks.sprite(q.materialInfo().sprite()) & 0xFFFF);
		}
		return null;
	}

	private static Kind vine(BlockState s) {
		int sides = (s.getValue(VineBlock.WEST) ? 1 : 0) | (s.getValue(VineBlock.NORTH) ? 2 : 0) | (s.getValue(VineBlock.EAST) ? 4 : 0) | (s.getValue(VineBlock.SOUTH) ? 8 : 0);
		List<BlockStateModelPart> parts = new ArrayList<>();
		Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(s).collectParts(RandomSource.create(42), parts);
		for (var p : parts) for (BakedQuad q : p.getQuads(null)) {
			var m = q.materialInfo();
			return sides == 0 ? null : new Kind(s, Looks.sprite(m.sprite()), m.isTinted() ? m.tintIndex() : -1, sides, 0);
		}
		return null;
	}

	private static Kind create(BlockState s) {
		if (s.isAir() || s.is(Blocks.SNOW) || !s.getFluidState().isEmpty()) return null;
		try {
			if (s.getBlock() instanceof VineBlock) return vine(s);
			if (!s.is(Blocks.LILY_PAD) && !s.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return null;
			List<BlockStateModelPart> parts = new ArrayList<>();
			Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(s).collectParts(RandomSource.create(42), parts);
			short sprite = 0;
			int flat = -1, quarters = 0, high = 1;
			for (var p : parts) for (BakedQuad q : p.getQuads(null)) {
				float x0 = 9, y0 = 9, z0 = 9, x1 = -9, y1 = -9, z1 = -9;
				for (int i = 0; i < 4; i++) {
					var v = q.position(i);
					x0 = Math.min(x0, v.x()); y0 = Math.min(y0, v.y()); z0 = Math.min(z0, v.z());
					x1 = Math.max(x1, v.x()); y1 = Math.max(y1, v.y()); z1 = Math.max(z1, v.z());
				}
				var m = q.materialInfo();
				int tint = m.isTinted() ? m.tintIndex() : -1;
				if (x1 - x0 > .4f && z1 - z0 > .4f && y1 - y0 > .2f) return new Kind(s, Looks.sprite(m.sprite()), tint, 0, 0);
				if (q.direction() != Direction.UP || y1 - y0 > .01f || y1 > .25f) continue;
				for (int i = 0; i < 4; i++) if (x0 < .25f + (i & 1) * .5f && x1 > .25f + (i & 1) * .5f && z0 < .25f + (i >> 1) * .5f && z1 > .25f + (i >> 1) * .5f) quarters |= 1 << i;
				if (high == 1 && quarters != 0) {
					sprite = Looks.sprite(m.sprite());
					flat = tint;
					high = Math.max(1, Math.round(y1 * 16));
				}
			}
			return quarters == 0 ? null : new Kind(s, sprite, flat, quarters, high);
		} catch (RuntimeException e) {
			SeedHorizon.LOG.debug("No plant for {}", s, e);
			return null;
		}
	}
}
