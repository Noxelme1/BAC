package dev.seedhorizon.test;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;

/** Finds frames and server ticks that take too long, and what they were busy with. Waiting for the test itself does not count. */
final class Hitch {
	private static final long SLOW_FRAME = 20_000_000, SLOW_TICK = 50_000_000;

	private static final class Side {
		final String name;
		final long slow;
		Thread thread;
		volatile long since;
		long idle, longest, sum;
		int n, over;
		Map<String, Integer> now = new HashMap<>();
		final java.util.List<Object[]> slowOnes = new java.util.ArrayList<>();
		final Map<String, Integer> stuck = new HashMap<>();

		Side(String name, long slow) {
			this.name = name;
			this.slow = slow;
		}

		synchronized void end() {
			if (since == 0) return;
			long t = System.nanoTime() - since - idle;
			n++;
			sum += t;
			longest = Math.max(longest, t);
			if (t > slow) {
				over++;
				if (name.equals("frames") && (slowOnes.size() < 40 || t > 200_000_000)) slowOnes.add(new Object[]{since, t, busy()});
				now.forEach((k, v) -> stuck.merge(k, v, Integer::sum));
			}
			since = 0;
		}

		/** What the samples of this frame have in common, from the outside in. */
		private String busy() {
			var counts = new HashMap<String, Integer>();
			int all = now.values().stream().mapToInt(i -> i).sum();
			now.forEach((k, v) -> {
				var seen = new java.util.HashSet<String>();
				for (String f : k.split(" < ")) if (seen.add(f = f.replaceAll(":-?[0-9]+$", ""))) counts.merge(f, v, Integer::sum);
			});
			return all + " samples: " + counts.entrySet().stream().filter(e -> e.getValue() > all * .12 && !e.getKey().matches("(Minecraft|GameRenderer|Main|Knot|KnotClient|ThreadingImpl|MinecraftGameProvider|LevelExtractor)[.].*")).sorted((a, b) -> b.getValue() - a.getValue()).limit(all > 300 ? 90 : 18).map(e -> e.getKey() + " " + e.getValue()).collect(java.util.stream.Collectors.joining(", "));
		}

		synchronized void begin() {
			thread = Thread.currentThread();
			idle = 0;
			now = new HashMap<>();
			since = System.nanoTime();
		}

		/** Another thread, every few milliseconds. */
		void look(long passed) {
			var t = thread;
			if (t == null || since == 0) return;
			var trace = t.getStackTrace();
			var s = new StringBuilder();
			boolean waits = false;
			int k = 0;
			for (var f : trace) {
				if (f.getClassName().contains("ThreadingImpl") || f.getMethodName().contains("limitDisplayFPS") || f.getClassName().contains("FramerateLimit")) waits = true;
				if (k < 400 && !f.getClassName().startsWith("java.") && !f.getClassName().startsWith("jdk.")) {
					s.append(f.getClassName().replaceAll(".*[.]", "")).append('.').append(f.getMethodName().replaceAll("[$].*[$]", "~")).append(':').append(f.getLineNumber()).append(" < ");
					k++;
				}
			}
			synchronized (this) {
				if (waits) idle += passed;
				else now.merge(s.toString(), 1, Integer::sum);
			}
		}

		synchronized void report(String phase) {
			System.out.printf("LODTEST hitch %s %s: longest %.1f ms, %d of %d over %d ms, mean %.2f ms%n", phase, name, longest / 1e6, over, n, slow / 1_000_000, sum / 1e6 / Math.max(1, n));
			stuck.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(4).forEach(e -> System.out.println("LODTEST stuck " + phase + " " + name + " " + e.getValue() + "x " + e.getKey()));
			if (name.equals("frames")) {
				var s = new StringBuilder();
				for (var o : slowOnes) if ((long) o[1] > 25_000_000) s.append(String.format(java.util.Locale.ROOT, "%n   %+.0f ms: %.0f ms %s", ((long) o[0] - zero) / 1e6, (long) o[1] / 1e6, ((String) o[2]).substring(0, Math.min(5200, ((String) o[2]).length()))));
				System.out.println("LODTEST slow " + phase + s);
				slowOnes.clear();
			}
			longest = sum = 0;
			n = over = 0;
			stuck.clear();
		}
	}

	private static final Side FRAME = new Side("frames", SLOW_FRAME), TICK = new Side("server", SLOW_TICK);

	static void init() {
		LevelExtractionEvents.END_EXTRACTION.register(c -> {
			FRAME.end();
			FRAME.begin();
		});
		ServerTickEvents.START_SERVER_TICK.register(s -> TICK.begin());
		ServerTickEvents.END_SERVER_TICK.register(s -> TICK.end());
		var t = new Thread(() -> {
			long last = System.nanoTime();
			while (true) {
				try {
					Thread.sleep(3);
				} catch (InterruptedException e) {
					return;
				}
				long now = System.nanoTime();
				FRAME.look(now - last);
				TICK.look(now - last);
				last = now;
			}
		}, "hitch");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY);
		t.start();
	}

	/** What times are counted from: the change of dimension. */
	static volatile long zero = System.nanoTime();

	static void report(String phase) {
		FRAME.report(phase);
		TICK.report(phase);
	}
}
