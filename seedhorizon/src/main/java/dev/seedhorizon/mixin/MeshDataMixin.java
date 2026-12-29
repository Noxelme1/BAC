package dev.seedhorizon.mixin;

import com.mojang.blaze3d.vertex.MeshData;
import dev.seedhorizon.Faces;
import dev.seedhorizon.Nearby;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(MeshData.class)
public class MeshDataMixin implements Nearby.Carrier {
	@Unique private Faces seedhorizon$faces;

	@Override public Faces seedhorizon$faces() { return seedhorizon$faces; }
	@Override public void seedhorizon$faces(Faces faces) { seedhorizon$faces = faces; }
}
