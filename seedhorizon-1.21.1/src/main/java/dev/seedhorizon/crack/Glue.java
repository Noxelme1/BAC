package dev.seedhorizon.crack;

import dev.seedhorizon.crack.lib.mccore.version.MCVersion;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.neoforged.fml.loading.FMLPaths;

/** What the seed search calls differs between the versions of the game. */
public final class Glue {
	private Glue() {}

	public static Path folder() { return FMLPaths.CONFIGDIR.get(); }
	static MCVersion version() { return MCVersion.v1_21_1; }
	/** Servers tell this much about their seed. */
	static long hash(ClientLevel l) { return l.getBiomeManager().biomeZoomSeed; }

	public static int x(ChunkPos p) { return p.x; }
	public static int z(ChunkPos p) { return p.z; }
	public static ChunkPos containing(BlockPos p) { return new ChunkPos(p); }
	public static Screen screen(Gui gui) { return Minecraft.getInstance().screen; }
	public static void setScreen(Gui gui, Screen s) { Minecraft.getInstance().setScreen(s); }

	/** Null while there is no world. */
	public static String name(Biome b) {
		var there = Minecraft.getInstance().getConnection();
		var id = there == null ? null : there.registryAccess().registryOrThrow(Registries.BIOME).getKey(b);
		return id == null ? null : id.getPath();
	}

	public static Style copy(Style s, String text) { return s.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, text)).withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("chat.copy.click"))); }

	public static Skybox skybox(DimensionType t) {
		var e = t.effectsLocation();
		return e.equals(BuiltinDimensionTypes.OVERWORLD_EFFECTS) ? Skybox.OVERWORLD : e.equals(BuiltinDimensionTypes.END_EFFECTS) ? Skybox.END : Skybox.NONE;
	}
}
