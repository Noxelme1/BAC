package dev.seedhorizon.test;

import dev.seedhorizon.Config;
import dev.seedhorizon.SeedHorizon;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;

/** Things players build, once as distant terrain and once real, from the same places. */
final class BuildTest {
	private static final String[] WORKS = {
		// a hollow tower with windows, lamps and battlements
		"fill 600 62 600 610 118 610 stone_bricks hollow", "fill 603 80 610 607 86 610 glass", "fill 603 95 610 607 101 610 blue_stained_glass", "fill 600 119 600 610 119 610 stone_brick_wall outline",
		"fill 604 90 611 606 90 611 glowstone", "setblock 605 82 605 sea_lantern", "setblock 605 97 605 glowstone",
		// a house with a stair roof, panes, a door and a fence
		"fill 620 89 600 634 89 612 grass_block", "fill 622 90 602 632 94 609 oak_planks hollow", "fill 624 91 609 626 92 609 glass_pane", "fill 622 90 609 622 94 609 oak_log", "fill 632 90 609 632 94 609 oak_log",
		"fill 621 95 610 633 95 610 dark_oak_stairs[facing=north]", "fill 621 96 609 633 96 609 dark_oak_stairs[facing=north]", "fill 621 97 608 633 97 608 dark_oak_stairs[facing=north]", "fill 621 98 607 633 98 607 dark_oak_stairs[facing=north]",
		"fill 621 95 601 633 95 601 dark_oak_stairs[facing=south]", "fill 621 96 602 633 96 602 dark_oak_stairs[facing=south]", "fill 621 97 603 633 97 603 dark_oak_stairs[facing=south]", "fill 621 98 604 633 99 606 dark_oak_planks",
		"setblock 629 90 609 oak_door[half=lower,facing=north]", "setblock 629 91 609 oak_door[half=upper,facing=north]", "fill 620 90 612 634 90 612 oak_fence", "setblock 631 91 610 wall_torch[facing=south]", "setblock 627 90 611 chest", "setblock 625 91 606 lantern",
		// a thin bridge between them, a floating island of natural blocks, a coloured wall, lava, water
		"fill 611 100 604 619 100 606 smooth_stone_slab", "fill 611 101 604 619 101 604 iron_bars", "fill 640 100 600 652 100 612 dirt", "fill 640 101 600 652 101 612 grass_block", "fill 645 102 605 645 106 605 oak_log", "fill 643 105 603 647 107 607 oak_leaves[persistent=true] keep",
		"fill 640 80 612 643 92 612 red_wool", "fill 644 80 612 647 92 612 yellow_concrete", "fill 648 80 612 651 92 612 lime_terracotta", "fill 655 85 600 660 85 610 obsidian", "fill 656 86 601 659 86 609 lava",
		"fill 580 95 600 590 95 610 white_concrete", "fill 581 96 601 589 98 609 glass hollow", "fill 582 96 602 588 97 608 water", "fill 580 85 600 590 85 610 cobblestone", "fill 584 86 604 586 94 606 spruce_fence",
		// a dark hall of natural and other blocks, wider than a chunk, on a thin pole
		"fill 688 60 576 735 64 623 dirt", "fill 688 65 576 735 77 623 nether_wart_block outline", "fill 688 78 576 735 78 623 sandstone", "fill 710 0 598 713 59 601 stripped_oak_log"
	};

	/** Everything the game draws by code, facing south, and a beacon. */
	static final String[] THINGS = {
		"fill 600 130 600 632 130 616 smooth_stone", "setblock 602 131 604 chest[facing=south]", "setblock 604 131 604 chest[facing=south,type=right]", "setblock 605 131 604 chest[facing=south,type=left]", "setblock 607 131 604 ender_chest[facing=south]",
		"setblock 609 131 604 copper_chest[facing=south]", "setblock 611 131 604 chest[facing=east]", "setblock 613 131 604 barrel[facing=south]", "setblock 615 131 604 enchanting_table", "setblock 617 131 604 lectern[facing=south]",
		"setblock 602 131 609 red_bed[facing=north,part=foot]", "setblock 602 131 608 red_bed[facing=north,part=head]", "setblock 605 131 608 oak_sign[rotation=0]", "setblock 607 131 608 birch_sign[rotation=2]", "setblock 609 132 607 stone", "setblock 609 132 608 cherry_wall_sign[facing=south]",
		"setblock 611 133 608 stone", "setblock 611 132 608 crimson_hanging_sign[rotation=0]", "setblock 613 131 608 red_banner[rotation=0]", "setblock 615 133 607 stone", "setblock 615 133 608 blue_wall_banner[facing=south]",
		"setblock 602 131 613 skeleton_skull[rotation=0]", "setblock 604 131 613 creeper_head[rotation=0]", "setblock 606 131 613 shulker_box", "setblock 608 131 613 lime_shulker_box", "setblock 610 131 613 decorated_pot", "setblock 612 131 613 bell[facing=south]", "setblock 614 131 613 conduit[waterlogged=false]", "setblock 616 131 613 dragon_head[rotation=0]",
		"fill 624 131 604 626 131 606 iron_block", "setblock 625 132 605 beacon", "setblock 625 140 605 red_stained_glass", "setblock 625 170 605 yellow_stained_glass"
	};

