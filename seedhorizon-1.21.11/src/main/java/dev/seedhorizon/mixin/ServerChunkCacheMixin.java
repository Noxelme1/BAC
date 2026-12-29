package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Plants of mods may ask the real world for chunks. For distant land it would have to be created first, while our thread waits. */
@Mixin(value = ServerChunkCache.class, priority = 3000)
public class ServerChunkCacheMixin {
	@Shadow @Final Thread mainThread;

	// Lithium has a method of its own in place of the game's, hence the priority, and the start of it as the only sure place.
	@Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", at = @At("HEAD"), require = 0, cancellable = true)
	private void seedhorizon$no(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<ChunkAccess> cir) {
		if (Thread.currentThread() == mainThread || !Preview.PLANTING.get()) return;
		// Plants that keep away from buildings: here there are none in the way.
		if (status == ChunkStatus.STRUCTURE_REFERENCES || status == ChunkStatus.STRUCTURE_STARTS)
			cir.setReturnValue(new ProtoChunk(new ChunkPos(x, z), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 0), null, null));
		else throw new IllegalStateException("The preview of distant land must not load chunks");
	}
}
