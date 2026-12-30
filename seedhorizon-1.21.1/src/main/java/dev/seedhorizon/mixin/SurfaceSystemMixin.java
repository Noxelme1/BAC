package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.gen.SurfaceBiomes;
import dev.seedhorizon.gen.SurfacePlan;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** See SurfacePlan and SurfaceBiomes. */
@Mixin(SurfaceSystem.class)
public class SurfaceSystemMixin {
	/** The rules last asked for, and the same sorted. */
	@Unique private volatile SurfaceRules.RuleSource[] seedhorizon$rules;

	@ModifyVariable(method = {"buildSurface", "topMaterial"}, at = @At("HEAD"), argsOnly = true, require = 0)
	private SurfaceRules.RuleSource seedhorizon$byBiome(SurfaceRules.RuleSource rules) {
		if (SurfacePlan.off) return rules;
		var known = seedhorizon$rules;
		if (known == null || known[0] != rules) seedhorizon$rules = known = new SurfaceRules.RuleSource[]{rules, SurfacePlan.of(rules)};
		return known[1];
	}

	@ModifyVariable(method = "buildSurface", at = @At("HEAD"), argsOnly = true, require = 0)
	private BiomeManager seedhorizon$biomes(BiomeManager own, @Local(argsOnly = true) ChunkAccess chunk) { return SurfaceBiomes.of(own, chunk); }
}
