package io.github.vinconstantin.minecraftiptv.relay;

import java.io.IOException;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/** Random access to a file over HTTP, using one connection at a time. */
final class HttpFile implements AutoCloseable {
	/** Shorter jumps are read through instead of opening another connection. */
	private static final int MAX_SKIP = 512 * 1024;
	private static final int MAX_ATTEMPTS = 4;

	private final String url;
	/** How much to ask for at once, or 0 for everything. */
	private final int pieceSize;
	/** Where the current response ends, or negative when it goes to the end of the file. */
	private long pieceEnd = -1;
	private Http.Response response;
	private long position;
	private long size = -1;
	private boolean seekable;
	private volatile boolean closed;
	private volatile Http.Response toDisconnect;

	HttpFile(String url, int pieceSize) throws IOException {
		this.url = url;
		this.pieceSize = pieceSize;
		connect();
	}

	private void connect() throws IOException {
		disconnect();

		if (closed) {
			throw new PlaylistException("Closed");
		}

		Http.Response opened = Http.get(url, position, pieceSize > 0 ? position + pieceSize - 1 : -1);
		boolean partial = opened.connection().getHeaderField("Content-Range") != null;

		if (partial) {
			String range = opened.connection().getHeaderField("Content-Range");
			seekable = true;
			pieceEnd = pieceSize > 0 ? position + pieceSize : -1;

			try {
				size = Long.parseLong(range.substring(range.lastIndexOf('/') + 1).strip());
			} catch (NumberFormatException e) {
				size = -1;
			}
		} else {
			if (position > 0) {
				opened.close();
				throw new PlaylistException("The server does not allow jumping inside this video");
			}

			size = opened.connection().getContentLengthLong();
		}

		response = opened;
		toDisconnect = opened;

		if (closed) {
			disconnect();
			throw new PlaylistException("Closed");
		}
	}

	private void disconnect() {
		if (response != null) {
			response.close();
			response = null;
		}
	}

	/** Reading its end lets the next piece use the same connection. */
	private void finishPiece() throws IOException {
		if (response.body().read() >= 0) {
			disconnect();
		}

		response = null;
	}

	/** Returns -1 at the end of the file. Reconnects by itself when the connection drops. */
	int read(byte[] buffer, int length) throws IOException {
		if (size >= 0 && position >= size) {
			return -1;
		}

		for (int attempt = 1;; attempt++) {
			try {
				if (response != null && pieceEnd >= 0 && position >= pieceEnd) {
					finishPiece();
				}

				if (response == null) {
					connect();
				}

				int read = response.body().read(buffer, 0, length);

				if (read > 0) {
					position += read;
					return read;
				} else if (size < 0) {
					return -1;
				}

				throw new PlaylistException("The server interrupted the video");
			} catch (IOException e) {
				disconnect();

				if (closed || !seekable || attempt >= MAX_ATTEMPTS) {
					throw Http.sanitize(e);
				}

				pause(attempt * 500L);
			}
		}
	}

	private static void pause(long millis) throws PlaylistException {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new PlaylistException("Closed");
		}
	}

	/** Moves to an absolute position; the connection is only reopened by the next read. */
	void seek(long target) throws IOException {
		if (target == position) {
			return;
		}

		if (target > position && target - position <= MAX_SKIP && response != null) {
			byte[] skipped = new byte[16 * 1024];

			while (position < target) {
				if (read(skipped, (int) Math.min(skipped.length, target - position)) < 0) {
					break;
				}
			}

			return;
		}

		if (!seekable) {
			throw new PlaylistException("The server does not allow jumping inside this video");
		}

		disconnect();
		position = target;
	}

	long position() {
		return position;
	}

	/** Negative when unknown. */
	long size() {
		return size;
	}

	boolean isSeekable() {
		return seekable;
	}

	/** Can be called from any thread. */
	@Override
	public void close() {
		closed = true;
		Http.Response current = toDisconnect;

		if (current != null) {
			current.close();
		}
	}
}
