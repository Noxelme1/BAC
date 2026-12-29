package dev.seedhorizon.test;

import java.nio.file.Files;
import net.caffeinemc.mods.sodium.client.config.ConfigManager;
import net.caffeinemc.mods.sodium.client.config.structure.IntegerOption;
import net.caffeinemc.mods.sodium.client.config.structure.ModOptions;
import net.caffeinemc.mods.sodium.client.config.structure.OptionPage;
import net.caffeinemc.mods.sodium.client.config.structure.StatefulOption;
import net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/** Only loaded with Sodium. */
final class SodiumPage {
	private static ModOptions ours() { return ConfigManager.CONFIG.getModOptions().stream().filter(m -> m.configId().equals("seedhorizon")).findFirst().orElseThrow(); }

	static void show(Screen s, int page) {
		if (s instanceof VideoSettingsScreen v) v.jumpToPage(ours().pages().get(page));
	}

	private static String file() {
		try {
			return Files.readString(FabricLoader.getInstance().getConfigDir().resolve("seedhorizon.json"));
		} catch (java.io.IOException e) {
			return "";
		}
	}

	@SuppressWarnings("unchecked")
	static void changeAll() {
		int good = 0, all = 0;
		for (var page : ours().pages()) for (var g : ((OptionPage) page).groups()) for (var o : g.options()) {
			var option = (StatefulOption<Object>) o;
			all++;
			Object before = option.getBinding().load();
			String old = file();
			Object other = before instanceof Boolean b ? !b : o instanceof IntegerOption ? (Integer) before > 0 ? (Integer) before - 1 : 1 : before.getClass().isEnum() ? before.getClass().getEnumConstants()[((Enum<?>) before).ordinal() == 0 ? 1 : 0] : null;
			option.modifyValue(other);
			ConfigManager.CONFIG.applyAllOptions();
			boolean ok = other.equals(option.getBinding().load()) && !file().equals(old);
			option.modifyValue(before);
			ConfigManager.CONFIG.applyAllOptions();
			ok &= before.equals(option.getBinding().load());
			if (ok) good++;
			else System.out.println("LODTEST menu: does not work: " + o.getName().getString());
		}
		System.out.println("LODTEST menu: " + good + " of " + all + " settings change and are saved");
	}
}
