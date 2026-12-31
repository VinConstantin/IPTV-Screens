package io.github.vinconstantin.minecraftiptv.relay;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

/**
 * Reads a live channel, either a continuous MPEG-TS response or an HLS playlist of MPEG-TS segments,
 * and outputs blocks that always start on a TS packet boundary.
 */
public final class LiveSource implements StreamSource {
	static final int PACKET = 188;
	static final int BLOCK = PACKET * 170;
	private static final int MIN_BLOCK = PACKET * 64;
	private static final int SNIFF = PACKET * 5;
	private static final byte SYNC = 0x47;
	private static final int MAX_PLAYLIST_BYTES = 4 * 1024 * 1024;

	/** Finds where to connect, right before connecting. */
	public interface Address {
		String get() throws IOException;
	}

	private final Address address;
	private Consumer<byte[]> output;
	private volatile boolean closed;
	private volatile Http.Response current;

	LiveSource(Address address) {
		this.address = address;
	}

	@Override
	public void run(Consumer<byte[]> output) throws IOException {
		this.output = output;

		try (Http.Response response = open(address.get())) {
			PushbackInputStream in = new PushbackInputStream(response.body(), SNIFF);
			byte[] head = in.readNBytes(SNIFF);
			in.unread(head);

			if (new String(head, StandardCharsets.ISO_8859_1).stripLeading().startsWith("#EXTM3U")) {
				HlsPlaylist playlist = HlsPlaylist.parse(readText(in), response.url());
				response.close();
				runHls(playlist);
			} else if (head.length == 0) {
				throw new PlaylistException("The channel is offline (empty stream)");
			} else {
				copy(in);
			}
		} catch (IOException e) {
			if (!closed) {
				throw Http.sanitize(e);
			}
		}
	}

	private Http.Response open(String url) throws IOException {
		Http.Response response = Http.get(url);
		current = response;

		if (closed) {
			response.close();
			throw new PlaylistException("Closed");
		}

		return response;
	}

	private static String readText(InputStream in) throws IOException {
		byte[] bytes = in.readNBytes(MAX_PLAYLIST_BYTES);
		return new String(bytes, StandardCharsets.UTF_8);
	}

	private void copy(InputStream in) throws IOException {
		byte[] buffer = new byte[BLOCK];
		int filled = 0;
		boolean synced = false;
		int skipped = 0;

		while (!closed) {
			int read = in.read(buffer, filled, buffer.length - filled);

			if (read < 0) {
				emit(buffer, filled - filled % PACKET);
				return;
			}

			filled += read;

			if (synced && !aligned(buffer, filled)) {
				synced = false;
			}

			if (!synced && filled >= SNIFF) {
				int offset = findSync(buffer, filled);
				int drop = offset < 0 ? filled - SNIFF + 1 : offset;
				System.arraycopy(buffer, drop, buffer, 0, filled - drop);
				filled -= drop;
				skipped += drop;
				synced = offset >= 0;

				if (skipped > 1024 * 1024) {
					throw new PlaylistException("Unsupported stream format (only MPEG-TS and HLS are supported)");
				}
			}

			if (synced && filled >= MIN_BLOCK) {
				int length = filled - filled % PACKET;
				emit(buffer, length);
				System.arraycopy(buffer, length, buffer, 0, filled - length);
				filled -= length;
				skipped = 0;
			}
		}
	}

	private void emit(byte[] buffer, int length) {
		if (length > 0 && !closed) {
			output.accept(Arrays.copyOf(buffer, length));
		}
	}

	private static boolean aligned(byte[] buffer, int length) {
		for (int i = 0; i < length; i += PACKET) {
			if (buffer[i] != SYNC) {
				return false;
			}
		}

		return true;
	}

	/** Finds an offset from which every whole packet of the sniffing window starts with the sync byte. */
	static int findSync(byte[] buffer, int length) {
		for (int offset = 0; offset < PACKET && offset + 3 * PACKET < length; offset++) {
			boolean match = true;

			for (int i = offset; i < length && match; i += PACKET) {
				match = buffer[i] == SYNC;
			}

			if (match) {
				return offset;
			}
		}

		return -1;
	}

