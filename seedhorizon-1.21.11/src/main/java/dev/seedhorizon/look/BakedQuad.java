package dev.seedhorizon.look;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import org.joml.Vector3fc;

/** One of the game's faces with the names newer versions of the game use. */
public record BakedQuad(net.minecraft.client.renderer.block.model.BakedQuad quad, ChunkSectionLayer layer) {
	public record Material(TextureAtlasSprite sprite, ChunkSectionLayer layer, boolean isTinted, int tintIndex) {}

	public Vector3fc position(int i) { return quad.position(i); }
	public long packedUV(int i) { return quad.packedUV(i); }
	public Direction direction() { return quad.direction(); }
	public Material materialInfo() { return new Material(quad.sprite(), layer, quad.isTinted(), quad.tintIndex()); }
}
