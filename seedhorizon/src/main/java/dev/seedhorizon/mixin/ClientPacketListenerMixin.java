package dev.seedhorizon.mixin;

import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Shadow;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.seedhorizon.PortalRenderer;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No loading screen when the other dimension could already be seen through the portal. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin implements PortalRenderer.Loads {
	@Shadow private LevelLoadTracker levelLoadTracker;
	@Shadow private void notifyPlayerLoaded() {}
	@Shadow public abstract boolean hasClientLoaded();

	@Override public void seedhorizon$loaded(LocalPlayer p) {
		if (levelLoadTracker == null || hasClientLoaded() || !PortalRenderer.mayGo(p)) return;
		notifyPlayerLoaded();
		levelLoadTracker = null;
	}

	@Inject(method = "handleRespawn", at = @At("RETURN"))
	private void seedhorizon$place(CallbackInfo ci) { PortalRenderer.place(Minecraft.getInstance().player); }

	@WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;setValuesFromPositionPacket(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;Lnet/minecraft/world/entity/Entity;Z)Z"))
	private boolean seedhorizon$walkOn(PositionMoveRotation change, Set<Relative> relatives, Entity who, boolean smooth, Operation<Boolean> set) {
		return PortalRenderer.walksOn(who, change.position(), relatives.contains(Relative.X) || relatives.contains(Relative.Z)) || set.call(change, relatives, who, smooth);
	}

	@WrapWithCondition(method = "startWaitingForNewLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;setScreenAndShow(Lnet/minecraft/client/gui/screens/Screen;)V"))
	private boolean seedhorizon$seamless(Minecraft mc, Screen screen, @Local(argsOnly = true) ClientLevel level) { return !PortalRenderer.arrive(level); }
}
