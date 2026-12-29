package dev.seedhorizon.mixin;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.Inject;
import dev.seedhorizon.compat.IrisCompat;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.seedhorizon.compat.IrisPortal;
import dev.seedhorizon.compat.IrisFar;
import dev.seedhorizon.compat.IrisPull;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import net.irisshaders.iris.backend.RenderBackend;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.pipeline.programs.ShaderLoadingMap;
import net.irisshaders.iris.pipeline.programs.ShaderMap;
import net.irisshaders.iris.pipeline.programs.ShaderSupplier;
import net.irisshaders.iris.pipeline.transform.Patch;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramFallbackResolver;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** The shaders for the world behind a portal compile while the game goes on. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public class IrisPipelineMixin {
	@Shadow @Final private ProgramFallbackResolver resolver;
	@Shadow @Final private Set<ExtendedShader> loadedShaders;

	@Shadow private ShaderSupplier createShader(String name, Optional<ProgramSource> source, ShaderKey key, Patch patch) throws java.io.IOException { throw new AssertionError(); }

	/** Right after Iris has set up its own, as everything that it still does to all of them has to happen to these, too. */
	@WrapOperation(method = "<init>", at = @At(value = "NEW", target = "net/irisshaders/iris/pipeline/programs/ShaderMap"), require = 0)
	private ShaderMap seedhorizon$pull(ShaderLoadingMap loading, Function<ShaderSupplier, Boolean> skip, Consumer<ExtendedShader> made, Operation<ShaderMap> original) {
		var map = original.call(loading, skip, made);
		IrisPull.make(this, (name, key) -> {
			var program = resolver.resolve(key == ShaderKey.TERRAIN_TRANSLUCENT ? key.getProgram() : ProgramId.DhTerrain);
			if (program.isEmpty()) return null;
			if (key != ShaderKey.TERRAIN_TRANSLUCENT) program = Optional.of(IrisFar.adapt(program.get(), key == ShaderKey.TERRAIN_CUTOUT));
			var shader = createShader(name, program, key, Patch.VANILLA).shader().get();
			loadedShaders.add(shader);
			return shader;
		}, (name, key) -> {
			var shader = createShader(name, resolver.resolve(key.getProgram()), key, Patch.VANILLA).shader().get();
			loadedShaders.add(shader);
			return shader;
		});
		return map;
	}

	@Inject(method = "<init>", at = @At("RETURN"), require = 0)
	private void seedhorizon$bends(CallbackInfo ci) { IrisCompat.built(this); }

	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/backend/RenderBackend;finishCompilation()V", ordinal = 0), require = 0)
	private void seedhorizon$later(RenderBackend backend, Operation<Void> wait) { if (IrisFar.ON || !IrisPortal.later()) wait.call(backend); }
}
