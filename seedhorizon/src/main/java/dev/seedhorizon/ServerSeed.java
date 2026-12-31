package dev.seedhorizon;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Finds out the seed of a server's world. SeedCrackerX narrows it down by the structures the player comes across.
 * Whatever it suggests, only a seed whose biomes agree with those of the server is used, so a wrong one never shows a wrong world.
 */
public final class ServerSeed {
	private static final int ENOUGH = 24, MOST = 400;
	private static final long LOW = (1L << 48) - 1;

	private record Sample(int x, int y, int z, String biome) {}

	/** Of the world the player is in. */
	private static final Map<Long, Sample> samples = new LinkedHashMap<>();
	/** Seeds to check, the ones that worked on this server before included. */
	private static final Set<Long> suggested = new LinkedHashSet<>();
	/** With these biomes the seeds already failed; more of them would not change that. */
	private static final Set<Long> refuted = new java.util.HashSet<>();
	private static ClientLevel level;
	private static Path file;
	private static volatile boolean busy;
	private static volatile int generation;
	private static int tried;
	/** The seed in use. Every change of world checks it again, as servers may move players between different ones. */
	private static Long seed, told;

	private ServerSeed() {}

	public static Long seed() { return seed; }
	/** The same, but still there in dimensions where it cannot be checked. */
	private static Long lasting;
	static Long lasting() {
		if (seed != null) lasting = seed;
		return lasting;
	}

	/** Called when the player leaves the server. */
	static void leave() {
		told = null;
		given = null;
		suggested.clear();
		enter(null, null);
		lasting = null;
		Rules.fits(null);
	}

	static void enter(ClientLevel l, Path dir) {
		generation++;
		seed = null;
		typed = null;
		level = l;
		file = dir == null ? null : dir.resolve("seeds.txt");
		samples.clear();
		refuted.clear();
		tried = 0;
		if (l == null) return;
		Rules.prepare();
		try {
			if (Files.exists(file)) for (String s : Files.readAllLines(file)) {
				var known = com.google.common.primitives.Longs.tryParse(s.trim());
				if (known != null) suggested.add(known);
			}
		} catch (java.io.IOException e) {
			SeedHorizon.LOG.warn("Cannot read the seeds of this server: {}", e.getClass().getSimpleName());
		}
	}

	/** Typed in by the player, who gets an answer in any case. */
	static void type(long s) {
		if (given != null) {
			say("secret");
			return;
		}
		if (level == null) {
			say("not_here");
			return;
		}
		if (seed != null && seed == s) {
			say("found", Long.toString(s));
			return;
		}
		typed = s;
		lasting = null;
		told = null;
		seed = null;
		refuted.remove(s);
		suggested.add(s);
		say("checking", Long.toString(s));
	}

	private static Long typed;

	/** From the server itself. It is for the mod alone: never shown, logged or saved, and no guess of the player is confirmed. */
	static void given(long s) {
		if (given != null && given == s) return;
		given = s;
		seed = null;
		typed = null;
		refuted.remove(s);
	}
	private static Long given;
	static boolean secret() { return given != null; }

	/** From SeedCrackerX. May come from any thread. */
	public static void suggest(long s) { Minecraft.getInstance().execute(() -> suggested.add(s)); }

	/** Lower 48 bits only; for tests. */
	public static void suggestLow(Long s) { extra = s == null ? Set.of() : Set.of(s); }
	private static Set<Long> extra = Set.of();

	/** Since 26.4 servers send the biome of every block, with the borders already blurred. */
	private static Holder<Biome> received(LevelChunk c, int x, int y, int z) { return c.getBiome(x, y, z); }

	private interface Biomes { Holder<Biome> getBiome(int x, int y, int z); }

	private static Biomes generated(Rules world) {
		var source = world.gen().getBiomeSource().createUncachedResolver(world.random());
		return new BiomeManager(source, BiomeManager.obfuscateSeed(world.seed()))::getBiome;
	}

	/** For tests. */
	public static int disagreeing(long seed) { return disagreeing(seed, Rules.server()); }

