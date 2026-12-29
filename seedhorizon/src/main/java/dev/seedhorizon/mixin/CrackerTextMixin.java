package dev.seedhorizon.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * SeedCrackerX fills in its texts in a way that fails, or takes all the memory, if the text asks for something odd. Texts can come from the
 * resource pack of a server, so one that asks for other things than the original is not used.
 */
@Pseudo
@Mixin(targets = "kaptainwutax.seedcrackerX.util.Log", remap = false)
public class CrackerTextMixin {
	@Unique private static Map<String, String> seedhorizon$own;

	@ModifyReturnValue(method = "translate", at = @At("RETURN"))
	private static String seedhorizon$safe(String text, String key) {
		if (seedhorizon$own == null) {
			try (var in = new InputStreamReader(CrackerTextMixin.class.getResourceAsStream("/assets/seedcrackerx/lang/en_us.json"), StandardCharsets.UTF_8)) {
				var all = new java.util.HashMap<String, String>();
				com.google.gson.JsonParser.parseReader(in).getAsJsonObject().entrySet().forEach(e -> all.put(e.getKey(), e.getValue().getAsString()));
				seedhorizon$own = all;
			} catch (java.io.IOException | RuntimeException e) {
				seedhorizon$own = Map.of();
			}
		}
		String own = seedhorizon$own.getOrDefault(key, key);
		return seedhorizon$asks(text).equals(seedhorizon$asks(own)) ? text : own;
	}

	/** Everything in it that gets replaced. */
	@Unique private static String seedhorizon$asks(String text) {
		return text.replace("%s", "\1").replace("${SEED}", "\2").replaceAll("[^\1\2%]", "");
	}
}