	private void runHls(HlsPlaylist first) throws IOException {
		HlsPlaylist playlist = first;

		if (playlist.variantUrl() != null) {
			playlist = fetchPlaylist(playlist.variantUrl());

			if (playlist.variantUrl() != null) {
				throw new PlaylistException("Unsupported nested HLS playlist");
			}
		}

		// Start close to the live edge.
		long next = playlist.ended() ? playlist.firstSequence() : Math.max(playlist.firstSequence(), playlist.endSequence() - 3);
		long lastProgress = System.nanoTime();

		while (!closed) {
			if (next > playlist.endSequence() + 1 || next < playlist.firstSequence()) {
				// The server restarted its numbering, or we fell behind the live window.
				next = Math.max(playlist.firstSequence(), playlist.endSequence() - 3);
			}

			while (next < playlist.endSequence() && !closed) {
				String segment = playlist.segments().get((int) (next - playlist.firstSequence()));

				try (Http.Response response = open(segment)) {
					copy(response.body());
				}

				next++;
				lastProgress = System.nanoTime();
			}

			if (playlist.ended()) {
				return;
			}

			if (System.nanoTime() - lastProgress > 30_000_000_000L) {
				throw new PlaylistException("The channel stopped sending video");
			}

			sleep(Math.clamp((long) (playlist.targetDuration() * 500), 500L, 5000L));

			if (!closed) {
				playlist = fetchPlaylist(playlist.url());
			}
		}
	}

	private HlsPlaylist fetchPlaylist(String url) throws IOException {
		try (Http.Response response = open(url)) {
			return HlsPlaylist.parse(readText(response.body()), response.url());
		}
	}

	private static void sleep(long millis) throws PlaylistException {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new PlaylistException("Closed");
		}
	}

	@Override
	public void close() {
		closed = true;
		Http.Response response = current;

		if (response != null) {
			response.close();
		}
	}

	/** @param variantUrl for a master playlist, the best variant; otherwise null */
	record HlsPlaylist(String url, String variantUrl, List<String> segments, long firstSequence, double targetDuration, boolean ended) {
		private static final int MAX_BANDWIDTH = 8_000_000;

		long endSequence() {
			return firstSequence + segments.size();
		}

		static HlsPlaylist parse(String text, String url) throws IOException {
			URI base = URI.create(url);
			List<String> segments = new ArrayList<>();
			long firstSequence = 0;
			double targetDuration = 6;
			boolean ended = false;
			long pendingBandwidth = -1;
			long bestBandwidth = -1;
			String best = null;

			try (BufferedReader reader = new BufferedReader(new StringReader(text))) {
				String line;

				while ((line = reader.readLine()) != null) {
					line = line.strip();

					if (line.startsWith("#EXT-X-STREAM-INF:")) {
						pendingBandwidth = bandwidth(line);
					} else if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
						firstSequence = (long) number(line);
					} else if (line.startsWith("#EXT-X-TARGETDURATION:")) {
						targetDuration = number(line);
					} else if (line.startsWith("#EXT-X-ENDLIST")) {
						ended = true;
					} else if (line.startsWith("#EXT-X-KEY:") && !line.contains("METHOD=NONE")) {
						throw new PlaylistException("Encrypted HLS channels are not supported");
					} else if (line.startsWith("#EXT-X-MAP:")) {
						throw new PlaylistException("Fragmented MP4 HLS channels are not supported");
					} else if (!line.isEmpty() && !line.startsWith("#")) {
						String target = Http.resolve(base, line).toString();

						if (pendingBandwidth >= 0) {
							// Highest quality within a reasonable bandwidth, else the lightest one.
							boolean fits = pendingBandwidth <= MAX_BANDWIDTH;
							boolean bestFits = bestBandwidth <= MAX_BANDWIDTH;

							if (best == null || (fits ? !bestFits || pendingBandwidth > bestBandwidth : !bestFits && pendingBandwidth < bestBandwidth)) {
								best = target;
								bestBandwidth = pendingBandwidth;
							}

							pendingBandwidth = -1;
						} else {
							segments.add(target);
						}
					}
				}
			}

			return new HlsPlaylist(url, best, segments, firstSequence, targetDuration, ended);
		}

		private static long bandwidth(String line) {
			for (String attribute : line.substring(line.indexOf(':') + 1).split(",")) {
				if (attribute.strip().startsWith("BANDWIDTH=")) {
					try {
						return Long.parseLong(attribute.strip().substring("BANDWIDTH=".length()));
					} catch (NumberFormatException e) {
						return 0;
					}
				}
			}

			return 0;
		}

		private static double number(String line) throws PlaylistException {
			try {
				return Double.parseDouble(line.substring(line.indexOf(':') + 1).strip());
			} catch (NumberFormatException e) {
				throw new PlaylistException("Invalid HLS playlist");
			}
		}
	}
}