	public static int disagreeing(long seed, net.minecraft.core.RegistryAccess registries) {
		var source = generated(Rules.of(registries, level, seed));
		int n = 0;
		for (var s : samples.values()) {
			String b = source.getBiome(s.x, s.y, s.z).unwrapKey().orElseThrow().identifier().toString();
			if (!b.equals(s.biome) && n++ < 12) SeedHorizon.LOG.info("Biome at {} {} {} is {}, expected {}", s.x, s.y, s.z, s.biome, b);
		}
		return n;
	}

	public static String progress() { return samples.size() + " biome samples of " + samples.values().stream().map(Sample::biome).distinct().count() + " kinds, " + (busy ? "checking" : "idle"); }

	/** Whether SeedCrackerX has anything to do: not while a seed is still being checked. */
	static boolean wanted() { return seed == null && given == null && refuted.containsAll(suggested); }

	private static long kinds() { return samples.values().stream().map(Sample::biome).distinct().count(); }

	static void chunk(LevelChunk c) {
		if (level == null || samples.size() >= MOST) return;
		int y = c.getHeight(Heightmap.Types.WORLD_SURFACE, 8, 8);
		if (y <= level.getMinY()) y = 64;
		int x = c.getPos().getMinBlockX() + 8, z = c.getPos().getMinBlockZ() + 8;
		var biome = received(c, x, y, z).unwrapKey().orElse(null);
		if (biome != null) samples.put(c.getPos().pack(), new Sample(x, y, z, biome.identifier().toString()));
	}

	/** Every tick on a server; returns true when the seed has just been found. structureSeeds: lower 48 bits that fit the structures. */
	static boolean tick(Collection<Long> structureSeeds) {
		if (!extra.isEmpty()) structureSeeds = extra;
		var found = result.getAndSet(null);
		if (found != null && found.generation == generation) {
			if (found.seed != null) {
				seed = found.seed;
				Rules.fits(found.registries);
				if (!secret()) remember();
				if (!seed.equals(told)) if (secret()) say("secret"); else say("found", Long.toString(seed));
				told = seed;
				if (typed != null && !typed.equals(seed)) say("wrong", Long.toString(typed));
				typed = null;
				return true;
			}
			refuted.addAll(found.wrong);
			// A world that was not made from its seed, such as a lobby.
			if (given != null && found.wrong.contains(given)) given = null;
			if (typed != null && found.wrong.contains(typed)) {
				say("wrong", Long.toString(typed));
				typed = null;
			}
			if (!found.wrong.isEmpty()) SeedHorizon.LOG.info("{} seeds do not fit the biomes of this server", found.wrong.size());
		}
		if (level == null || busy || !Rules.prepared() || samples.size() < ENOUGH) return false;
		// Where everything is one biome, many seeds would do.
		if (given == null && kinds() < 3 && samples.size() < 200) return false;
		if (seed != null) return false;
		var check = new ArrayList<Long>();
		if (given != null) check.add(given);
		else for (long s : suggested) if (!refuted.contains(s)) check.add(s);
		boolean whole = !check.isEmpty();
		if (!whole) {
			// The upper 16 bits need a varied view to tell them apart, and many starting points would take forever.
			if (structureSeeds.isEmpty() || structureSeeds.size() > 64 || kinds() < 3 || samples.size() < tried * 2) return false;
			tried = samples.size();
			check.addAll(structureSeeds);
			say("searching");
		}
		busy = true;
		var here = level;
		var at = List.copyOf(samples.values());
		int g = generation;
		Thread.ofPlatform().daemon().name("SeedHorizon seed check").start(() -> {
			try {
				Long s = null;
				net.minecraft.core.RegistryAccess of = null;
				for (var registries : Rules.choices(here)) {
					var rules = Rules.of(registries, here, 0);
					if (rules == null) continue;
					s = whole ? first(check, rules, at, g) : complete(check, rules, at, g);
					of = registries;
					if (s != null) break;
				}
				result.set(new Result(g, s, s == null && whole ? check : List.of(), of));
			} catch (RuntimeException e) {
				SeedHorizon.LOG.warn("Cannot check seeds", e);
				result.set(new Result(g, null, whole ? check : List.of(), null));
			} finally {
				busy = false;
			}
		});
		return false;
	}

	private record Result(int generation, Long seed, List<Long> wrong, net.minecraft.core.RegistryAccess registries) {}
	private static final AtomicReference<Result> result = new AtomicReference<>();

