package dev.seedhorizon.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;

/** The same way through the same world with any mod for the distance. Knows nothing of ours, so it also runs without it. */
final class CompareTest {
	static void run(ClientGameTestContext ctx) {
		String mod = System.getProperty("lodtest.spots", "seedhorizon");
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(12);
			mc.options.simulationDistance().set(5);
			mc.options.enableVsync().set(false);
			mc.options.framerateLimit().set(Integer.getInteger("lodtest.cap", 260));
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			mc.options.cloudStatus().set(net.minecraft.client.CloudStatus.OFF);
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		if (Boolean.getBoolean("lodtest.full")) ctx.getInput().resizeWindow(2560, 1440);
		ctx.waitTicks(20);
		if ("quit".equals(System.getProperty("lodtest.part"))) {
			// Only whether a set of mods ends without a crash.
			try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).create()) {
				ctx.waitTicks(300);
				System.out.println("LODTEST cmp in the world");
			}
			return;
		}
		if ("menu".equals(System.getProperty("lodtest.part"))) menu(ctx, mod);
		else fly(ctx, mod);
	}

	private static long start;

	private static void go(net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext sp, String to) {
		sp.getServer().runCommand("tp @a " + to);
		start = System.nanoTime();
	}

	/** Pictures at the given tenths of seconds after going somewhere. */
	private static void shots(ClientGameTestContext ctx, String name, int... tenths) {
		for (int t : tenths) {
			while (System.nanoTime() - start < t * 100_000_000L) ctx.waitTick();
			// The frame rate before the picture, which costs time itself. As large as the window, or all of it would be chosen anew.
			var now = ctx.computeOnClient(mc -> new int[]{mc.getFps(), mc.getWindow().getWidth(), mc.getWindow().getHeight()});
			ctx.takeScreenshot(net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions.of("lod-cmp-%s-%04d".formatted(name, t)).withSize(now[1], now[2]));
			System.out.println("LODTEST cmp " + name + " after " + t / 10f + " s: " + now[0] + " fps at " + now[1] + "x" + now[2] + (System.getProperty("lodtest.spots").equals("seedhorizon") ? ", " + ctx.computeOnClient(mc -> Ours.state()) : ""));
		}
	}

	private static void fly(ClientGameTestContext ctx, String mod) {
		boolean late = "late".equals(System.getProperty("lodtest.part")), stats = late || "jumps".equals(System.getProperty("lodtest.part")) || "stats".equals(System.getProperty("lodtest.part"));
		if (mod.equals("seedhorizon")) ctx.runOnClient(mc -> {
			Mine.use(mc);
			// The other one has it off, and it would hide what lies far away.
			Ours.flat();
		});
		else if (!mod.equals("none")) ctx.runOnClient(mc -> OtherPage.set(mod, "SGVK Debug Overlay", stats));
		try (var sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(ModsTest::world).create()) {
			start = System.nanoTime();
			for (String c : new String[]{"gamemode spectator @a", "gamerule advance_time false", "gamerule advance_weather false", "time set 3000"}) sp.getServer().runCommand(c);
			if ("speed".equals(System.getProperty("lodtest.part"))) {
				ctx.getInput().resizeWindow(1920, 1080);
				String[] to = {"2500 160 -2200 30 8", "2500 250 -2200 30 12", "2500 320 -2200 120 12", "2500 250 -2200 30 -80"};
				for (int i = 0; i < to.length; i++) {
					go(sp, to[i]);
					shots(ctx, "speed" + i, i == 0 ? new int[]{400, 420, 440} : new int[]{200, 220, 240});
				}
				return;
			}
			if ("where".equals(System.getProperty("lodtest.part"))) {
				ctx.getInput().resizeWindow(1920, 1080);
				go(sp, "2500 250 -2200 30 12");
				shots(ctx, "full", 300, 320, 340);
				ctx.getInput().resizeWindow(480, 270);
				start = System.nanoTime();
				shots(ctx, "small", 150, 170, 190);
				ctx.getInput().resizeWindow(1920, 1080);
				for (float px : new float[]{12, 24}) {
					ctx.runOnClient(mc -> Ours.pixels(px));
					start = System.nanoTime();
					shots(ctx, "px" + (int) px, 150, 170, 190);
				}
				ctx.runOnClient(mc -> Ours.off());
				start = System.nanoTime();
				shots(ctx, "off", 100, 120, 140);
				return;
			}
			if ("seen".equals(System.getProperty("lodtest.part"))) {
				// Land nobody knows the seed of: only where the player has been.
				for (int x = 0; x <= 900; x += 100) {
					go(sp, x + " 140 0 90 15");
					ctx.waitTicks(80);
				}
				shots(ctx, "seen", 100);
				return;
			}
			if (!stats && Integer.getInteger("lodtest.wait", 0) == 0) {
				shots(ctx, "enter", 5, 10, 20, 30, 50, 80, 120, 200, 300);
				go(sp, "30000 220 30000 30 12");
				shots(ctx, "jump", 5, 10, 20, 30, 50, 80, 120, 200, 300);
			}
			if ("jumps".equals(System.getProperty("lodtest.part"))) {
				shots(ctx, "enter", 20, 50, 100, 200, 400);
				String[] to = {"30000 220 30000 30 12", "-60000 220 45000 30 12"};
				for (int i = 0; i < to.length; i++) {
					go(sp, to[i]);
					shots(ctx, "still" + i, 20, 50, 100, 200);
					// Somebody who flies on and looks around, not a camera on a tripod.
					start = System.nanoTime();
					for (int k = 0; k < 100; k++) {
						sp.getServer().runCommand("execute as @a at @s run tp @s ~1.5 ~ ~1.5 ~0.3 ~");
						ctx.waitTicks(2);
					}
					shots(ctx, "moved" + i, 100, 200, 300);
				}
				return;
			}
			if (late) {
				// Its work on the card first has to be prepared, which takes longer than any of the other tests.
				shots(ctx, "wait", 300, 900, 1500, 2100, 2700, 3300);
				go(sp, "30000 220 30000 30 12");
				shots(ctx, "late", 20, 50, 80, 120, 200, 300);
				return;
			}
			String[] places = {"2500 160 -2200 30 8", "2500 320 -2200 120 12", "2500 1000 -2200 210 25", "2500 10000 -2200 0 60"};
			for (int i = Integer.getInteger("lodtest.wait", 0); i < places.length; i++) {
				go(sp, places[i]);
				shots(ctx, "height" + i, 200);
				if (stats || i == 1 || i == 2) continue;
				// Zoomify: hold C, scroll for more.
				ctx.getInput().holdKey(com.mojang.blaze3d.platform.InputConstants.KEY_C);
				start = System.nanoTime();
				shots(ctx, "zoom" + i + "a", 15, 60);
				for (int k = 0; k < 10; k++) {
					ctx.getInput().scroll(1);
					ctx.waitTicks(2);
				}
				start = System.nanoTime();
				shots(ctx, "zoom" + i + "b", 10, 30, 100, 200);
				ctx.getInput().releaseKey(com.mojang.blaze3d.platform.InputConstants.KEY_C);
				ctx.waitTicks(40);
			}
		}
	}

	private static void menu(ClientGameTestContext ctx, String mod) {
		ctx.runOnClient(mc -> OtherPage.values(mod));
		ctx.setScreen(() -> new OptionsScreen(new TitleScreen(), net.minecraft.client.Minecraft.getInstance().options));
		ctx.waitTicks(5);
		ctx.clickScreenButton("options.video");
		ctx.waitTicks(10);
		int n = ctx.computeOnClient(mc -> OtherPage.pages(mod));
		for (int i = 0; i < n; i++) {
			int page = i;
			ctx.runOnClient(mc -> OtherPage.show(mc.gui.screen(), mod, page));
			ctx.waitTicks(5);
			ctx.takeScreenshot("lod-cmp-menu-" + i);
			for (int k = 0; k < Integer.getInteger("lodtest.wait", 0); k++) {
				int h = 60 + k * 36;
				ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> mc.getWindow().getScreenWidth() * .5), h);
				ctx.waitTicks(4);
				ctx.takeScreenshot("lod-cmp-menu-" + i + "-" + k);
			}
		}
		ctx.setScreen(TitleScreen::new);
	}

	/** Apart, as the class only loads together with the mod. */
	private static final class Ours {
		static void pixels(float px) { dev.seedhorizon.Config.INSTANCE.pixels = px; }

		static void off() { dev.seedhorizon.Config.INSTANCE.enabled = false; }

		static void flat() {
			dev.seedhorizon.Config.INSTANCE.visitedOnly = "seen".equals(System.getProperty("lodtest.part"));
			dev.seedhorizon.Config.INSTANCE.curvature = dev.seedhorizon.Config.Curvature.OFF; }

		static String state() { return dev.seedhorizon.LodRenderer.drawn + " tiles drawn, " + dev.seedhorizon.LodRenderer.quads + " quads, " + (dev.seedhorizon.SeedHorizon.lods() == null ? "" : dev.seedhorizon.SeedHorizon.lods().waiting()); }
	}
}
