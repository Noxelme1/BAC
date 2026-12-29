package dev.seedhorizon.mixin;

import dev.seedhorizon.SettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The way to our settings without Sodium, which replaces this screen by its own. */
@Mixin(VideoSettingsScreen.class)
public class VideoSettingsScreenMixin {
	@Inject(method = "addOptions", at = @At("TAIL"))
	private void seedhorizon$settings(CallbackInfo ci) {
		var list = ((OptionsSubScreen) (Object) this).list;
		if (list != null) list.addSmall(Button.builder(SettingsScreen.text("open"), b -> Minecraft.getInstance().setScreen(new SettingsScreen((Screen) (Object) this))).build(), null);
	}
}
