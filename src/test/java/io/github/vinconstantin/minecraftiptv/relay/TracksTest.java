package io.github.vinconstantin.minecraftiptv.relay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.vinconstantin.minecraftiptv.relay.MediaTracks.Choice;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks.Track;

class TracksTest {
	private static final List<Track> TRACKS = List.of(new Track("eng", ""), new Track("fre", "VFF"), new Track("fre", "VFQ"), new Track("und", ""));

	@Test
	void findsTheSameLanguageInTheNextVideo() {
		Choice quebec = Choice.of(TRACKS, 2);
		assertEquals(2, quebec.find(TRACKS));
		assertEquals(0, quebec.find(List.of(new Track("fre", "VFQ"), new Track("fre", "VFF"), new Track("eng", ""))), "the title matters more than the position");
		assertEquals(1, quebec.find(List.of(new Track("eng", ""), new Track("fre", ""))));
		assertEquals(-1, quebec.find(List.of(new Track("eng", ""))));
		assertEquals(3, Choice.of(TRACKS, 3).find(TRACKS), "tracks without a language can be chosen");
	}

	@Test
	void subtitlesSurviveTheTrip() throws IOException {
		SubtitleCue text = SubtitleCue.decode(SubtitleCue.ofText(2500, "Ça va ?\nOui").encode());
		assertEquals("Ça va ?\nOui", text.text());
		assertEquals(2500, text.duration());

		SubtitleCue picture = SubtitleCue.decode(new SubtitleCue(0, "", 1920, 1080, 10, 900, 300, 50, new byte[] {1, 2, 3}).encode());
		assertEquals(900, picture.y());
		assertArrayEquals(new byte[] {1, 2, 3}, picture.picture());
		assertTrue(SubtitleCue.decode(SubtitleCue.ofText(0, "").encode()).isClear());

		byte[] damaged = SubtitleCue.ofText(1, "text").encode();
		assertThrows(IOException.class, () -> SubtitleCue.decode(Arrays.copyOf(damaged, 8)));
	}

	@Test
	void removesSubtitleStyles() {
		assertEquals("Hello, you\nthere", SubtitleReader.plainText("0,0,Default,,0,0,0,,{\\i1}Hello, you{\\i0}\\Nthere"));
		assertEquals("", SubtitleReader.plainText("0,0,Default,,0,0,0,,{\\p1}m 0 0 l 1 1{\\p0}"));
	}
}
