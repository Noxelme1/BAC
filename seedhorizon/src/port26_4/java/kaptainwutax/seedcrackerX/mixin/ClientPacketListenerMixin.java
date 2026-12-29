package kaptainwutax.seedcrackerX.mixin;

import kaptainwutax.seedcrackerX.config.StructureSave;
import kaptainwutax.seedcrackerX.finder.FinderQueue;
import kaptainwutax.seedcrackerX.finder.ReloadFinders;
import kaptainwutax.seedcrackerX.util.Log;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** SeedCrackerX's mixin without the checksum of the seed, which servers no longer send since 26.4. SeedHorizon settles the rest with biomes. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Shadow private ClientLevel level;

	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void onChunkData(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
		FinderQueue.get().onChunkData(level, new ChunkPos(packet.x(), packet.z()));
	}

	@Inject(method = "handleLogin", at = @At("TAIL"))
	private void onGameJoin(ClientboundLoginPacket packet, CallbackInfo ci) {
		seedcracker$height();
		var saved = StructureSave.loadStructures();
		if (!saved.isEmpty()) Log.warn("foundRestorableStructures", saved.size());
	}

	@Inject(method = "handleRespawn", at = @At("TAIL"))
	private void onPlayerRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) { seedcracker$height(); }

	@Unique private void seedcracker$height() {
		var type = level.dimensionType();
		ReloadFinders.reloadHeight(type.minY(), type.minY() + type.logicalHeight());
	}
}
