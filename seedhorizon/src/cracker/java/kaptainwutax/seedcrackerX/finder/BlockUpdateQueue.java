package kaptainwutax.seedcrackerX.finder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;

/**
 * The original makes a server that hides blocks tell them, by sending it up to 100 made-up digging messages per second. Servers may
 * throw a player out for that. This one never sends anything and works with what the server has shown.
 */
public class BlockUpdateQueue {
	private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(64), r -> {
		var t = new Thread(r, "SeedCracker dungeons");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	}, new ThreadPoolExecutor.DiscardPolicy());

	private final Set<BlockPos> alreadyChecked = Collections.synchronizedSet(new HashSet<>());

	/** then: what to do when the blocks are known. */
	public boolean add(ArrayList<BlockPos> blocks, BlockPos origin, Thread then) {
		if (!alreadyChecked.add(origin.immutable())) return false;
		WORKER.execute(then);
		return true;
	}

	public void tick() {}
}
