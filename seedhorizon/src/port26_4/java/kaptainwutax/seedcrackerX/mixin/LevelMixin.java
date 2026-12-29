package kaptainwutax.seedcrackerX.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The finders ask for biomes by this name, which is gone since 26.4. */
@Mixin(Level.class)
public abstract class LevelMixin {
	@Unique public Holder<Biome> getNoiseBiome(int x, int y, int z) {
		return ((Level) (Object) this).getBiome(new BlockPos((x << 2) + 2, (y << 2) + 2, (z << 2) + 2));
	}
}
