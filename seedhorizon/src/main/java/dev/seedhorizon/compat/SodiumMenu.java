package dev.seedhorizon.compat;

import dev.seedhorizon.Config;
import dev.seedhorizon.Foliage;
import dev.seedhorizon.SeedHorizon;
import dev.seedhorizon.SettingsScreen;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.StorageEventHandler;
import net.caffeinemc.mods.sodium.api.config.option.OptionFlag;
import net.caffeinemc.mods.sodium.api.config.option.OptionImpact;
import net.caffeinemc.mods.sodium.api.config.structure.BooleanOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.EnumOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.IntegerOptionBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionGroupBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionPageBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Our pages in Sodium's video settings. Only loaded by Sodium. */
public final class SodiumMenu implements ConfigEntryPoint {
	/** One for all, so that Sodium calls it once however many settings changed. */
	private static final StorageEventHandler SAVED = SeedHorizon::settingsChanged;

	private ConfigBuilder b;

	@Override public void registerConfigLate(ConfigBuilder builder) {
		b = builder;
		var c = Config.INSTANCE;
		var d = new Config();
		b.registerOwnModOptions()
			.addPage(page("view", b.createOptionGroup()
				.addOption(toggle("enabled", d.enabled, v -> c.enabled = v, () -> c.enabled))
				.addOption(pick("distance", SettingsScreen.DISTANCES, d.distance, v -> c.distance = v, () -> c.distance).setImpact(OptionImpact.MEDIUM))
				.addOption(pick("quality", SettingsScreen.PIXELS, d.pixels, v -> c.pixels = v, () -> c.pixels).setImpact(OptionImpact.HIGH))
				.addOption(pick("sharp", SettingsScreen.SHARP, d.sharp, v -> c.sharp = v, () -> c.sharp).setImpact(OptionImpact.MEDIUM))
				.addOption(toggle("thrifty", d.thrifty, v -> c.thrifty = v, () -> c.thrifty).setImpact(OptionImpact.MEDIUM))
				.addOption(choice("fog", Config.Fog.class, d.fog, v -> c.fog = v, () -> c.fog)), b.createOptionGroup()
				.addOption(toggle("shade", d.shade, v -> c.shade = v, () -> c.shade))
				.addOption(toggle("leaves", d.leaves, v -> c.leaves = v, () -> c.leaves))
				.addOption(choice("foliage", Foliage.Way.class, d.foliage, v -> c.foliage = v, () -> c.foliage).setImpact(OptionImpact.MEDIUM))
				.addOption(choice("smooth", Config.Smoothing.class, d.smooth, v -> c.smooth = v, () -> c.smooth).setImpact(OptionImpact.LOW))
				.addOption(toggle("blocks", d.blocks, v -> c.blocks = v, () -> c.blocks))
				.addOption(toggle("border_fade", d.borderFade, v -> c.borderFade = v, () -> c.borderFade)), b.createOptionGroup()
				.addOption(toggle("overlay", d.overlay, v -> c.overlay = v, () -> c.overlay))))
			.addPage(page("performance", b.createOptionGroup()
				.addOption(pick("memory", SettingsScreen.MEMORY, d.memory, v -> c.memory = v, () -> c.memory).setValueFormatter(i -> SettingsScreen.memory(SettingsScreen.MEMORY.get(i))))
				.addOption(pick("upload", SettingsScreen.UPLOAD, d.upload, v -> c.upload = v, () -> c.upload).setValueFormatter(i -> SettingsScreen.upload(SettingsScreen.UPLOAD.get(i))))
				.addOption(number("threads").setRange(0, Runtime.getRuntime().availableProcessors(), 1).setDefaultValue(d.threads).setImpact(OptionImpact.HIGH)
					.setValueFormatter(SettingsScreen::threads).setBinding(v -> c.threads = v, () -> c.threads)), b.createOptionGroup()
				.addOption(toggle("auto", d.auto, v -> c.auto = v, () -> c.auto))
				.addOption(toggle("refine", d.refine, v -> c.refine = v, () -> c.refine))
				.addOption(toggle("force_vulkan", d.forceVulkan, v -> c.forceVulkan = v, () -> c.forceVulkan).setFlags(OptionFlag.REQUIRES_GAME_RESTART))
				.addOption(toggle("direct_present", d.directPresent, v -> c.directPresent = v, () -> c.directPresent).setFlags(OptionFlag.REQUIRES_GAME_RESTART).setEnabled(Config.DIRECT))))
			.addPage(page("terrain", b.createOptionGroup().setName(SettingsScreen.text("group.rebuilds"))
				.addOption(toggle("trees", d.trees, v -> c.trees = v, () -> c.trees).setImpact(OptionImpact.MEDIUM))
				.addOption(toggle("plants", d.plants, v -> c.plants = v, () -> c.plants).setImpact(OptionImpact.LOW))
				.addOption(toggle("caves", d.caves, v -> c.caves = v, () -> c.caves).setImpact(OptionImpact.MEDIUM))
				.addOption(toggle("water_features", d.waterFeatures, v -> c.waterFeatures = v, () -> c.waterFeatures))
				.addOption(toggle("structures", d.structures, v -> c.structures = v, () -> c.structures))))
			.addPage(page("chunks", b.createOptionGroup()
				.addOption(toggle("save_explored", d.saveExplored, v -> c.saveExplored = v, () -> c.saveExplored))
				.addOption(toggle("visited_only", d.visitedOnly, v -> c.visitedOnly = v, () -> c.visitedOnly))
				.addOption(toggle("fixed_trees", d.fixedTrees, v -> c.fixedTrees = v, () -> c.fixedTrees))
				.addOption(toggle("find_seed", d.findSeed, v -> c.findSeed = v, () -> c.findSeed))))
			.addPage(page("experimental", b.createOptionGroup()
				.addOption(pick("curvature", SettingsScreen.RADII, (int) d.planet(), c::bend, () -> (int) c.planet()).setImpact(OptionImpact.LOW)
					.setValueFormatter(i -> SettingsScreen.planet(SettingsScreen.RADII.get(i)))), b.createOptionGroup()
				.addOption(toggle("portals", d.portals, v -> c.portals = v, () -> c.portals))
				.addOption(toggle("portal_shaders", d.portalShaders, v -> c.portalShaders = v, () -> c.portalShaders).setImpact(OptionImpact.HIGH))));
	}

