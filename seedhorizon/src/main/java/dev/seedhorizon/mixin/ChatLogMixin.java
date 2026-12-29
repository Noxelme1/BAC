package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.seedhorizon.ServerSeed;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The game writes everything in the chat into its log, also the seed of a server that this mod or SeedCrackerX tells the player. */
@Mixin(ChatComponent.class)
public class ChatLogMixin {
	@ModifyExpressionValue(method = "logChatMessage", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;getString()Ljava/lang/String;"), require = 0)
	private String seedhorizon$noSeeds(String text) { return ServerSeed.withoutSeeds(text); }
}