	static void run(ClientGameTestContext ctx) {
		boolean things = System.getProperty("lodtest.things") != null;
		String[] spots = System.getProperty("lodtest.spots", "617 172 685 180 5 1;617 172 685 180 3 3;630 172 670 180 2 4;665 200 545 40 25 1;560 120 640 110 14 1;640 160 540 -50 12 1").split(";");
		ctx.runOnClient(mc -> {
			mc.options.vignette().set(false);
			Config.INSTANCE.curvature = Config.Curvature.OFF;
			mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0);
		});
		try (TestSingleplayerContext sp = ctx.worldBuilder().setUseConsistentSettings(false).adjustSettings(u -> u.setSeed("1234")).create()) {
			var server = sp.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("time set noon");
			server.runCommand("forceload add 575 595 665 615");
			server.runCommand("forceload add 688 576 735 623");
			ctx.waitTicks(60);
			for (String w : things ? THINGS : WORKS) {
				// High above the trees.
				String[] p = w.split(" ");
				p[2] = "" + (Integer.parseInt(p[2]) + 70);
				if (p[0].equals("fill")) p[5] = "" + (Integer.parseInt(p[5]) + 70);
				server.runCommand(String.join(" ", p));
			}
			ctx.waitTicks(40);
			ctx.runOnClient(mc -> mc.options.renderDistance().set(8));
			server.runCommand("tp @a 617 190 640");
			ctx.waitTicks(Integer.getInteger("lodtest.stay", 0));
			ctx.waitTicks(100);
			String pack = System.getProperty("lodtest.packs", "");
			if (!pack.isEmpty()) {
				ctx.runOnClient(mc -> Shaders.use(pack));
				ctx.waitTicks(40);
				System.out.println("LODTEST pack " + ctx.computeOnClient(mc -> Shaders.state()));
			}
			for (int real = 0; real < (things ? 3 : 2); real++) for (int i = 0; i < spots.length; i++) {
				boolean r = real >= 1, off = real == 2;
				ctx.runOnClient(mc -> {
					Config.INSTANCE.enabled = !off;
					mc.options.renderDistance().set(r ? 8 : 2);
				});
				String[] s = spots[i].split(" ");
				System.setProperty("lodtest.zoom", s[5]);
				server.runCommand("tp @a " + String.join(" ", java.util.Arrays.copyOf(s, 5)));
				ctx.waitTicks(10);
				for (int w = 0; w < 100 && ctx.computeOnClient(mc -> r ? !mc.levelRenderer.hasRenderedAllSections() : SeedHorizon.lods() == null || SeedHorizon.lods().unfinished > 0); w += 5) ctx.waitTicks(5);
				ctx.waitTicks(r ? 40 : 10);
				for (String time : new String[]{"noon", "midnight"}) {
					server.runCommand("time set " + time);
					ctx.waitTicks(4);
					String shot = "lod-build-" + i + "-" + time + (off ? "-c-off" : r ? "-b-real" : "-a-lod");
					// Packs adapt to a new picture size over many frames.
					if (pack.isEmpty()) ctx.takeScreenshot(TestScreenshotOptions.of(shot).withSize(1200, 675));
					else {
						ctx.waitTicks(16);
						ctx.takeScreenshot(shot);
					}
				}
			}
			System.setProperty("lodtest.zoom", "1");
		}
		if (things) return;
		// After closing, everything has to come back from the files.
		var tile = new dev.seedhorizon.TileData();
		var dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("seedhorizon/New World/minecraft_overworld");
		new dev.seedhorizon.Explored(dir).apply(tile, 576, 576, 1);
		int faces = 0;
		var names = new java.util.TreeSet<String>();
		for (var b : tile.builds) for (int i = 0; i < b.faces().length; i += 5) {
			faces++;
			names.add(dev.seedhorizon.Looks.spriteName(b.faces()[i + 3]).getPath().replace("block/", ""));
		}
		System.out.println("LODTEST saved buildings: " + faces + " faces, " + names);
		if (!names.contains("stone_bricks") || !names.contains("dark_oak_planks") || !names.contains("glowstone")) throw new AssertionError("Buildings were not saved");
	}
}
