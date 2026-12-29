package dev.seedhorizon;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Properties;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

/** What both sides need. On a server the mod only tells players the seed, which is all they need to see its distance. */
public final class Start implements ModInitializer {
	/** Of the world the player is in. Players and servers without the mod never see one. */
	record Seed(long seed) implements CustomPacketPayload {
		static final Type<Seed> TYPE = new Type<>(Identifier.fromNamespaceAndPath("seedhorizon", "seed"));
		static final StreamCodec<FriendlyByteBuf, Seed> CODEC = StreamCodec.of((b, s) -> b.writeLong(s.seed), b -> new Seed(b.readLong()));
		@Override public Type<Seed> type() { return TYPE; }
		/** So that no log ever has it. */
		@Override public String toString() { return "Seed"; }
	}

	private static final boolean CLIENT = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
	private static final String EXPLAIN = """
		 tellSeed: give the seed of this world to BigAhhhChunks in the game of each player, so that they see its distance at once. The mod never shows or saves it, but somebody with special tools could still get at it. If false, nothing is sent and players have to type the seed in with /bigahhhchunks seed.
		 fixedTrees: trees grow independently of the order in which chunks are made, so that players with BigAhhhChunks see them in the distance exactly where they will be. If false, most still match. Only new chunks.""";
	private static boolean tells = true, trees;

	@Override public void onInitialize() {
		FixedRegion.init();
		if (!CLIENT) settings();
		PayloadTypeRegistry.playS2C().register(Seed.TYPE, Seed.CODEC);
		ServerPlayConnectionEvents.JOIN.register((handler, to, server) -> tell(handler.player));
		ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((p, from, to) -> tell(p));
		ServerPlayerEvents.AFTER_RESPAWN.register((old, p, alive) -> tell(p));
		// The game fills these tables on first use, and breaks if two threads do so at once. Ours build houses next to its own.
		for (var g : com.mojang.math.OctahedralGroup.values()) g.rotate(net.minecraft.core.Direction.UP);
	}

	private static void settings() {
		var file = FabricLoader.getInstance().getConfigDir().resolve("seedhorizon-server.properties");
		var p = new Properties();
		try {
			if (Files.exists(file)) try (var in = Files.newBufferedReader(file)) { p.load(in); }
			tells = !"false".equalsIgnoreCase(p.getProperty("tellSeed", "true").trim());
			trees = "true".equalsIgnoreCase(p.getProperty("fixedTrees", "false").trim());
			if (p.size() == 2) return;
			p.setProperty("tellSeed", "" + tells);
			p.setProperty("fixedTrees", "" + trees);
			try (var out = Files.newBufferedWriter(file)) { p.store(out, EXPLAIN); }
		} catch (IOException e) {
			LoggerFactory.getLogger("SeedHorizon").warn("Cannot read or write {}", file, e);
		}
	}

	/** Alone it is the player's own setting, on a server the server's. */
	public static boolean fixedTrees() { return CLIENT ? Config.INSTANCE.fixedTrees : trees; }

	private static void tell(ServerPlayer p) {
		var server = p.level().getServer();
		if (!server.isDedicatedServer() && server.isSingleplayerOwner(p.nameAndId()) || !tells) return;
		if (ServerPlayNetworking.canSend(p, Seed.TYPE)) ServerPlayNetworking.send(p, new Seed(p.level().getSeed()));
	}
}
