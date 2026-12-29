package dev.seedhorizon.look;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

/** One of the game's faces with the names newer versions of the game use. */
public record BakedQuad(net.minecraft.client.renderer.block.model.BakedQuad quad, ChunkSectionLayer layer) {
	public record Material(TextureAtlasSprite sprite, ChunkSectionLayer layer, boolean isTinted, int tintIndex) {}

	private static final int CORNER = 8;

	public Vector3f position(int i) {
		int[] v = quad.getVertices();
		return new Vector3f(Float.intBitsToFloat(v[i * CORNER]), Float.intBitsToFloat(v[i * CORNER + 1]), Float.intBitsToFloat(v[i * CORNER + 2]));
	}

	public long packedUV(int i) { return (long) quad.getVertices()[i * CORNER + 4] << 32 | quad.getVertices()[i * CORNER + 5] & 0xFFFFFFFFL; }
	public Direction direction() { return quad.getDirection(); }
	public Material materialInfo() { return new Material(quad.getSprite(), layer, quad.isTinted(), quad.getTintIndex()); }
}
