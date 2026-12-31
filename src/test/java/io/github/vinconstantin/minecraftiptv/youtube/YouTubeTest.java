package io.github.vinconstantin.minecraftiptv.youtube;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Test;

import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.relay.MediaFiles;

class YouTubeTest {
	private static final class Recorder implements YouTube.Backend {
		private final List<String> urls = new ArrayList<>();
		private String answer = "{\"entries\":[]}";
		private int failures;
		private int fetchStatus;

		@Override
		public boolean isReady() {
			return true;
		}

		@Override
		public void install(IntConsumer percent) {
		}

		@Override
		public boolean update() {
			return failures == 0;
		}

		@Override
		public String fetch(String url) throws IOException {
			if (fetchStatus != 0) {
				throw new PlaylistException("The server answered HTTP " + fetchStatus, fetchStatus);
			}

			return "{\"title\":\"Title of " + url.substring(url.length() - 11) + "\",\"author_name\":\"Somebody\"}";
		}

		@Override
		public synchronized String run(List<String> arguments) throws IOException {
			urls.add(arguments.getLast());

			if (failures-- > 0) {
				throw new PlaylistException("old version");
			}

			return answer;
		}
	}

	private final Recorder recorder = new Recorder();
	private final YouTube youtube = new YouTube(Path.of("unused"), () -> 1080);

	YouTubeTest() {
		youtube.setBackend(recorder);
	}

	@Test
	void textsAreEncodedAndRemembered() {
		youtube.search(" a \"b\" & --exec x ").join();
		youtube.search("a \"b\" & --exec x").join();
		assertEquals(List.of("https://www.youtube.com/results?search_query=a+%22b%22+%26+--exec+x"), recorder.urls);
	}

	@Test
	void linksOpenWhatTheyPointTo() {
		for (String link : List.of("https://www.youtube.com/watch?v=aqz-KE-bpKQ&t=3s", "youtu.be/aqz-KE-bpKQ?si=x", "https://m.youtube.com/shorts/aqz-KE-bpKQ",
				"https://www.youtube.com/watch?list=PL123&v=aqz-KE-bpKQ")) {
			assertEquals("aqz-KE-bpKQ", youtube.search(link).join().getFirst().video().id(), link);
			assertFalse(YouTube.isPlaylist(link));
		}

		assertEquals("Title of aqz-KE-bpKQ", youtube.search("youtu.be/aqz-KE-bpKQ").join().getFirst().name());
		// The server of the game is not the one that opens the video.
		assertEquals(List.of(), recorder.urls);
		recorder.answer = "{\"entries\":[]}";
		assertTrue(YouTube.isPlaylist("https://www.youtube.com/playlist?list=PL01234567890123"));
		youtube.search("https://www.youtube.com/@BlenderOfficial").join();
		assertEquals("https://www.youtube.com/@BlenderOfficial/videos", recorder.urls.getLast());
	}

	@Test
	void aFailureIsTriedAgainAfterAnUpdate() {
		recorder.failures = 1;
		assertTrue(youtube.search("x").join().isEmpty());
		assertEquals(2, recorder.urls.size());
		recorder.failures = 5;
		assertThrows(CompletionException.class, () -> youtube.search("y").join());
	}

