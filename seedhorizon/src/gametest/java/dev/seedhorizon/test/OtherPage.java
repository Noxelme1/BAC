package dev.seedhorizon.test;

import net.caffeinemc.mods.sodium.client.config.ConfigManager;
import net.caffeinemc.mods.sodium.client.config.structure.IntegerOption;
import net.caffeinemc.mods.sodium.client.config.structure.ModOptions;
import net.caffeinemc.mods.sodium.client.config.structure.OptionPage;
import net.caffeinemc.mods.sodium.client.config.structure.StatefulOption;
import net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen;
import net.minecraft.client.gui.screens.Screen;

/** The page any mod has in Sodium's settings, used like a player does. Only loaded with Sodium. */
final class OtherPage {
	private static ModOptions of(String mod) { return ConfigManager.CONFIG.getModOptions().stream().filter(m -> m.configId().equals(mod)).findFirst().orElseThrow(); }

	static int pages(String mod) { return of(mod).pages().size(); }

	static void show(Screen s, String mod, int page) {
		if (s instanceof VideoSettingsScreen v) v.jumpToPage(of(mod).pages().get(page));
	}

	@SuppressWarnings("unchecked")
	static void list(String mod) {
		for (var page : of(mod).pages()) if (page instanceof OptionPage p) for (var g : p.groups()) for (var o : g.options()) {
			String value = o instanceof StatefulOption<?> s ? String.valueOf(s.getBinding().load()) : "-";
			System.out.println("LODTEST option " + page.name().getString() + " | " + o.getName().getString() + " = " + value + " | " + o.getTooltip().getString().replace('\n', ' '));
		}
	}

	private static Object usual(StatefulOption<?> s) {
		try {
			return s.getDefaultValue().get(null);
		} catch (RuntimeException e) {
			return "?";
		}
	}

	/** Every value a player can choose, as it is shown, with what the description says then. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	static void values(String mod) {
		int group = 0;
		for (var page : of(mod).pages()) if (page instanceof OptionPage p) for (var g : p.groups()) {
			group++;
			for (var o : g.options()) {
				if (!(o instanceof StatefulOption s)) {
					System.out.println("LODTEST choice " + page.name().getString() + " | group " + group + " | " + o.getName().getString() + " (" + o.getClass().getSimpleName() + ") | " + o.getTooltip().getString().replace('\n', ' '));
					continue;
				}
				var was = s.getValidatedValue();
				var tips = new java.util.LinkedHashMap<String, java.util.List<String>>();
				java.util.List<Object> all = new java.util.ArrayList<>();
				if (o instanceof IntegerOption n) {
					var r = n.getSteppedValidator();
					int step = Math.max(r.step(), (r.max() - r.min()) / 40);
					for (int v = r.min(); v <= r.max(); v += step) all.add(v);
				} else if (o instanceof net.caffeinemc.mods.sodium.client.config.structure.EnumOption e) {
					for (var v : e.getEnumClass().getEnumConstants()) if (e.isValueAllowed((Enum) v)) all.add(v);
				} else all.addAll(java.util.List.of(true, false));
				for (var v : all) {
					s.modifyValue(v);
					String name = o instanceof IntegerOption n ? n.formatValue((Integer) v).getString() : o instanceof net.caffeinemc.mods.sodium.client.config.structure.EnumOption e ? e.getElementName((Enum) v).getString() : v.toString();
					tips.computeIfAbsent(o.getTooltip().getString().replace('\n', ' '), k -> new java.util.ArrayList<>()).add(name);
				}
				s.modifyValue(was);
				System.out.println("LODTEST choice " + page.name().getString() + " | group " + group + " | " + o.getName().getString() + " | now " + was + " | usual " + usual(s) + " | impact " + o.getImpact() + " | enabled " + o.isEnabled() + " | " + tips);
			}
		}
	}

	/** Moves an option as far up as it goes or, if it is a list, to the given value. */
	@SuppressWarnings("unchecked")
	static void set(String mod, String name, Object value) {
		for (var page : of(mod).pages()) if (page instanceof OptionPage p) for (var g : p.groups()) for (var o : g.options()) if (o.getName().getString().equals(name)) {
			var s = (StatefulOption<Object>) o;
			Object to = value;
			if (s.getBinding().load().getClass().isEnum()) for (var e : s.getBinding().load().getClass().getEnumConstants()) if (e.toString().equalsIgnoreCase(value.toString())) to = e;
			s.modifyValue(to);
			ConfigManager.CONFIG.applyAllOptions();
			System.out.println("LODTEST option set " + name + " = " + s.getBinding().load());
		}
	}
}
