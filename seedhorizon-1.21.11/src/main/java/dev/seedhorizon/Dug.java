package dev.seedhorizon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;

/** A chunk of nothing but stone, which only tells what is dug out of it. */
final class Dug extends ProtoChunk {
	interface Block { void at(int x, int y, int z); }
	private final Block dug;

	Dug(ChunkPos at, LevelHeightAccessor height, RegistryAccess registries, Block dug) {
		super(at, UpgradeData.EMPTY, height, PalettedContainerFactory.create(registries), null);
		this.dug = dug;
	}

	@Override public BlockState getBlockState(BlockPos p) { return Blocks.STONE.defaultBlockState(); }

	@Override public BlockState setBlockState(BlockPos p, BlockState s, int flags) {
		if (!s.blocksMotion()) dug.at(p.getX(), p.getY(), p.getZ());
		return null;
	}

	@Override public void markPosForPostprocessing(BlockPos p) {}
}
