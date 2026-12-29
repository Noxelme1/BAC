package dev.seedhorizon.mixin;

import dev.seedhorizon.FixedRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(StructureStart.class)
public class StructureStartMixin {
	@Inject(method = "placeInChunk", at = @At("HEAD"), require = 0)
	private void seedhorizon$begin(WorldGenLevel level, StructureManager m, ChunkGenerator g, RandomSource r, BoundingBox b, ChunkPos p, CallbackInfo ci) {
		if (level instanceof FixedRegion f) f.structure(true);
	}

	@Inject(method = "placeInChunk", at = @At("RETURN"), require = 0)
	private void seedhorizon$end(WorldGenLevel level, StructureManager m, ChunkGenerator g, RandomSource r, BoundingBox b, ChunkPos p, CallbackInfo ci) {
		if (level instanceof FixedRegion f) f.structure(false);
	}
}
