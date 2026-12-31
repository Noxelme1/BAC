package dev.seedhorizon;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

/**
 * Distant land in the recordings of Flashback. A recording holds only the chunks around the player and knows nothing of the world it
 * comes from. So this mod notes down which world that was, and shows the same distant land again when the recording is watched.
 * Nothing is kept from a recording: its chunks may be older than what is known by now.
 */
final class Replays {
	private Replays() {}

	private static final boolean HERE = FabricLoader.getInstance().isModLoaded("flashback");
	private static final String PLAYER = "com.moulberry.flashback.playback.ReplayServer";
	/** One line for each recording: its id and the folder of the world. */
	private static final Path LIST = FabricLoader.getInstance().getGameDir().resolve("seedhorizon").resolve("replays.txt");

	private static boolean broken;
	private static Field recorder, about;
	private static UUID noted;

	/** Whether this server only plays back what was recorded. */
	static boolean is(net.minecraft.server.MinecraftServer s) { return HERE && s != null && s.getClass().getName().equals(PLAYER); }

	static boolean watching() { return HERE && is(Minecraft.getInstance().getSingleplayerServer()); }

	/** The server of the player's own world, if there is one. */
	static IntegratedServer own() {
		var s = Minecraft.getInstance().getSingleplayerServer();
		return SeedHorizon.pretendRemote || is(s) ? null : s;
	}

	private static UUID id(Object meta) throws ReflectiveOperationException { return meta == null ? null : (UUID) meta.getClass().getField("replayIdentifier").get(meta); }

	private static void failed(Exception e) {
		if (!broken) SeedHorizon.LOG.warn("This version of Flashback is unknown, its recordings will not show the distant land of their world", e);
		broken = true;
	}

	/** Now and then: notes down what is being recorded. */
	static void look(Path world, Long seed) {
		if (!HERE || broken || watching()) return;
		try {
			if (recorder == null) recorder = Class.forName("com.moulberry.flashback.Flashback").getField("RECORDER");
			Object r = recorder.get(null);
			if (r == null) return;
			if (about == null) (about = r.getClass().getDeclaredField("metadata")).setAccessible(true);
			var id = id(about.get(r));
			if (id == null || id.equals(noted)) return;
			noted = id;
			Files.createDirectories(world);
			Files.writeString(LIST, id + " " + world.getFileName() + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			// For servers it is there already, if it is known.
			var seeds = world.resolve("seeds.txt");
			if (seed != null && !Files.exists(seeds)) Files.writeString(seeds, seed + "\n");
		} catch (ReflectiveOperationException | RuntimeException e) {
			failed(e);
		} catch (IOException e) {
			SeedHorizon.LOG.warn("Cannot note down which world is being recorded", e);
		}
	}

	/** The folder of the world that is being watched. */
	static Path folder() {
		var all = LIST.getParent();
		String name = "replay";
		try {
			var s = Minecraft.getInstance().getSingleplayerServer();
			var id = id(s.getClass().getMethod("getMetadata").invoke(s));
			name = "replay_" + id;
			if (Files.exists(LIST)) for (String line : Files.readAllLines(LIST)) {
				int space = line.indexOf(' ');
				if (space > 0 && line.substring(0, space).equals(String.valueOf(id))) name = line.substring(space + 1);
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			failed(e);
		} catch (IOException e) {
			SeedHorizon.LOG.warn("Cannot read which world was recorded", e);
		}
		return all.resolve(Explored.fileName(name));
	}

	/** While a video is being made every frame has to be complete, however long it takes. */
	private static volatile boolean flawless;

	/** Mods that make videos ask for that through an entry point they share. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	static void listen() {
		var asking = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
		Function<String, Consumer<Boolean>> tell = who -> on -> {
			if (on) asking.add(who);
			else asking.remove(who);
			flawless = !asking.isEmpty();
		};
		for (Consumer c : FabricLoader.getInstance().getEntrypoints("frex_flawless_frames", Consumer.class)) try {
			c.accept(tell);
		} catch (RuntimeException | LinkageError e) {
			SeedHorizon.LOG.warn("A mod that makes videos cannot be told about distant land", e);
		}
	}

	/** Render thread: goes on until everything in sight is there. */
	static void complete(LodManager lods, Runnable update) {
		if (!flawless) return;
		// Holes are worse than coarse land, but nothing may stop a video for good.
		for (long since = System.nanoTime(), s; (s = (System.nanoTime() - since) / 1_000_000_000L) < 120 && lods.missing > 0 || s < 20 && lods.busy(); update.run()) try {
			Thread.sleep(2);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return;
		}
	}
}
