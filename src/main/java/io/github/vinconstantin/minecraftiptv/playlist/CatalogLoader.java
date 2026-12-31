package io.github.vinconstantin.minecraftiptv.playlist;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Opens catalogs in the background and remembers them for a while. */
public final class CatalogLoader {
	private static final long MAX_AGE_NANOS = TimeUnit.HOURS.toNanos(6);

	private record Entry(CompletableFuture<Catalog> future, long createdAt) {
	}

	private final Executor executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("iptv-catalog-", 0).factory());
	private final Map<PlaylistSource, Entry> cache = new ConcurrentHashMap<>();

	public CompletableFuture<Catalog> load(PlaylistSource source) {
		if (source.equals(PlaylistSource.YOUTUBE)) {
			return CompletableFuture.failedFuture(new PlaylistException("This screen has no playlist, only YouTube. Add one with /iptv <server> <username> <password>"));
		}

		return cache.compute(source, (key, old) -> {
			if (old != null && !old.future.isCompletedExceptionally() && System.nanoTime() - old.createdAt < MAX_AGE_NANOS) {
				return old;
			}

			return new Entry(CompletableFuture.supplyAsync(() -> {
				try {
					return Catalog.open(key, executor);
				} catch (IOException e) {
					throw new CompletionException(e);
				}
			}, executor), System.nanoTime());
		}).future;
	}

	/** Forces the next {@link #load} to download everything again. */
	public void forget(PlaylistSource source) {
		cache.remove(source);
	}

	/** A message that can be shown to players. */
	public static String describe(Throwable error) {
		Throwable cause = error;

		while (cause instanceof CompletionException && cause.getCause() != null) {
			cause = cause.getCause();
		}

		return cause instanceof PlaylistException ? cause.getMessage() : "Unexpected error (" + cause.getClass().getSimpleName() + ")";
	}
}
