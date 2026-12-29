package dev.seedhorizon;

import java.util.TreeMap;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.dimension.LevelStem;

/** For a seed on a server: compares the biomes put together without a world with those of the world itself. */
public final class Guess {
	private static final int N = 64, GAP = 150;
	private static volatile String[] guessed;
	private static boolean started;

	private static void say(String s) { System.out.println("PROBE " + s); }

	public static boolean ready() {
		if (!started) {
			started = true;
			var t = new Thread(() -> {
				String[] out = {};
				try {
					var registries = Rules.usual().join();
					long seed = Long.getLong("probe.seed", 123);
					var rules = Rules.ordinary(registries, seed);
					var stem = net.minecraft.world.level.levelgen.presets.WorldPresets.createNormalWorldDimensions(registries).get(LevelStem.OVERWORLD).orElseThrow();
					Rules.mix(registries, LevelStem.OVERWORLD, seed);
					Rules.blend(registries, stem, LevelStem.OVERWORLD, seed);
					rules = new Rules(seed, registries, stem.generator(), rules.random(), stem.type().value(), null);
					var land = new SeedTerrain(rules);
					say("guess kind " + land.kind());
					missing(stem.generator(), registries);
					steps = steps(stem.generator());
					for (int step : new int[]{1, 16}) {
						int bad = 0;
						long t0 = System.nanoTime();
						for (int i = 0; i < 12; i++) try {
							int size = TileData.N * step;
							land.tile((i % 6 * 3000 / size) * size, (i / 6 * 3000 / size) * size, step, step == 1);
						} catch (Throwable e) {
							if (bad++ == 0) e.printStackTrace();
						}
						say("guess tiles of step " + step + ": " + bad + " of 12 failed, " + (System.nanoTime() - t0) / 12000000 + " ms each");
					}
					out = all(rules.random().biomes(stem.generator().getBiomeSource()));
				} catch (Throwable e) {
					say("guess failed: " + e);
					e.printStackTrace();
				}
				Rules.unmix();
				guessed = out;
			});
			t.setDaemon(true);
			t.start();
		}
		return guessed != null;
	}

	private static java.util.List<java.util.List<String>> steps = java.util.List.of();

	private static java.util.List<java.util.List<String>> steps(net.minecraft.world.level.chunk.ChunkGenerator gen) {
		var names = new java.util.IdentityHashMap<Object, String>();
		for (var b : gen.getBiomeSource().possibleBiomes()) for (var l : gen.getBiomeGenerationSettings(b).features()) for (var f : l) names.put(f.value(), f.unwrapKey().map(x -> x.identifier().toString()).orElse("inline"));
		return gen.featuresPerStep.get().stream().map(s -> s.features().stream().map(f -> String.valueOf(names.get(f))).toList()).toList();
	}

	private static void missing(net.minecraft.world.level.chunk.ChunkGenerator gen, net.minecraft.core.RegistryAccess r) {
		var steps = gen.featuresPerStep.get();
		var possible = gen.getBiomeSource().possibleBiomes();
		var where = new TreeMap<String, Integer>();
		int biomes = 0;
		for (var b : possible) {
			var lists = gen.getBiomeGenerationSettings(b).features();
			boolean any = false;
			for (int k = 0; k < Math.min(lists.size(), steps.size()); k++) for (var f : lists.get(k)) if (steps.get(k).indexMapping().applyAsInt(f.value()) < 0) {
				any = true;
				where.merge(k + " " + f.unwrapKey().map(x -> x.identifier().toString()).orElse("inline") + (steps.stream().anyMatch(q -> q.indexMapping().applyAsInt(f.value()) >= 0) ? " (other step)" : ""), 1, Integer::sum);
			}
			if (any) biomes++;
		}
		say("guess missing in " + biomes + " of " + possible.size() + " biomes, " + where.size() + " features, steps " + steps.size() + ": " + where);
	}

	private static String[] all(BiomeManager.NoiseBiomeSource s) {
		var out = new String[N * N];
		for (int i = 0; i < N * N; i++) out[i] = name(s.getNoiseBiome((i % N - N / 2) * GAP / 4, 17, (i / N - N / 2) * GAP / 4));
		return out;
	}

	private static String name(Holder<Biome> b) { return b.unwrapKey().orElseThrow().identifier().toString(); }

	public static void compare(ServerLevel l) {
		var gen = l.getChunkSource().getGenerator();
		var climate = l.getChunkSource().randomState().sampler();
		var real = all((x, y, z) -> gen.getBiomeSource().getNoiseBiome(x, y, z, climate));
		var order = steps(gen);
		for (int i = 0; i < Math.max(order.size(), steps.size()); i++) {
			var a = i < order.size() ? order.get(i) : java.util.List.<String>of();
			var b = i < steps.size() ? steps.get(i) : java.util.List.<String>of();
			int at = 0;
			while (at < Math.min(a.size(), b.size()) && a.get(at).equals(b.get(at))) at++;
			var more = new java.util.TreeSet<>(a);
			more.removeAll(b);
			var less = new java.util.TreeSet<>(b);
			less.removeAll(a);
			say("guess step " + i + ": world " + a.size() + ", here " + b.size() + ", same up to " + at + ", only world " + more.size() + " " + more.stream().limit(5).toList() + ", only here " + less.size() + " " + less.stream().limit(5).toList());
		}
		int wrong = 0;
		var kinds = new TreeMap<String, Integer>();
		var off = new TreeMap<String, Integer>();
		for (int i = 0; i < real.length; i++) {
			kinds.merge(real[i], 1, Integer::sum);
			if (guessed.length == 0 || !real[i].equals(guessed[i])) {
				wrong++;
				if (guessed.length > 0) off.merge(real[i] + " <- " + guessed[i], 1, Integer::sum);
			}
		}
		say("guess: " + wrong + " of " + real.length + " biomes differ, " + kinds.size() + " kinds");
		say("guess real " + kinds);
		say("guess off " + off);
	}
}
