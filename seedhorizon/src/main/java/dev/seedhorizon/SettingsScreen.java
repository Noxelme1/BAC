package dev.seedhorizon;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Without Sodium: opened from the video settings. With it, compat.SodiumMenu shows the same in its menu. */
public class SettingsScreen extends Screen {
	public static final List<Integer> DISTANCES = List.of(64, 128, 256, 512, 1024, 2048, 4096, 8192, 16_384, 32_768, 65_536, 131_072, Config.BORDER, 4 << 20, 8 << 20, Config.FARTHEST);
	/** The largest a column may be on screen. */
	public static final List<Float> PIXELS = List.of(16f, 12f, 8f, 6f, 4f, 3f, 2f, 1.5f, 1f);
	/** Radius of the planet, from flat over a tiny one to the moon, mars and the earth. Before that the hollow ones, which bend up, from wide to tiny. */
	public static final List<Integer> RADII = List.of(-1_000_000, -300_000, -150_000, -100_000, -60_000, -45_000, -30_000, -20_000, -15_000, -10_000, -8000, -6000, -5000, -4000, -3000, -2500, -2000, -1500, -1000, 0, 1000, 1500, 2000, 2500, 3000, 4000, 5000, 6000, 7000, 8000, 9000, 10_000, 12_500, 15_000, 20_000, 30_000, 45_000, 60_000, 100_000,
		150_000, 300_000, 500_000, 1_000_000, 1_737_000, 3_390_000, Config.MAX_RADIUS);

	public static final List<Integer> SHARP = List.of(8, 16, 32, 48, 64, 96);
	/** Megabytes; 0 leaves it to the mod. */
	public static final List<Integer> MEMORY = IntStream.rangeClosed(0, Config.MOST_MEMORY / 256).mapToObj(i -> i * 256).toList(), UPLOAD = IntStream.rangeClosed(0, Config.MOST_UPLOAD / 4).mapToObj(i -> i * 4).toList();

	/** The settings by subject, the same in both menus. */
	public static final List<String> PAGES = List.of("view", "performance", "terrain", "chunks", "experimental");
	/** Stays open until the next time. */
	private static int page;

	private final Screen parent;
	private int row;

	public SettingsScreen(Screen parent) {
		super(text("title"));
		this.parent = parent;
	}

