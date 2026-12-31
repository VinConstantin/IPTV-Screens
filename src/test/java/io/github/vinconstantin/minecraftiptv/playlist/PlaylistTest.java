package io.github.vinconstantin.minecraftiptv.playlist;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import org.junit.jupiter.api.Test;

class PlaylistTest {
	private static M3uParser.Result parse(String text) throws IOException {
		return M3uParser.parse(new BufferedReader(new StringReader(text)), "http://host/dir/list.m3u");
	}

	@Test
	void readsTheFieldsOfTheSettings() throws Exception {
		PlaylistSource account = PlaylistSource.of(" http://host:8080/ ", " me ", " secret ");
		assertEquals(new PlaylistSource("http://host:8080", "me", "secret"), account);
		assertEquals(account, PlaylistSource.of("http://host:8080/get.php?username=me&password=secret&type=m3u_plus", "", ""));
		assertFalse(PlaylistSource.of("http://host/list.m3u", "", "").isXtream());
		assertThrows(PlaylistException.class, () -> PlaylistSource.of("", "me", "secret"));
		assertThrows(PlaylistException.class, () -> PlaylistSource.of("http://host", "me", ""));
	}

	@Test
	void parsesXtreamAccounts() throws Exception {
		PlaylistSource.Parsed parsed = PlaylistSource.parse("  http://host:8080/ user p@ss   movie:The  End ");
		assertEquals(new PlaylistSource("http://host:8080", "user", "p@ss"), parsed.source());
		assertEquals("movie:The End", parsed.query());
		assertEquals("http://host:8080/live/user/p%40ss/12.ts", parsed.source().liveUrl("12"));
		assertEquals("http://host:8080/movie/user/p%40ss/7.mkv", parsed.source().fileUrl("movie", "7", "mkv"));
	}

	@Test
	void addsMissingScheme() throws Exception {
		assertEquals("http://host:8080", PlaylistSource.parse("host:8080 user pass").source().url());
	}

	@Test
	void recognizesXtreamPlaylistUrl() throws Exception {
		PlaylistSource.Parsed parsed = PlaylistSource.parse("http://host/get.php?username=u&password=p&type=m3u_plus News");
		assertEquals(new PlaylistSource("http://host", "u", "p"), parsed.source());
		assertEquals("News", parsed.query());
	}

	@Test
	void parsesM3uUrl() throws Exception {
		PlaylistSource.Parsed parsed = PlaylistSource.parse("https://host/tv.m3u My Channel");
		assertFalse(parsed.source().isXtream());
		assertEquals("My Channel", parsed.query());
	}

	@Test
	void rejectsBadInputWithoutEchoingIt() {
		for (String input : List.of("http://host user", "file:///etc/passwd secret secret", "http://bad^host secret secret")) {
			PlaylistException e = assertThrows(PlaylistException.class, () -> PlaylistSource.parse(input));
			assertFalse(e.getMessage().contains("secret"));
		}
	}

	@Test
	void neverPrintsCredentials() {
		assertFalse(new PlaylistSource("http://host", "user", "secret").toString().contains("secret"));
		assertFalse(new MediaItem(MediaKind.LIVE, "1", "A", "", "", "http://host/secret", "").toString().contains("secret"));
	}

	@Test
	void sortsM3uEntriesByKind() throws Exception {
		M3uParser.Result result = parse("""
				#EXTM3U
				#EXTINF:-1 tvg-id="a" group-title="News, World",Channel, One
				http://host/live/1.ts
				#EXTINF:-1 group-title="Films",A Film (2020)
				http://host/movie/u/p/2.mkv
				#EXTINF:-1 group-title="Shows",The Show S01 E02
				http://host/series/u/p/4.mkv
				#EXTINF:-1 group-title="Shows",The Show S02E01
				http://host/series/u/p/5.mp4
				#EXTINF:-1,Relative
				other.m3u8
				""");
		assertEquals(List.of("Channel, One", "Relative"), result.live().stream().map(MediaItem::name).toList());
		assertEquals("News, World", result.live().getFirst().category());
		assertEquals("http://host/dir/other.m3u8", result.live().getLast().url());
		assertEquals("A Film (2020)", result.movies().getFirst().name());
		assertEquals(1, result.series().size());
		List<Season> seasons = result.seasons().get(result.series().getFirst().id());
		assertEquals(List.of(1, 2), seasons.stream().map(Season::number).toList());
		assertEquals("The Show", seasons.getFirst().episodes().getFirst().category());
	}

	@Test
	void treatsHlsPlaylistAsOneChannel() throws Exception {
		M3uParser.Result result = parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts\n");
		assertEquals("http://host/dir/list.m3u", result.live().getFirst().url());
	}

	@Test
	void searchIgnoresAccentsAndRanksMatches() {
		List<MediaItem> items = List.of(item("1", "TV Québec 2"), item("2", "Québec"), item("3", "Quebec Sport"), item("4", "Other"));
		assertEquals(List.of("2", "3", "1"), Search.find(items, "quebec").stream().map(MediaItem::id).toList());
		assertEquals("4", Search.best(items, "#4").orElseThrow().id());
		assertTrue(Search.best(items, "nothing").isEmpty());
	}

	private static MediaItem item(String id, String name) {
		return new MediaItem(MediaKind.LIVE, id, name, "", "", "http://host/" + id, "");
	}
}
