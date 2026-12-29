package dev.seedhorizon.mixin;

import dev.seedhorizon.Faces;
import dev.seedhorizon.Foliage;
import dev.seedhorizon.Nearby;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sorts the faces of real chunks by where they look, in the background where they are built. */
@Mixin(SectionCompiler.class)
public class SectionCompilerMixin {
	@Inject(method = "compile", at = @At("RETURN"), require = 0)
	private void seedhorizon$sort(CallbackInfoReturnable<SectionCompiler.Results> cir) {
		cir.getReturnValue().renderedLayers.forEach((layer, mesh) -> {
			if (Foliage.counting) Foliage.FACES.add(mesh.drawState().vertexCount() / 4);
			// Translucent faces have an order of their own.
			if (layer != ChunkSectionLayer.TRANSLUCENT && !Nearby.off) ((Nearby.Carrier) mesh).seedhorizon$faces(Faces.sort(mesh.vertexBuffer(), mesh.drawState().vertexCount() / 4));
		});
	}
}
