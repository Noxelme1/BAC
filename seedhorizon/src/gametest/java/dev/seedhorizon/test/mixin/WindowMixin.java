package dev.seedhorizon.test.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Test runs open on the second monitor. */
@Mixin(Window.class)
public class WindowMixin {
	private static final boolean FULL = Boolean.getBoolean("lodtest.full"), BIG = Boolean.getBoolean("lodtest.big");
	@Shadow @Final private long handle;

	@Inject(method = "show", at = @At("HEAD"))
	private void seedhorizon$secondMonitor(CallbackInfo ci) {
		// Somebody may be playing on the first one.
		org.lwjgl.sdl.SDLHints.SDL_SetHint("SDL_WINDOW_ACTIVATE_WHEN_SHOWN", "0");
		org.lwjgl.sdl.SDLHints.SDL_SetHint("SDL_WINDOW_ACTIVATE_WHEN_RAISED", "0");
		SDLVideo.SDL_SetWindowSize(handle, FULL || BIG ? 2560 : 1600, FULL || BIG ? 1440 : 900);
		SDLVideo.SDL_SetWindowPosition(handle, 2560 + (FULL || BIG ? 0 : 200), FULL || BIG ? 0 : 200);
		// The whole second screen, like somebody who plays.
		if (FULL || BIG) SDLVideo.SDL_SetWindowBordered(handle, false);
	}
}