	@Override protected void init() {
		row = 0;
		var c = Config.INSTANCE;
		var title = new StringWidget(this.title, font);
		title.setPosition((width - title.getWidth()) / 2, 12);
		addRenderableWidget(title);
		int wide = Math.min(90, (width - 20) / PAGES.size());
		for (int i = 0; i < PAGES.size(); i++) {
			int to = i;
			var tab = Button.builder(text("page." + PAGES.get(i)), b -> {
				page = to;
				rebuildWidgets();
			}).bounds((width - wide * PAGES.size()) / 2 + i * wide + 1, 32, wide - 2, 20).build();
			tab.active = i != page;
			addRenderableWidget(tab);
		}
		switch (PAGES.get(page)) {
			case "view" -> {
				toggle("enabled", c.enabled, v -> c.enabled = v);
				slider("distance", DISTANCES, c.distance, SettingsScreen::name, v -> c.distance = v);
				slider("quality", PIXELS, c.pixels, SettingsScreen::name, v -> c.pixels = v);
				slider("sharp", SHARP, c.sharp, SettingsScreen::name, v -> c.sharp = v);
				cycle("fog", List.of(Config.Fog.values()), c.fog, v -> text("fog." + v.name().toLowerCase(Locale.ROOT)), v -> c.fog = v);
				toggle("shade", c.shade, v -> c.shade = v);
				toggle("leaves", c.leaves, v -> c.leaves = v);
				cycle("foliage", List.of(Foliage.Way.values()), c.foliage, v -> text("foliage." + v.name().toLowerCase(Locale.ROOT)), v -> c.foliage = v);
				cycle("smooth", List.of(Config.Smoothing.values()), c.smooth, v -> text("smooth." + v.name().toLowerCase(Locale.ROOT)), v -> c.smooth = v);
				toggle("blocks", c.blocks, v -> c.blocks = v);
				toggle("border_fade", c.borderFade, v -> c.borderFade = v);
				toggle("overlay", c.overlay, v -> c.overlay = v);
			}
			case "performance" -> {
				slider("memory", MEMORY, c.memory, SettingsScreen::memory, v -> c.memory = v);
				slider("upload", UPLOAD, c.upload, SettingsScreen::upload, v -> c.upload = v);
				slider("threads", IntStream.rangeClosed(0, Runtime.getRuntime().availableProcessors()).boxed().toList(), c.threads, SettingsScreen::threads, v -> c.threads = v);
				toggle("auto", c.auto, v -> c.auto = v);
				toggle("refine", c.refine, v -> c.refine = v);
				toggle("thrifty", c.thrifty, v -> c.thrifty = v);
				toggle("force_vulkan", c.forceVulkan, v -> c.forceVulkan = v);
				button("log", () -> SeedHorizon.report(null));
				if (Config.DIRECT) toggle("direct_present", c.directPresent, v -> c.directPresent = v);
			}
			case "terrain" -> {
				toggle("trees", c.trees, v -> c.trees = v);
				toggle("plants", c.plants, v -> c.plants = v);
				toggle("caves", c.caves, v -> c.caves = v);
				toggle("water_features", c.waterFeatures, v -> c.waterFeatures = v);
				if (Rivers.READY) toggle("streams", c.streams, v -> c.streams = v);
				toggle("structures", c.structures, v -> c.structures = v);
			}
			case "chunks" -> {
				toggle("save_explored", c.saveExplored, v -> c.saveExplored = v);
				toggle("visited_only", c.visitedOnly, v -> c.visitedOnly = v);
				toggle("fixed_trees", c.fixedTrees, v -> c.fixedTrees = v);
				toggle("find_seed", c.findSeed, v -> c.findSeed = v);
				button("import", () -> Import.start(null));
			}
			default -> {
				slider("curvature", RADII, (int) c.planet(), SettingsScreen::planet, c::bend);
				toggle("portals", c.portals, v -> c.portals = v);
				toggle("portal_shaders", c.portalShaders, v -> c.portalShaders = v);
			}
		}
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).bounds(width / 2 - 100, height - 28, 200, 20).build());
	}

	public static Component text(String key) { return Component.translatable("seedhorizon." + key); }

	/** A distance in chunks or a quality. */
	public static Component name(Number v) {
		if (v instanceof Float f) return text("quality." + (f == Math.round(f) ? String.valueOf(Math.round(f)) : f.toString().replace('.', '_')));
		int n = v.intValue();
		return n == Config.BORDER ? text("distance.border") : Component.translatable("options.chunks", n % (1 << 20) == 0 ? (n >> 20) + "M" : n >= 1024 && n % 1024 == 0 ? n / 1024 + "k" : String.valueOf(n));
	}

	/** Without a limit: what the card has left right now, as that is what the distance goes by. */
	public static Component memory(int mb) {
		long free = mb != 0 ? -1 : SeedHorizon.lods() == null ? LodManager.free() : SeedHorizon.lods().freeOnCard();
		return mb == 0 ? free < 0 ? text("auto_value") : Component.translatable("seedhorizon.auto_free", "%.1f".formatted(free / 1073741824.0)) : Component.translatable("seedhorizon.mb", mb);
	}
	public static Component upload(int mb) { return Component.translatable(mb == 0 ? "seedhorizon.upload.auto" : "seedhorizon.upload.value", mb == 0 ? LodManager.USUAL_UPLOAD : mb); }
	public static Component threads(int n) { return n == 0 ? Component.translatable("seedhorizon.threads.auto", Config.usualThreads()) : Component.literal(String.valueOf(n)); }

	public static Component planet(int radius) {
		if (radius == 0) return CommonComponents.OPTION_OFF;
		if (radius < 0) return Component.translatable("seedhorizon.curvature.inside", planet(-radius));
		String name = radius == Config.MAX_RADIUS ? "earth" : radius == 3_390_000 ? "mars" : radius == 1_737_000 ? "moon" : null;
		return name != null ? text("curvature." + name) : Component.translatable("seedhorizon.km", String.format(Locale.ROOT, radius % 1000 == 0 ? "%.0f" : "%.1f", radius / 1000.0));
	}

	/** The entry closest to a value, which may have been edited by hand. */
	public static <T extends Number> int nearest(List<T> values, T value) {
		int best = 0;
		for (int i = 1; i < values.size(); i++) if (Math.abs(values.get(i).doubleValue() - value.doubleValue()) < Math.abs(values.get(best).doubleValue() - value.doubleValue())) best = i;
		return best;
	}

	private <T extends Number> void slider(String key, List<T> values, T value, Function<T, Component> name, Consumer<T> set) {
		int steps = values.size() - 1, first = nearest(values, value);
		var s = new AbstractSliderButton(x(), y(), 150, 20, CommonComponents.optionNameValue(text(key), name.apply(values.get(first))), first / (double) steps) {
			private T chosen() { return values.get((int) Math.round(value * steps)); }
			@Override protected void updateMessage() { setMessage(CommonComponents.optionNameValue(text(key), name.apply(chosen()))); }
			/** Shows behind the menu while it is being moved. */
			@Override protected void applyValue() { set.accept(chosen()); }
		};
		s.setTooltip(Tooltip.create(text(key + ".tip")));
		addRenderableWidget(s);
		row++;
	}

	private int x() { return width / 2 - 155 + row % 2 * 160; }
	private int y() { return 64 + row / 2 * 24; }

	private void toggle(String key, boolean value, Consumer<Boolean> set) {
		cycle(key, List.of(true, false), value, v -> v ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, set);
	}

	private void button(String key, Runnable does) {
		addRenderableWidget(Button.builder(text(key), b -> {
			b.active = false;
			does.run();
		}).tooltip(Tooltip.create(text(key + ".tip"))).bounds(x(), y(), 150, 20).build());
		row++;
	}

	private <T> void cycle(String key, List<T> values, T value, Function<T, Component> name, Consumer<T> set) {
		// Hand-edited config values that are not in the list fall back to the first entry only in the display.
		T shown = values.contains(value) ? value : values.getFirst();
		addRenderableWidget(CycleButton.builder(name, shown).withValues(values)
			.withTooltip(v -> Tooltip.create(text(key + ".tip")))
			.create(x(), y(), 150, 20, text(key), (b, v) -> set.accept(v)));
		row++;
	}

	@Override public void onClose() {
		SeedHorizon.settingsChanged();
		minecraft.setScreenAndShow(parent);
	}
}
