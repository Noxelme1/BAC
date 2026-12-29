package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Plants of mods may ask the real world for chunks. For distant land it would have to be created first, while our thread waits. */
@Mixin(ServerChunkCache.class)
public class ServerChunkCacheMixin {
	@Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", require = 0,
		at = @At(value = "INVOKE", remap = false, target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
	private void seedhorizon$no(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<ChunkAccess> cir) {
		if (Preview.PLANTING.get()) throw new IllegalStateException("The preview of distant land must not load chunks");
	}
}
