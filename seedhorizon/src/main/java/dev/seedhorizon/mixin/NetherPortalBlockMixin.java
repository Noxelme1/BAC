package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.seedhorizon.Portals;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets the player walk through a portal whose other side is on screen, without waiting in it. */
@Mixin(NetherPortalBlock.class)
public class NetherPortalBlockMixin {
	@ModifyReturnValue(method = "getPortalTransitionTime", at = @At("RETURN"))
	private int seedhorizon$atOnce(int ticks, ServerLevel level, Entity who) { return Portals.wait(ticks, level, who); }

	@ModifyReturnValue(method = "getPortalDestination", at = @At("RETURN"))
	private TeleportTransition seedhorizon$exactly(TeleportTransition t, ServerLevel level, Entity who, BlockPos pos) { return Portals.arrive(level, who, pos, t); }
}
