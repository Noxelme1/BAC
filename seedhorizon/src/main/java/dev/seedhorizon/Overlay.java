package dev.seedhorizon;

import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Numbers about the distance in the corner of the screen, for whoever wants to see what a setting costs. */
final class Overlay {
	private static List<Component> lines = List.of();
	private static final long[] CPU = new long[3];
	private static long at;
	private static int frames;

	static void init() { HudElementRegistry.addLast(SeedHorizon.id("overlay"), g -> draw(g)); }

	private static void draw(GuiGraphicsExtractor g) {
		var mc = Minecraft.getInstance();
		if (!Config.INSTANCE.overlay || mc.debugEntries.isOverlayVisible()) return;
		frames++;
		long now = System.nanoTime();
		if (now - at > 500_000_000L) {
			at = now;
			lines = lines(SeedHorizon.lods());
			frames = 0;
		}
		int y = 4;
		for (var l : lines) {
			g.fill(2, y - 1, 6 + mc.font.width(l), y + 9, 0x90505050);
			g.text(mc.font, l, 4, y, 0xFFE0E0E0, false);
			y += 10;
		}
	}

	private static List<Component> lines(LodManager lods) {
		if (lods == null || !Config.INSTANCE.enabled) return List.of(SettingsScreen.text("status.inactive"));
		var ms = new Object[3];
		for (int i = 0; i < 3; i++) {
			ms[i] = number("%.1f", (SeedHorizon.CPU[i] - CPU[i]) / 1e6 / Math.max(1, frames));
			CPU[i] = SeedHorizon.CPU[i];
		}
		return List.of(
			Component.translatable("seedhorizon.overlay.tiles", number("%,d", lods.tileCount()), number("%,d", LodRenderer.drawn), number("%,d", lods.queued())),
			Component.translatable("seedhorizon.overlay.quads", number("%.2f", LodRenderer.quads / 1e6), number("%,d", LodManager.memory >> 20)),
			Component.translatable("seedhorizon.overlay.range", number("%,.0f", lods.range), number("%.1f", lods.pixels())),
			Component.translatable("seedhorizon.overlay.cpu", ms),
			Component.literal(SeedHorizon.backend() + (SeedHorizon.shadersActive() ? " + Iris" : "")));
	}

	private static String number(String how, Object v) { return String.format(Locale.ROOT, how, v); }
}
