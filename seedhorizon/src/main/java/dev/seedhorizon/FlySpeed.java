package dev.seedhorizon;

import com.mojang.brigadier.arguments.FloatArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** /flyspeed: how fast the player flies in creative and spectator mode, as a multiple of the usual speed. */
final class FlySpeed {
	private static final float USUAL = .05f, MOST = 100;

	private FlySpeed() {}

	static void init() {
		ClientCommandRegistrationCallback.EVENT.register((d, r) -> d.register(ClientCommands.literal("flyspeed").executes(c -> {
			say("now", current());
			return 1;
		}).then(ClientCommands.literal("reset").executes(c -> set(1)))
			.then(ClientCommands.argument("times", FloatArgumentType.floatArg(.1f, MOST)).executes(c -> set(FloatArgumentType.getFloat(c, "times"))))));
	}

	private static float current() { return Minecraft.getInstance().player.getAbilities().getFlyingSpeed() / USUAL; }

	/** The server side of the own world keeps it: it lasts through portals, death and leaving. Other servers decide themselves. */
	private static int set(float times) {
		var mc = Minecraft.getInstance();
		var server = mc.getSingleplayerServer();
		if (server == null) {
			say("not_here");
			return 0;
		}
		var id = mc.player.getUUID();
		server.execute(() -> {
			var p = server.getPlayerList().getPlayer(id);
			if (p == null) return;
			p.getAbilities().setFlyingSpeed(USUAL * times);
			p.onUpdateAbilities();
		});
		say("set", times);
		return 1;
	}

	private static void say(String key, Float times) { tell(Component.translatable("seedhorizon.flyspeed." + key, String.format(java.util.Locale.ROOT, "%.1f", times).replaceAll("[.]0$", ""))); }
	private static void say(String key) { tell(Component.translatable("seedhorizon.flyspeed." + key)); }
	private static void tell(Component text) { Minecraft.getInstance().player.sendSystemMessage(text); }
}
