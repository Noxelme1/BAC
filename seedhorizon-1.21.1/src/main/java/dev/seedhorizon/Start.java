package dev.seedhorizon;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Where the game finds the mod. On a server it only tells players the seed, which is all they need to see its distance. */
@Mod("seedhorizon")
public final class Start {
	/** Of the world the player is in. Players and servers without the mod never see one. */
	record Seed(long seed) implements CustomPacketPayload {
		static final Type<Seed> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("seedhorizon", "seed"));
		static final StreamCodec<FriendlyByteBuf, Seed> CODEC = StreamCodec.of((b, s) -> b.writeLong(s.seed), b -> new Seed(b.readLong()));
		@Override public Type<Seed> type() { return TYPE; }
		/** So that no log ever has it. */
		@Override public String toString() { return "Seed"; }
	}

	private static final ModConfigSpec.BooleanValue TELLS, TREES;
	private static final ModConfigSpec SPEC;
	static {
		var b = new ModConfigSpec.Builder();
		TELLS = b.comment("Give the seed of this world to BigAhhhChunks in the game of each player, so that they see its distance at once. The mod never shows or saves it, but somebody with special tools could still get at it. If false, nothing is sent and players have to type the seed in with /bigahhhchunks seed.").define("tellSeed", true);
		TREES = b.comment("Trees grow independently of the order in which chunks are made, so that players with BigAhhhChunks see them in the distance exactly where they will be. Off, most still match. Only new chunks.").define("fixedTrees", false);
		SPEC = b.build();
	}

	public Start(IEventBus own, ModContainer mod) {
		mod.registerConfig(ModConfig.Type.SERVER, SPEC);
		own.addListener(FixedRegion::init);
		own.addListener((RegisterPayloadHandlersEvent e) -> e.registrar("1").optional().playToClient(Seed.TYPE, Seed.CODEC, (s, context) -> context.enqueueWork(() -> ServerSeed.given(s.seed))));
		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> tell(e.getEntity()));
		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> tell(e.getEntity()));
		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent e) -> tell(e.getEntity()));
		// The game fills these tables on first use, and breaks if two threads do so at once. Ours build houses next to its own.
		for (var g : com.mojang.math.OctahedralGroup.values()) g.rotate(net.minecraft.core.Direction.UP);
		if (FMLEnvironment.dist == Dist.CLIENT) SeedHorizon.start(own, mod);
	}

	/** Alone it is the player's own setting, on a server the server's. */
	public static boolean fixedTrees() { return FMLEnvironment.dist == Dist.CLIENT ? Config.INSTANCE.fixedTrees : TREES.get(); }

	private static void tell(net.minecraft.world.entity.player.Player who) {
		if (!(who instanceof ServerPlayer p) || !p.server.isDedicatedServer() && p.server.isSingleplayerOwner(p.getGameProfile()) || !TELLS.get()) return;
		if (p.connection.hasChannel(Seed.TYPE)) PacketDistributor.sendToPlayer(p, new Seed(p.serverLevel().getSeed()));
	}
}
