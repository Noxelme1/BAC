package dev.seedhorizon.mixin;

import dev.seedhorizon.Faces;
import dev.seedhorizon.Nearby;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
public class CompiledSectionMeshMixin implements Nearby.Kept {
	@Unique private final Nearby.Piece[] seedhorizon$pieces = new Nearby.Piece[3];
	@Unique private Faces seedhorizon$solid, seedhorizon$cutout;

	@Inject(method = "<init>", at = @At("RETURN"), require = 0)
	private void seedhorizon$take(TranslucencyPointOfView view, SectionCompiler.Results results, long start, CallbackInfo ci) {
		if (results.renderedLayers.get(ChunkSectionLayer.SOLID) instanceof Nearby.Carrier c) seedhorizon$solid = c.seedhorizon$faces();
		if (results.renderedLayers.get(ChunkSectionLayer.CUTOUT) instanceof Nearby.Carrier c) seedhorizon$cutout = c.seedhorizon$faces();
	}

	@Override public Nearby.Piece[] seedhorizon$pieces() { return seedhorizon$pieces; }
	@Override public Faces seedhorizon$faces(ChunkSectionLayer layer) { return layer == ChunkSectionLayer.SOLID ? seedhorizon$solid : layer == ChunkSectionLayer.CUTOUT ? seedhorizon$cutout : null; }
}