	@Test
	void picksTheBestCompatibleFormats() throws IOException {
		recorder.answer = """
				{"id":"aqz-KE-bpKQ","title":"Bunny","live_status":"not_live","formats":[
				{"format_id":"18","protocol":"https","vcodec":"avc1.42001E","acodec":"mp4a.40.2","width":640,"height":360,"url":"both"},
				{"format_id":"299","protocol":"https","vcodec":"avc1.64002A","acodec":"none","width":1080,"height":1920,"tbr":4000,"url":"vertical"},
				{"format_id":"298","protocol":"https","vcodec":"avc1.4D4020","acodec":"none","width":720,"height":1280,"tbr":2000,"url":"small"},
				{"format_id":"312","protocol":"m3u8_native","vcodec":"avc1.64002A","acodec":"none","width":1080,"height":1920,"tbr":9000,"url":"hls"},
				{"format_id":"315","protocol":"https","vcodec":"vp9","acodec":"none","width":2160,"height":3840,"tbr":9000,"url":"vp9"},
				{"format_id":"140-drc","protocol":"https","vcodec":"none","acodec":"mp4a.40.2","tbr":130,"language":"en","url":"drc"},
				{"format_id":"139","protocol":"https","vcodec":"none","acodec":"mp4a.40.5","tbr":48,"language":"en","url":"low"},
				{"format_id":"140","protocol":"https","vcodec":"none","acodec":"mp4a.40.2","tbr":129,"language":"en","url":"sound"}],
				"subtitles":{"fr-CA":[{"ext":"vtt","name":"French (Canada)","url":"text"}]}}""";
		MediaItem item = new MediaItem(MediaKind.YOUTUBE, "aqz-KE-bpKQ", "Bunny", "", "", "", "");
		MediaFiles files = youtube.files(item).locate();
		assertEquals("vertical", files.video());
		assertEquals(List.of("sound"), files.audios().stream().map(MediaFiles.Part::url).toList());
		assertEquals("fr", files.subtitles().getFirst().track().language());
		assertThrows(PlaylistException.class, () -> youtube.live(item).get());
	}

	@Test
	void waitsUntilTheFilesAreAvailable() throws IOException {
		long time = System.currentTimeMillis() / 1000 + 2;
		recorder.answer = "{\"id\":\"aqz-KE-bpKQ\",\"title\":\"Bunny\",\"formats\":[{\"protocol\":\"https\",\"vcodec\":\"avc1.42001E\",\"acodec\":\"mp4a.40.2\",\"height\":360,\"url\":\"both\",\"available_at\":" + time + "}]}";
		MediaFiles.Locator locator = youtube.files(new MediaItem(MediaKind.YOUTUBE, "aqz-KE-bpKQ", "Bunny", "", "", "", ""));
		assertEquals("both", locator.locate().video());
		assertTrue(System.currentTimeMillis() >= time * 1000);
		locator.locate();
		assertEquals(1, recorder.urls.size());
	}

	@Test
	void someVideosHideTheirTitle() {
		recorder.fetchStatus = 401;
		assertEquals("aqz-KE-bpKQ", youtube.search("youtu.be/aqz-KE-bpKQ").join().getFirst().video().id());
		recorder.fetchStatus = 404;
		assertThrows(CompletionException.class, () -> youtube.search("youtu.be/aqz-KE-bpKX").join());
	}

	@Test
	void noticesLivestreams() throws IOException {
		recorder.answer = "{\"id\":\"aqz-KE-bpKQ\",\"title\":\"Bunny\",\"live_status\":\"is_live\",\"formats\":[{\"protocol\":\"m3u8_native\",\"vcodec\":\"avc1.42001E\",\"acodec\":\"mp4a.40.2\",\"height\":360,\"url\":\"stream\"}]}";
		MediaItem item = new MediaItem(MediaKind.YOUTUBE, "aqz-KE-bpKQ", "Bunny", "", "", "", "");
		assertThrows(YouTube.LiveNowException.class, () -> youtube.files(item).locate());
		assertEquals("stream", youtube.live(item).get());
	}

	@Test
	void doesNotInsistWhenYouTubeRefuses() {
		recorder.failures = 100;
		MediaFiles.Locator locator = youtube.files(new MediaItem(MediaKind.YOUTUBE, "aqz-KE-bpKQ", "Bunny", "", "", "", ""));
		assertThrows(PlaylistException.class, locator::locate);
		assertThrows(PlaylistException.class, locator::locate);
		assertEquals(1, recorder.urls.size());
		assertThrows(PlaylistException.class, () -> youtube.files(new MediaItem(MediaKind.YOUTUBE, "--exec=evil", "", "", "", "", "")).locate());
	}

	@Test
	void errorsAreShort() {
		assertEquals("YouTube: Private video.", YouTubeTools.explain("WARNING: x\nERROR: [youtube] aqz-KE-bpKQ: Private video. Sign in if you were granted access\n"));
		assertEquals("YouTube did not answer", YouTubeTools.explain(""));
	}
}
