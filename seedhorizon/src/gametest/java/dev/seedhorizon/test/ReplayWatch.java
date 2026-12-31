package dev.seedhorizon.test;

import dev.seedhorizon.SeedHorizon;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Watches the newest recording in an ordinary game, as the test environment puts a server of its own in place of Flashback's. With -Dlodtest.watch=true. */
public final class ReplayWatch implements ClientModInitializer {
	private int ticks, open = -1;

	@Override public void onInitializeClient() {
		if (Boolean.getBoolean("lodtest.watch")) ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			try {
				tick(mc);
			} catch (Exception e) {
				e.printStackTrace();
				mc.stop();
			}
		});
	}

	private static Object flashback(String name, Object... args) throws Exception {
		for (var m : Class.forName("com.moulberry.flashback.Flashback").getMethods()) if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(null, args);
		throw new AssertionError(name);
	}

	private void tick(Minecraft mc) throws Exception {
		if (mc.gui.overlay() != null) return;
		ticks++;
		if (ticks == 60) try (var all = Files.list((Path) flashback("getReplayFolder"))) {
			var file = all.filter(p -> p.toString().endsWith(".zip")).max(Comparator.comparingLong(p -> p.toFile().lastModified())).orElseThrow();
			mc.execute(() -> {
				try {
					flashback("openReplayWorld", file);
				} catch (Exception e) {
					e.printStackTrace();
				}
			});
		}
		if (ticks > 60 && mc.level != null && mc.player != null) open++;
		if (ticks > 2400) mc.stop();
		if (open < 0) return;
		var r = mc.getSingleplayerServer();
		if (open % 60 == 1) System.out.println("LODTEST watching " + r.getClass().getSimpleName() + ", chunks " + mc.level.getChunkSource().getLoadedChunksCount() + ", player " + mc.player.position() + ", screen " + mc.gui.screen() + ", seed known " + (dev.seedhorizon.ServerSeed.seed() != null) + ", " + dev.seedhorizon.ServerSeed.progress() + ", " + SeedHorizon.status());
		if (open == 40) r.getClass().getMethod("goToReplayTick", int.class).invoke(r, 60);
		if (open == 80) mc.player.snapTo(617, 150, 1100, 180, 10);
		if (open == 100) frames.accept(true);
		if (open >= 100 && open < 104) System.out.println("LODTEST exporting, frame " + open + " after " + (System.nanoTime() - last) / 1_000_000 + " ms, " + SeedHorizon.status());
		if (open == 110) frames.accept(false);
		if (open == 130) shot(mc, "lod-watch-a.png");
		double way = Math.clamp((open - 160) / 300.0, 0, 1);
		if (way > 0) mc.player.snapTo(617 + 458 * way, 150 + 302 * way, 1100 - 70 * way, 80, 30);
		if (open > 340 && open <= 520 && open % 20 == 0) shot(mc, "lod-watch-b" + open + ".png");
		if (open == 800) shot(mc, "lod-watch-c.png");
		if (open == 830) mc.stop();
		last = System.nanoTime();
	}

	private long last;
	private static java.util.function.Consumer<Boolean> frames;

	/** Asks for whole pictures, as mods do that write videos. */
	public static final class Video implements java.util.function.Consumer<java.util.function.Function<String, java.util.function.Consumer<Boolean>>> {
		@Override public void accept(java.util.function.Function<String, java.util.function.Consumer<Boolean>> give) { frames = give.apply("test"); }
	}

	private static void shot(Minecraft mc, String name) { Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1, c -> {}); }
}
