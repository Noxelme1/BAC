package dev.seedhorizon.look;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

/** The models of blocks. Any thread. */
public final class Models {
	private Models() {}

	public record Material(TextureAtlasSprite sprite) {}

	public record Model(BlockState state, BakedModel baked) {
		public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
			long seed = random.nextLong();
			for (RenderType type : baked.getRenderTypes(state, RandomSource.create(seed), ModelData.EMPTY)) {
				var layer = type == RenderType.translucent() || type == RenderType.tripwire() ? ChunkSectionLayer.TRANSLUCENT : type == RenderType.solid() ? ChunkSectionLayer.SOLID : ChunkSectionLayer.CUTOUT;
				parts.add((Direction d) -> {
					var out = new ArrayList<BakedQuad>();
					for (var q : baked.getQuads(state, d, RandomSource.create(seed), ModelData.EMPTY, type)) out.add(new BakedQuad(q, layer));
					return out;
				});
			}
		}
	}

	public static Model get(BlockState s) { return new Model(s, Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getBlockModel(s)); }
	public static Material getParticleMaterial(BlockState s) { return new Material(Minecraft.getInstance().getBlockRenderer().getBlockModelShaper().getParticleIcon(s)); }
	public static TextureAtlas atlas() { return Minecraft.getInstance().getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS); }
	public static TextureAtlasSprite missing() { return atlas().getSprite(MissingTextureAtlasSprite.getLocation()); }

	/** 0xAARRGGBB. */
	public static int pixel(NativeImage image, int x, int y) {
		int p = image.getPixelRGBA(x, y);
		return p & 0xFF00FF00 | (p & 255) << 16 | p >> 16 & 255;
	}
}
