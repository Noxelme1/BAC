package dev.seedhorizon.test;

import dev.seedhorizon.SettingsScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;

/** Opens the settings as a player does, and changes every one of them. */
final class MenuTest {
	static void run(ClientGameTestContext ctx) {
		ctx.waitTicks(20);
		System.out.println("LODTEST menu: own keys " + ctx.computeOnClient(mc -> java.util.Arrays.stream(mc.options.keyMappings).filter(k -> k.getName().contains("seedhorizon")).count()));
		for (String language : new String[]{"de_de", "fr_fr", "en_us"}) show(ctx, language);
		if (FabricLoader.getInstance().isModLoaded("sodium")) ctx.runOnClient(mc -> SodiumPage.changeAll());
		ctx.setScreen(TitleScreen::new);
	}

	/** All pages in one language. Those we have no texts for show English. */
	private static void show(ClientGameTestContext ctx, String language) {
		ctx.runOnClient(mc -> {
			mc.options.languageCode = language;
			mc.getLanguageManager().setSelected(language);
			mc.reloadResourcePacks();
		});
		ctx.waitTicks(100);
		System.out.println("LODTEST menu: " + language + " " + ctx.computeOnClient(mc -> SettingsScreen.PAGES.stream().map(p -> SettingsScreen.text("page." + p).getString()).toList()));
		ctx.setScreen(() -> new OptionsScreen(new TitleScreen(), net.minecraft.client.Minecraft.getInstance().options));
		ctx.waitTicks(5);
		ctx.clickScreenButton("options.video");
		ctx.waitTicks(10);
		System.out.println("LODTEST menu: opened " + ctx.computeOnClient(mc -> mc.gui.screen().getClass().getName()));
		ctx.takeScreenshot("lod-menu-" + language + "-video");
		// Reese's menu has a list of its own on the left, sorted by name.
		if (FabricLoader.getInstance().isModLoaded("reeses-sodium-options")) {
			var size = ctx.computeOnClient(mc -> new int[]{mc.getWindow().getScreenWidth(), mc.getWindow().getScreenHeight()});
			ctx.getInput().setCursorPos(size[0] * .17, size[1] * .6);
			for (int i = 0; i < 12; i++) {
				ctx.getInput().scroll(-3);
				ctx.waitTicks(3);
				ctx.takeScreenshot("lod-menu-" + language + "-reese-" + i);
			}
		}
		boolean sodium = FabricLoader.getInstance().isModLoaded("sodium");
		if (!sodium) ctx.runOnClient(mc -> mc.setScreenAndShow(new SettingsScreen(mc.gui.screen())));
		for (int i = 0; i < SettingsScreen.PAGES.size(); i++) {
			int page = i;
			if (sodium) ctx.runOnClient(mc -> SodiumPage.show(mc.gui.screen(), page));
			else if (i > 0) ctx.clickScreenButton("seedhorizon.page." + SettingsScreen.PAGES.get(i));
			ctx.waitTicks(5);
			ctx.takeScreenshot("lod-menu-" + language + "-" + i);
		}
		// The next round begins with the first page.
		if (!sodium) ctx.clickScreenButton("seedhorizon.page." + SettingsScreen.PAGES.getFirst());
	}
}
