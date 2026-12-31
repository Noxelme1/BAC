package dev.seedhorizon.test;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;

/** Runs LodTest, or with -Plodtest.only=swap a stress test of the window that also works without the mod (-Pbare). */
public class Start implements FabricClientGameTest {
	@Override public void runTest(ClientGameTestContext ctx) {
		// Only the menu, without anything of the mod, so that it also works when that is left out.
		if ("title".equals(System.getProperty("lodtest.only"))) {
			ctx.waitTicks(160);
			System.out.println("LODTEST title reached");
			return;
		}
		// A world and some jumps in it, also without anything of the mod.
		if ("land".equals(System.getProperty("lodtest.only"))) {
			for (int w = 0; w < 2; w++) try (var sp = ctx.worldBuilder().create()) {
				for (int i = 0; i < 6; i++) {
					sp.getServer().runCommand("tp @a " + i * 700 + " 150 " + i * 500);
					ctx.waitTicks(60);
				}
				sp.getServer().runCommand("execute in the_end run tp @a 1600 120 1600");
				ctx.waitTicks(60);
			}
			System.out.println("LODTEST land finished, mod loaded: " + FabricLoader.getInstance().isModLoaded("seedhorizon"));
			return;
		}
		if ("high".equals(System.getProperty("lodtest.only"))) {
			HighTest.run(ctx);
			return;
		}
		if ("gen".equals(System.getProperty("lodtest.only"))) {
			GenTest.run(ctx);
			return;
		}
		if ("px".equals(System.getProperty("lodtest.only"))) {
			PxTest.run(ctx);
			return;
		}
		if ("up".equals(System.getProperty("lodtest.only"))) {
			UpTest.run(ctx);
			return;
		}
		if ("dark".equals(System.getProperty("lodtest.only"))) {
			DarkTest.run(ctx);
			return;
		}
		if ("chorus".equals(System.getProperty("lodtest.only"))) {
			ChorusTest.run(ctx);
			return;
		}
		if ("endzoom".equals(System.getProperty("lodtest.only"))) {
			EndTest.run(ctx);
			return;
		}
		if ("deep".equals(System.getProperty("lodtest.only"))) {
			DeepTest.run(ctx);
			return;
		}
		if ("treecost".equals(System.getProperty("lodtest.only"))) {
			TreeCost.run(ctx);
			return;
		}
		if ("edge".equals(System.getProperty("lodtest.only"))) {
			EdgeTest.run(ctx);
			return;
		}
		if ("audit".equals(System.getProperty("lodtest.only"))) {
			// Applies every hook at once, instead of finding a wrong one by chance.
			org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit();
			System.out.println("LODTEST audit done");
			return;
		}
		if ("eye".equals(System.getProperty("lodtest.only"))) {
			EyeTest.run(ctx);
			return;
		}
		if ("mix".equals(System.getProperty("lodtest.only"))) {
			MixTest.run(ctx);
			return;
		}
		if ("grow".equals(System.getProperty("lodtest.only"))) {
			GrowTest.run(ctx);
			return;
		}
		if ("look".equals(System.getProperty("lodtest.only"))) {
			LookTest.run(ctx);
			return;
		}
		if ("far".equals(System.getProperty("lodtest.only"))) {
			FarTest.run(ctx);
			return;
		}
		if ("sharp".equals(System.getProperty("lodtest.only"))) {
			SharpTest.run(ctx);
			return;
		}
		if ("zoom".equals(System.getProperty("lodtest.only"))) {
			ZoomTest.run(ctx);
			return;
		}
		if ("enter".equals(System.getProperty("lodtest.only"))) {
			EnterTest.run(ctx);
			return;
		}
		if ("compare".equals(System.getProperty("lodtest.only"))) {
			CompareTest.run(ctx);
			return;
		}
		if ("mods".equals(System.getProperty("lodtest.only"))) {
			ModsTest.run(ctx);
			return;
		}
		if ("terrain".equals(System.getProperty("lodtest.only"))) {
			TerrainTest.run(ctx);
			return;
		}
		if ("fade".equals(System.getProperty("lodtest.only"))) {
			FadeTest.run(ctx);
			return;
		}
		if ("smooth".equals(System.getProperty("lodtest.only"))) {
			SmoothTest.run(ctx);
			return;
		}
		if ("temporal".equals(System.getProperty("lodtest.only"))) {
			TemporalTest.run(ctx);
			return;
		}
		if ("levels".equals(System.getProperty("lodtest.only"))) {
			LevelsTest.run(ctx);
			return;
		}
		if ("bench".equals(System.getProperty("lodtest.only"))) {
			try {
				BenchTest.run(ctx);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			return;
		}
		if ("replay".equals(System.getProperty("lodtest.only"))) {
			ReplayTest.run(ctx);
			return;
		}
		if (System.getProperty("lodtest.only", "").startsWith("foreign")) {
			ForeignTest.run(ctx);
			return;
		}
		if ("builds".equals(System.getProperty("lodtest.only"))) {
			BuildTest.run(ctx);
			return;
		}
		if ("portal-server".equals(System.getProperty("lodtest.only"))) {
			PortalTest.remote(ctx);
			System.out.println("LODTEST checks passed");
			return;
		}
		if ("leak".equals(System.getProperty("lodtest.only"))) {
			LeakTest.run(ctx);
			System.out.println("LODTEST checks passed");
			return;
		}
		if ("digest".equals(System.getProperty("lodtest.only"))) {
			try {
				DigestTest.run(ctx);
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
			System.out.println("LODTEST checks passed");
			return;
		}
		if ("endsame".equals(System.getProperty("lodtest.only"))) {
			EndSameTest.run(ctx);
			return;
		}
		if ("veil".equals(System.getProperty("lodtest.only"))) {
			VeilTest.run(ctx);
			return;
		}
		if ("speed".equals(System.getProperty("lodtest.only"))) {
			SpeedTest.run(ctx);
			System.out.println("LODTEST checks passed");
			return;
		}
		if ("sea".equals(System.getProperty("lodtest.only"))) {
			SeaTest.run(ctx);
			return;
		}
		if ("samename".equals(System.getProperty("lodtest.only"))) {
			SameNameTest.run(ctx);
			return;
		}
		if ("bob".equals(System.getProperty("lodtest.only"))) {
			BobTest.run(ctx);
			return;
		}
		if ("portal-smooth".equals(System.getProperty("lodtest.only"))) {
			PortalTest.smooth(ctx);
			System.out.println("LODTEST checks passed");
			return;
		}
		if ("portal".equals(System.getProperty("lodtest.only"))) {
			PortalTest.run(ctx);
			return;
		}
		if (System.getProperty("lodtest.only", "").startsWith("caves")) {
			CaveTest.run(ctx);
			return;
		}
		if ("menu".equals(System.getProperty("lodtest.only"))) {
			MenuTest.run(ctx);
			return;
		}
		if ("title".equals(System.getProperty("lodtest.only"))) {
			ctx.waitTicks(60); // only whether the game starts
			return;
		}
		if ("near".equals(System.getProperty("lodtest.only"))) {
			NearTest.run(ctx);
			return;
		}
		if ("server".equals(System.getProperty("lodtest.only"))) {
			ServerTest.run(ctx);
			return;
		}
		if (!"swap".equals(System.getProperty("lodtest.only"))) {
			new LodTest().runTest(ctx);
			return;
		}
		System.out.println("LODTEST swap, mod loaded: " + FabricLoader.getInstance().isModLoaded("seedhorizon") + ", iris: " + FabricLoader.getInstance().isModLoaded("iris"));
		swap(ctx, "title");
		try (var sp = ctx.worldBuilder().create()) {
			ctx.waitTicks(40);
			swap(ctx, "world");
		}
		System.out.println("LODTEST swap finished");
	}

	/** Changing vertical sync makes the game rebuild its connection to the window. */
	private static void swap(ClientGameTestContext ctx, String where) {
		for (int i = 1; i <= 60; i++) {
			boolean on = i % 2 == 1;
			ctx.runOnClient(mc -> mc.options.enableVsync().set(on));
			ctx.waitTicks(2);
			if (i % 20 == 0) System.out.println("LODTEST swap " + where + " " + i);
		}
	}
}
