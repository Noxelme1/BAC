package dev.seedhorizon.mixin;

import dev.seedhorizon.ServerSeed;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** SeedCrackerX writes seeds that are too many for the chat into the log. */
@Pseudo
@Mixin(targets = "kaptainwutax.seedcrackerX.cracker.storage.TimeMachine", remap = false)
public class CrackerLogMixin {
	@ModifyArg(method = "*", at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;info(Ljava/lang/String;)V", remap = false), require = 0)
	private String seedhorizon$noSeeds(String text) { return ServerSeed.withoutSeeds(text); }
}
