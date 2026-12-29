package dev.seedhorizon.mixin;

import dev.seedhorizon.Preview;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Comparator;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The blocks of each tree are put in order by height, with a general way that takes longer than growing the tree. */
@Mixin(TreeDecorator.Context.class)
public class TreeContextMixin {
	@Redirect(method = "<init>", require = 0, at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;sort(Ljava/util/Comparator;)V"))
	private void seedhorizon$byHeight(ObjectArrayList<?> list, Comparator<?> order) { Preview.byHeight(list, order); }
}