	private OptionPageBuilder page(String key, OptionGroupBuilder... groups) {
		var page = b.createOptionPage().setName(SettingsScreen.text("page." + key));
		for (var g : groups) page.addOptionGroup(g);
		return page;
	}

	private static Identifier id(String key) { return Identifier.fromNamespaceAndPath("seedhorizon", key); }

	private BooleanOptionBuilder toggle(String key, boolean usual, Consumer<Boolean> set, Supplier<Boolean> get) {
		return b.createBooleanOption(id(key)).setName(SettingsScreen.text(key)).setTooltip(SettingsScreen.text(key + ".tip"))
			.setStorageHandler(SAVED).setDefaultValue(usual).setBinding(set, get);
	}

	private <E extends Enum<E>> EnumOptionBuilder<E> choice(String key, Class<E> type, E usual, Consumer<E> set, Supplier<E> get) {
		return b.createEnumOption(id(key), type).setName(SettingsScreen.text(key)).setTooltip(SettingsScreen.text(key + ".tip"))
			.setStorageHandler(SAVED).setDefaultValue(usual).setBinding(set, get)
			.setElementNameProvider(v -> SettingsScreen.text(key + "." + v.name().toLowerCase(java.util.Locale.ROOT)));
	}

	private IntegerOptionBuilder number(String key) {
		return b.createIntegerOption(id(key)).setName(SettingsScreen.text(key)).setTooltip(SettingsScreen.text(key + ".tip"))
			.setStorageHandler(SAVED);
	}

	/** A slider over a list of values. One edited by hand shows as the nearest, and stays as it is until the slider is moved. */
	private <T extends Number> IntegerOptionBuilder pick(String key, List<T> values, T usual, Consumer<T> set, Supplier<T> get) {
		return number(key).setRange(0, values.size() - 1, 1).setDefaultValue(SettingsScreen.nearest(values, usual))
			.setValueFormatter(i -> SettingsScreen.name(values.get(i)))
			.setBinding(i -> {
				if (i != SettingsScreen.nearest(values, get.get())) set.accept(values.get(i));
			}, () -> SettingsScreen.nearest(values, get.get()));
	}
}