	/** Tries all full seeds for these lower halves. */
	private static Long complete(List<Long> structureSeeds, Rules rules, List<Sample> at, int g) {
		var likely = new ArrayList<Long>();
		for (long s : structureSeeds) likely.addAll(likely(s));
		Long hit = first(likely, rules, at, g);
		if (hit != null) return hit;
		for (long s : structureSeeds) {
			hit = first(IntStream.range(0, 1 << 16).mapToObj(i -> (long) i << 48 | s & LOW).toList(), rules, at, g);
			if (hit != null) return hit;
		}
		return null;
	}

	/** Random seeds come from a generator that reaches only few of them, and small numbers and words leave the top empty. */
	static List<Long> likely(long structureSeed) {
		var out = new ArrayList<Long>();
		out.add(structureSeed & LOW);
		out.add(structureSeed | ~LOW);
		int lo = (int) structureSeed;
		for (int r = 0; r < 1 << 16; r++) {
			long before = ((lo & 0xFFFFFFFFL) << 16 | r) - 0xB & LOW;
			long s = ((long) (int) (before * 0xDFE05BCB1365L >> 16 & 0xFFFFFFFFL) << 32) + lo;
			if (((s ^ structureSeed) & LOW) == 0) out.add(s);
		}
		return out;
	}

	private static Long first(List<Long> seeds, Rules rules, List<Sample> at, int g) {
		// Rare biomes refute a wrong seed soonest.
		var count = new HashMap<String, Integer>();
		for (var s : at) count.merge(s.biome, 1, Integer::sum);
		var order = at.stream().sorted(Comparator.comparingInt(s -> count.get(s.biome))).toList();
		var next = new AtomicInteger();
		var found = new AtomicReference<Long>();
		var threads = IntStream.range(0, Math.min(seeds.size(), Config.INSTANCE.workers())).mapToObj(i -> Thread.ofPlatform().daemon().priority(Thread.MIN_PRIORITY).name("SeedHorizon seed check " + i).start(() -> {
			for (int n; found.get() == null && g == generation && (n = next.getAndIncrement()) < seeds.size();) if (agrees(seeds.get(n), rules, order)) found.set(seeds.get(n));
		})).toList();
		try {
			for (var t : threads) t.join();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		return found.get();
	}

	/** A few spots may differ, as players and plugins can change biomes. */
	private static boolean agrees(long seed, Rules rules, List<Sample> at) {
		var world = rules.with(seed);
		var source = generated(world);
		int wrong = 0, allowed = at.size() / 20;
		for (var s : at) if (!source.getBiome(s.x, s.y, s.z).unwrapKey().orElseThrow().identifier().toString().equals(s.biome) && ++wrong > allowed) return false;
		return true;
	}

	private static void remember() {
		try {
			var known = new LinkedHashSet<String>();
			if (Files.exists(file)) known.addAll(Files.readAllLines(file));
			if (!known.add(Long.toString(seed))) return;
			Files.createDirectories(file.getParent());
			Files.write(file, known);
		} catch (java.io.IOException e) {
			SeedHorizon.LOG.warn("Cannot save the seeds of this server: {}", e.getClass().getSimpleName());
		}
	}

	/** Logs are often shown to others to get help. What a server keeps secret does not belong there, no matter who found it out. */
	public static String withoutSeeds(String log) {
		if (level == null && lasting == null && given == null && suggested.isEmpty()) return log;
		return NUMBER.matcher(log).replaceAll(m -> {
			var n = com.google.common.primitives.Longs.tryParse(m.group());
			// Hardly anything else in a chat has that many digits. Short ones are only known here.
			return m.end() - m.start() >= 12 || n != null && (n.equals(seed) || n.equals(given) || n.equals(typed) || suggested.contains(n) || refuted.contains(n)) ? "<seed>" : m.group();
		});
	}
	private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("(?<![\\d.])-?\\d+(?![\\d.]\\d)");

	static void say(String key, Object... args) {
		var p = Minecraft.getInstance().player;
		// Not in the middle of a video.
		if (p != null && !Replays.watching()) p.sendSystemMessage(Component.translatable("seedhorizon.seed." + key, args));
	}
}
