package io.github.vinconstantin.minecraftiptv.relay;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/**
 * Minimal HTTP GET with read timeouts and redirects between http and https.
 * Exceptions thrown from here never mention the URL, since it usually contains credentials.
 */
public final class Http {
	private static final int CONNECT_TIMEOUT_MS = 10_000;
	private static final int READ_TIMEOUT_MS = 20_000;
	private static final int MAX_REDIRECTS = 8;

	private Http() {
	}

	/** @param url the final URL, after redirects */
	public record Response(HttpURLConnection connection, InputStream body, String url) implements AutoCloseable {
		public InputStream limitedBody(long maxBytes) {
			return new FilterInputStream(body) {
				private long remaining = maxBytes;

				@Override
				public int read() throws IOException {
					int value = super.read();

					if (value >= 0) {
						count(1);
					}

					return value;
				}

				@Override
				public int read(byte[] buffer, int offset, int length) throws IOException {
					int read = super.read(buffer, offset, length);

					if (read > 0) {
						count(read);
					}

					return read;
				}

				private void count(int bytes) throws IOException {
					remaining -= bytes;

					if (remaining < 0) {
						throw new PlaylistException("The answer of the server is too large");
					}
				}
			};
		}

		@Override
		public void close() {
			// Closing the body would first try to drain an endless stream.
			connection.disconnect();
		}
	}

	public static Response get(String url) throws IOException {
		return get(url, -1, -1);
	}

	/**
	 * @param rangeStart first byte to request, or negative for a plain request
	 * @param rangeEnd last byte to request, or negative for all of them
	 */
	static Response get(String url, long rangeStart, long rangeEnd) throws IOException {
		URI uri = toUri(url);

		for (int i = 0; i <= MAX_REDIRECTS; i++) {
			HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
			connection.setInstanceFollowRedirects(false);
			connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
			connection.setReadTimeout(READ_TIMEOUT_MS);
			connection.setUseCaches(false);
			connection.setRequestProperty("User-Agent", "MinecraftIPTV/1.0");
			connection.setRequestProperty("Accept", "*/*");
			if (rangeStart >= 0) {
				connection.setRequestProperty("Range", "bytes=" + rangeStart + "-" + (rangeEnd < 0 ? "" : rangeEnd));
			}

			boolean success = false;

			try {
				int status = connection.getResponseCode();

				if (status >= 300 && status < 400) {
					String location = connection.getHeaderField("Location");

					if (location == null) {
						throw new PlaylistException("The server sent an invalid redirect");
					}

					uri = resolve(uri, location);
					continue;
				}

				if (status != HttpURLConnection.HTTP_OK && !(rangeStart >= 0 && status == HttpURLConnection.HTTP_PARTIAL)) {
					throw new PlaylistException("The server answered HTTP " + status, status);
				}

				Response response = new Response(connection, connection.getInputStream(), uri.toString());
				success = true;
				return response;
			} catch (IOException e) {
				throw sanitize(e);
			} finally {
				if (!success) {
					connection.disconnect();
				}
			}
		}

		throw new PlaylistException("The server redirected too many times");
	}

	static URI resolve(URI base, String reference) throws PlaylistException {
		try {
			return toUri(base.resolve(reference.strip().replace(" ", "%20")).toString());
		} catch (IllegalArgumentException e) {
			throw new PlaylistException("The server sent an invalid address");
		}
	}

	private static URI toUri(String url) throws PlaylistException {
		try {
			URI uri = URI.create(url);

			if (("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null) {
				return uri;
			}
		} catch (IllegalArgumentException e) {
			// Reported below.
		}

		throw new PlaylistException("The server uses an unsupported address");
	}

	public static PlaylistException sanitize(IOException e) {
		return switch (e) {
			case PlaylistException known -> known;
			case UnknownHostException ignored -> new PlaylistException("Unknown server address");
			case SocketTimeoutException ignored -> new PlaylistException("The server timed out");
			case ConnectException ignored -> new PlaylistException("Could not connect to the server");
			default -> new PlaylistException("Connection to the server failed (" + e.getClass().getSimpleName() + ")");
		};
	}
}
