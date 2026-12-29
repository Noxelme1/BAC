package dev.seedhorizon.mixin;

import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;
import net.minecraft.util.ThreadingDetector;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Every 16 blocks of every loaded chunk have two of these, each with two locks of its own: with many chunks tens of megabytes, only to
 * notice when two threads write at once. Remembering who is writing notices that as well.
 */
@Mixin(ThreadingDetector.class)
public class ThreadingDetectorMixin {
	@Shadow @Final private String name;
	/** Nobody uses these any more, so one for all will do. */
	@Unique private static final Semaphore seedhorizon$UNUSED = new Semaphore(1);
	@Unique private static final ReentrantLock seedhorizon$UNUSED_LOCK = new ReentrantLock();
	@Unique private volatile Thread seedhorizon$writer;

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "(I)Ljava/util/concurrent/Semaphore;"))
	private Semaphore seedhorizon$none(int permits) { return seedhorizon$UNUSED; }

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/concurrent/locks/ReentrantLock;"))
	private ReentrantLock seedhorizon$none() { return seedhorizon$UNUSED_LOCK; }

	@Inject(method = "checkAndLock", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$begin(CallbackInfo ci) {
		var other = seedhorizon$writer;
		if (other != null) throw ThreadingDetector.makeThreadingException(name, other);
		seedhorizon$writer = Thread.currentThread();
		ci.cancel();
	}

	@Inject(method = "checkAndUnlock", at = @At("HEAD"), cancellable = true)
	private void seedhorizon$end(CallbackInfo ci) {
		seedhorizon$writer = null;
		ci.cancel();
	}
}
