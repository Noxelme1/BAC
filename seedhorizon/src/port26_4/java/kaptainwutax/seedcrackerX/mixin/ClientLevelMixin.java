package kaptainwutax.seedcrackerX.mixin;

import kaptainwutax.seedcrackerX.SeedCracker;
import kaptainwutax.seedcrackerX.config.StructureSave;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** SeedCrackerX's mixin with the names of Minecraft 26.4. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
	@Inject(method = "disconnect", at = @At("HEAD"))
	private void disconnect(Component reason, CallbackInfo ci) {
		var storage = SeedCracker.get().getDataStorage();
		StructureSave.saveStructures(storage.baseSeedData);
		SeedCracker.get().reset();
	}

	@Inject(method = "getUncachedBiome", at = @At("HEAD"), cancellable = true)
	private void getGeneratorStoredBiome(int x, int y, int z, CallbackInfoReturnable<Holder<Biome>> cir) {
		((ClientLevel) (Object) this).registryAccess().lookupOrThrow(Registries.BIOME).get(Biomes.THE_VOID).ifPresent(cir::setReturnValue);
	}
}
