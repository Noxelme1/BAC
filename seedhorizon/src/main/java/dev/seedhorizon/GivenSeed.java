package dev.seedhorizon;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Sent by servers with our plugin, see seedhorizon-server: the seed of the world the player is in. */
record GivenSeed(long seed) implements CustomPacketPayload {
	private static final Type<GivenSeed> TYPE = new Type<>(Identifier.fromNamespaceAndPath("seedhorizon", "seed"));
	private static final StreamCodec<FriendlyByteBuf, GivenSeed> CODEC = StreamCodec.of((b, s) -> b.writeLong(s.seed), b -> new GivenSeed(b.readLong()));

	static void listen() {
		PayloadTypeRegistry.clientboundPlay().register(TYPE, CODEC);
		ClientPlayNetworking.registerGlobalReceiver(TYPE, (s, c) -> ServerSeed.given(s.seed));
	}

	@Override public Type<GivenSeed> type() { return TYPE; }

	/** So that no log ever has it. */
	@Override public String toString() { return "GivenSeed"; }
}
