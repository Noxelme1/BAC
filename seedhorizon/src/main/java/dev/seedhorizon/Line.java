package dev.seedhorizon;

import java.util.AbstractQueue;
import java.util.Collection;
import java.util.Iterator;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Work in order of importance. The usual queue has a lock, and the workers have the lowest priority: when one of them is
 * set aside while holding it on a busy computer, the whole game stands still until it gets its turn again. This one has
 * none. No two entries may count as equal.
 */
final class Line extends AbstractQueue<Runnable> implements BlockingQueue<Runnable> {
	private final ConcurrentSkipListSet<Runnable> entries = new ConcurrentSkipListSet<>();
	/** One for each entry nobody has a claim to. */
	private final Semaphore free = new Semaphore(0);

	private Runnable first() {
		Runnable r;
		// There is one for whoever got here, at most it is not visible yet.
		while ((r = entries.pollFirst()) == null) Thread.onSpinWait();
		return r;
	}

	@Override public boolean offer(Runnable r) {
		if (!entries.add(r)) throw new IllegalStateException("twice in line");
		free.release();
		return true;
	}
	@Override public Runnable poll() { return free.tryAcquire() ? first() : null; }
	@Override public Runnable poll(long time, TimeUnit unit) throws InterruptedException { return free.tryAcquire(time, unit) ? first() : null; }
	@Override public Runnable take() throws InterruptedException {
		free.acquire();
		return first();
	}
	@Override public boolean remove(Object o) {
		if (!free.tryAcquire()) return false;
		if (entries.remove(o)) return true;
		free.release();
		return false;
	}
	@Override public int drainTo(Collection<? super Runnable> to) { return drainTo(to, Integer.MAX_VALUE); }
	@Override public int drainTo(Collection<? super Runnable> to, int most) {
		int n = 0;
		for (Runnable r; n < most && (r = poll()) != null; n++) to.add(r);
		return n;
	}
	@Override public int size() { return free.availablePermits(); }
	@Override public Iterator<Runnable> iterator() { return entries.iterator(); }
	@Override public Runnable peek() {
		var i = entries.iterator();
		return i.hasNext() ? i.next() : null;
	}
	@Override public boolean offer(Runnable r, long time, TimeUnit unit) { return offer(r); }
	@Override public void put(Runnable r) { offer(r); }
	@Override public int remainingCapacity() { return Integer.MAX_VALUE; }
}
