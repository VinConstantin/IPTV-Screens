package io.github.vinconstantin.minecraftiptv.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;

class RelayTest {
	private static final int BLOCK = 30_000;

	private static final class RecordingViewer implements StreamRelay.Viewer {
		private final List<Byte> blocks = new ArrayList<>();
		private final List<Boolean> discontinuities = new ArrayList<>();

		@Override
		public void onData(byte[] data, boolean discontinuity) {
			blocks.add(data[0]);
			discontinuities.add(discontinuity);
		}

		@Override
		public void onStatus(StreamStatus status, String detail) {
		}
	}

	private static byte[] block(int value) {
		byte[] data = new byte[BLOCK];
		data[0] = (byte) value;
		return data;
	}

	@Test
	void newViewersReceiveTheRecentPast() {
		StreamRelay relay = StreamRelay.live("http://unused", "test");
		relay.publish(block(1));
		relay.publish(block(2));
		RecordingViewer viewer = new RecordingViewer();
		relay.addViewer("a", viewer);
		relay.publish(block(3));
		assertEquals(List.of((byte) 1, (byte) 2, (byte) 3), viewer.blocks);
		assertEquals(List.of(true, false, false), viewer.discontinuities);
	}

	@Test
	void slowViewersAreLimitedAndThenSkipAhead() {
		StreamRelay relay = StreamRelay.live("http://unused", "test");
		RecordingViewer slow = new RecordingViewer();
		relay.addViewer("slow", slow);

		// Much more than the ring can hold.
		for (int i = 0; i < 2000; i++) {
			relay.publish(block(i));
		}

		int limited = slow.blocks.size();
		assertTrue(limited * BLOCK < 3 * 1024 * 1024, "sent " + limited);
		relay.acknowledge("slow", limited * BLOCK);
		assertTrue(slow.blocks.size() > limited);
		assertTrue(slow.discontinuities.get(limited), "a gap must be flagged");
		assertFalse(slow.discontinuities.get(limited + 1));
	}

	@Test
	void findsPacketBoundaries() {
		byte[] data = new byte[188 * 6];

		for (int i = 57; i < data.length; i += 188) {
			data[i] = 0x47;
		}

		assertEquals(57, LiveSource.findSync(data, data.length));
		assertEquals(-1, LiveSource.findSync(new byte[188 * 6], 188 * 6));
	}

	@Test
	void parsesHlsPlaylists() throws Exception {
		LiveSource.HlsPlaylist master = LiveSource.HlsPlaylist.parse("""
				#EXTM3U
				#EXT-X-STREAM-INF:BANDWIDTH=1000000,CODECS="a,b"
				low.m3u8
				#EXT-X-STREAM-INF:BANDWIDTH=5000000
				high.m3u8
				#EXT-X-STREAM-INF:BANDWIDTH=50000000
				huge.m3u8
				""", "http://host/a/master.m3u8");
		assertEquals("http://host/a/high.m3u8", master.variantUrl());

		LiveSource.HlsPlaylist media = LiveSource.HlsPlaylist.parse("""
				#EXTM3U
				#EXT-X-TARGETDURATION:4
				#EXT-X-MEDIA-SEQUENCE:41
				#EXTINF:4,
				/x/41.ts
				#EXTINF:4,
				42.ts?token=1
				""", "http://host/a/media.m3u8");
		assertEquals(List.of("http://host/x/41.ts", "http://host/a/42.ts?token=1"), media.segments());
		assertEquals(43, media.endSequence());
		assertThrows(PlaylistException.class,
				() -> LiveSource.HlsPlaylist.parse("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n", "http://host/a"));
	}
}
