package dev.seedhorizon.mixin;

import dev.seedhorizon.SeedTerrain;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Villages ask for the height under every house. On our own threads that is answered much quicker; the game's own ones notice nothing. */
@Mixin(ChunkGenerator.class)
public class ChunkGeneratorMixin {
	@Inject(method = "getFirstFreeHeight", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$free(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random, CallbackInfoReturnable<Integer> cir) {
		var t = SeedTerrain.ASKS.get();
		int y = t == null ? SeedTerrain.UNSURE : t.free(x, z, type);
		if (y != SeedTerrain.UNSURE) cir.setReturnValue(y);
	}

	@Inject(method = "getFirstOccupiedHeight", at = @At("HEAD"), cancellable = true, require = 0)
	private void seedhorizon$occupied(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random, CallbackInfoReturnable<Integer> cir) {
		var t = SeedTerrain.ASKS.get();
		int y = t == null ? SeedTerrain.UNSURE : t.free(x, z, type);
		if (y != SeedTerrain.UNSURE) cir.setReturnValue(y - 1);
	}
}
