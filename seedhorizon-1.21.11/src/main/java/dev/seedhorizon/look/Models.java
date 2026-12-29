package dev.seedhorizon.look;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.block.model.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

/** The models of blocks. Any thread. */
public final class Models {
	private Models() {}

	public record Material(TextureAtlasSprite sprite) {}

	public record Model(BlockState state, BlockStateModel baked) {
		public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
			var layer = ItemBlockRenderTypes.getChunkRenderType(state);
			var to = layer == ChunkSectionLayer.TRIPWIRE ? ChunkSectionLayer.TRANSLUCENT : layer;
			for (var part : baked.collectParts(random)) parts.add((Direction d) -> part.getQuads(d).stream().map(q -> new BakedQuad(q, to)).toList());
		}
	}

	private static BlockStateModel model(BlockState s) { return Minecraft.getInstance().getModelManager().getBlockModelShaper().getBlockModel(s); }
	public static Model get(BlockState s) { return new Model(s, model(s)); }
	public static Material getParticleMaterial(BlockState s) { return new Material(model(s).particleIcon()); }
}
