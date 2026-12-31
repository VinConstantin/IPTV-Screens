package io.github.vinconstantin.minecraftiptv.relay;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/**
 * One upstream connection, shared by any number of viewers.
 *
 * <p>The last seconds are kept in a ring so new viewers start instantly. Every viewer has its own position in
 * the ring and may only have a limited number of unacknowledged bytes in flight: a slow client never makes the
 * server buffer without bound, it skips ahead instead (its next block is flagged as a discontinuity).
 */
public final class StreamRelay implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("MinecraftIPTV/Relay");
	private static final int RING_BYTES = 24 * 1024 * 1024;
	private static final int WINDOW_BYTES = 2 * 1024 * 1024;
	/** How far behind the live edge new viewers start. */
	private static final long PREROLL_NANOS = 8_000_000_000L;
	private static final int PREROLL_BYTES = 12 * 1024 * 1024;
	private static final long MAX_BACKOFF_MS = 15_000;
	private static final long MAX_DISCONNECT_NANOS = 5_000_000_000L;
	private static final long DISCONNECT_GRACE_MS = 400;

	/** Callbacks run while the relay is locked: they must not block. */
	public interface Viewer {
		void onData(byte[] data, boolean discontinuity);

		void onStatus(StreamStatus status, String detail);
	}

	private record Block(byte[] data, boolean discontinuity, long time) {
	}

	private static final class Cursor {
		private final Viewer viewer;
		private long next;
		private int inFlight;
		private boolean gap = true;

		private Cursor(Viewer viewer) {
			this.viewer = viewer;
		}
	}

	private final Supplier<StreamSource> sources;
	private final Runnable onEnded;
	private final String label;
	private final ArrayDeque<Block> ring = new ArrayDeque<>();
	private final Map<Object, Cursor> cursors = new HashMap<>();
	private long firstSequence;
	private int ringBytes;
	private boolean discontinuity = true;
	private StreamStatus status = StreamStatus.CONNECTING;
	private String detail = "";
	private long idleSince = System.nanoTime();
	private boolean closed;
	private StreamSource reader;
	private Thread thread;

	private StreamRelay(Supplier<StreamSource> sources, Runnable onEnded, String label) {
		this.sources = sources;
		this.onEnded = onEnded;
		this.label = label;
	}

	/** A channel: reconnects forever. */
	public static StreamRelay live(String url, String label) {
		return live(() -> url, label);
	}

	public static StreamRelay live(LiveSource.Address address, String label) {
		return new StreamRelay(() -> new LiveSource(address), null, label);
	}

	/** A movie or an episode, continuing from the position of the session. @param onEnded called from another thread */
	public static StreamRelay file(String url, String label, FileSession session, Runnable onEnded) {
		return file(() -> MediaFiles.single(url), label, session, onEnded);
	}

	public static StreamRelay file(MediaFiles.Locator locator, String label, FileSession session, Runnable onEnded) {
		return new StreamRelay(() -> new FileSource(locator, session), onEnded, label);
	}

	/** @param previous closed relays of the same account, whose connections must end before this one opens */
	public synchronized void start(List<StreamRelay> previous) {
		if (thread == null && !closed) {
			thread = Thread.ofPlatform().daemon().name("iptv-relay").start(() -> {
				awaitDisconnected(previous);
				run();
			});
		}
	}

	/** Whether this relay still has, or may still open, a connection. */
	public synchronized boolean isRunning() {
		return thread != null && thread.isAlive();
	}

	private static void awaitDisconnected(List<StreamRelay> relays) {
		long deadline = System.nanoTime() + MAX_DISCONNECT_NANOS;
		boolean waited = false;

		try {
			while (relays.stream().anyMatch(StreamRelay::isRunning) && System.nanoTime() < deadline) {
				waited = true;
				Thread.sleep(10);
			}

			if (waited) {
				// The provider also needs a moment to notice.
				Thread.sleep(DISCONNECT_GRACE_MS);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void run() {
		long backoff = 1000;
		LOGGER.info("Opening '{}'", label);

		while (true) {
			StreamSource attempt;
			long startSequence;

			synchronized (this) {
				if (closed) {
					break;
				}

				attempt = sources.get();
				reader = attempt;
				discontinuity = true;
				startSequence = firstSequence + ring.size();
			}

			String problem = "The channel ended";
			boolean finished = false;

			try {
				attempt.run(this::publish);
				finished = onEnded != null;
			} catch (PlaylistException e) {
				problem = e.getMessage();
			} catch (Exception e) {
				problem = "Unexpected error (" + e.getClass().getSimpleName() + ")";
				LOGGER.error("Relay of '{}' failed", label, e);
			} finally {
				attempt.close();
			}

			synchronized (this) {
				if (closed) {
					break;
				}

				if (finished) {
					onEnded.run();
					break;
				}

				if (firstSequence + ring.size() > startSequence) {
					backoff = 1000;
				}

				LOGGER.warn("'{}' interrupted: {}. Retrying in {} ms", label, problem, backoff);
				setStatus(StreamStatus.FAILED, problem);

				try {
					wait(backoff);
				} catch (InterruptedException e) {
					break;
				}

				backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
			}
		}

		LOGGER.info("Closed '{}'", label);
	}

	synchronized void publish(byte[] data) {
		if (closed) {
			return;
		}

		ring.addLast(new Block(data, discontinuity, System.nanoTime()));
		ringBytes += data.length;
		discontinuity = false;

		while (ringBytes > RING_BYTES) {
			ringBytes -= ring.removeFirst().data.length;
			firstSequence++;
		}

		if (status != StreamStatus.LIVE) {
			setStatus(StreamStatus.LIVE, "");
		}

		cursors.values().forEach(this::pump);
	}

	private void setStatus(StreamStatus status, String detail) {
		this.status = status;
		this.detail = detail;
		cursors.values().forEach(cursor -> cursor.viewer.onStatus(status, detail));
	}

	public synchronized void addViewer(Object key, Viewer viewer) {
		Cursor cursor = new Cursor(viewer);
		cursor.next = startSequence();
		cursors.put(key, cursor);
		viewer.onStatus(status, detail);
		pump(cursor);
	}

	public synchronized void removeViewer(Object key) {
		if (cursors.remove(key) != null && cursors.isEmpty()) {
			idleSince = System.nanoTime();
		}
	}

	public synchronized void acknowledge(Object key, int bytes) {
		Cursor cursor = cursors.get(key);

		if (cursor != null && bytes > 0) {
			cursor.inFlight = Math.max(0, cursor.inFlight - bytes);
			pump(cursor);
		}
	}

	private long startSequence() {
		long now = System.nanoTime();
		long sequence = firstSequence + ring.size();
		int bytes = 0;

		for (var it = ring.descendingIterator(); it.hasNext();) {
			Block block = it.next();
			bytes += block.data.length;

			if (now - block.time > PREROLL_NANOS || bytes > PREROLL_BYTES) {
				break;
			}

			sequence--;

			if (block.discontinuity) {
				break;
			}
		}

		return sequence;
	}

	private void pump(Cursor cursor) {
		if (cursor.next < firstSequence) {
			cursor.next = startSequence();
			cursor.gap = true;
		}

		int available = (int) (firstSequence + ring.size() - cursor.next);

		if (available == 0 || cursor.inFlight >= WINDOW_BYTES) {
			return;
		}

		// Viewers are nearly always close to the end, so walk backwards to the first unsent block.
		ArrayDeque<Block> pending = new ArrayDeque<>(available);

		for (var it = ring.descendingIterator(); pending.size() < available;) {
			pending.addFirst(it.next());
		}

		for (Block block : pending) {
			if (cursor.inFlight >= WINDOW_BYTES) {
				break;
			}

			cursor.inFlight += block.data.length;
			cursor.next++;
			cursor.viewer.onData(block.data, block.discontinuity || cursor.gap);
			cursor.gap = false;
		}
	}

	public synchronized boolean hasViewers() {
		return !cursors.isEmpty();
	}

	/** How long nobody has been watching. */
	public synchronized long idleNanos() {
		return cursors.isEmpty() ? System.nanoTime() - idleSince : 0;
	}

	@Override
	public void close() {
		StreamSource toClose;

		synchronized (this) {
			closed = true;
			toClose = reader;
			cursors.clear();
			ring.clear();
			ringBytes = 0;
			notifyAll();
		}

		if (toClose != null) {
			// Disconnecting can wait on the socket: do not make the server thread pay for it.
			Thread.ofVirtual().start(toClose::close);
		}
	}
}
