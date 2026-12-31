package io.github.vinconstantin.minecraftiptv.client;

import java.util.List;
import java.util.function.IntConsumer;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/** Answers like yt-dlp, with videos of the {@link FakeProvider}. */
final class FakeYouTube implements YouTube.Backend {
	private final String files;
	private final String liveUrl;
	private final boolean blocked;
	private volatile boolean ready;

	/** @param blocked whether it refuses to show videos, like the real site does for many servers */
	FakeYouTube(FakeProvider provider, boolean blocked) {
		this.blocked = blocked;
		liveUrl = provider.url() + "/live/" + FakeProvider.USER + "/" + FakeProvider.PASSWORD + "/7.ts";
		files = provider.url() + "/youtube/";
	}

	@Override
	public boolean isReady() {
		return ready;
	}

	@Override
	public void install(IntConsumer percent) {
		percent.accept(50);
		ready = true;
	}

	@Override
	public boolean update() {
		return false;
	}

	@Override
	public String fetch(String url) {
		String id = url.substring(url.length() - 11);
		return "{\"title\":\"" + (id.startsWith("live") ? "Live " : "Video ") + id.substring(10) + "\",\"author_name\":\"Some Channel\"}";
	}

	private static String video(int number) {
		return "{\"id\":\"video_____" + number + "\",\"title\":\"Video " + number + "\",\"channel\":\"Some Channel\",\"duration\":90}";
	}

	@Override
	public String run(List<String> arguments) throws PlaylistException {
		String url = arguments.getLast();

		if (url.contains("results?")) {
			return "{\"entries\":[" + video(1) + ",{\"id\":\"UC0123456789012345678901\",\"title\":\"Some Channel\"},"
					+ "{\"id\":\"PL0123456789\\u002d\",\"title\":\"Too short to be a list\"},{\"id\":\"PL01234567890123\",\"title\":\"Some Playlist\"},"
					+ "{\"id\":\"upcoming___\",\"title\":\"Not Yet\",\"live_status\":\"is_upcoming\"}," + video(2) + "]}";
		} else if (url.contains("playlist?")) {
			return "{\"entries\":[" + video(3) + "," + video(4) + "]}";
		} else if (url.contains("UC0123456789012345678901/videos")) {
			return "{\"channel\":\"Some Channel\",\"entries\":[" + video(5) + "]}";
		} else if (blocked) {
			throw new PlaylistException("YouTube: Sign in to confirm you're not a bot.");
		} else if (url.contains("watch?v=live______")) {
			return "{\"id\":\"live______1\",\"title\":\"Live 1\",\"live_status\":\"is_live\",\"formats\":[{\"protocol\":\"m3u8_native\",\"vcodec\":\"avc1.4D401E\","
					+ "\"acodec\":\"mp4a.40.2\",\"width\":640,\"height\":360,\"url\":\"" + liveUrl + "\"}]}";
		} else if (url.contains("watch?v=video_____")) {
			String id = url.substring(url.length() - 11);
			return "{\"id\":\"" + id + "\",\"title\":\"Video " + id.substring(10) + "\",\"live_status\":\"not_live\",\"formats\":["
					+ "{\"format_id\":\"140-1\",\"protocol\":\"https\",\"vcodec\":\"none\",\"acodec\":\"mp4a.40.2\",\"tbr\":129,\"language\":\"fr-FR\",\"language_preference\":-1,\"url\":\"" + files + "youtube-audio-fr.m4a\"},"
					+ "{\"format_id\":\"140-0\",\"protocol\":\"https\",\"vcodec\":\"none\",\"acodec\":\"mp4a.40.2\",\"tbr\":129,\"language\":\"en\",\"language_preference\":10,\"url\":\"" + files + "youtube-audio-en.m4a\"},"
					+ "{\"format_id\":\"134\",\"protocol\":\"https\",\"vcodec\":\"avc1.4D401E\",\"acodec\":\"none\",\"width\":640,\"height\":360,\"tbr\":300,\"url\":\"" + files + "youtube-video.mp4\"},"
					+ "{\"format_id\":\"401\",\"protocol\":\"https\",\"vcodec\":\"av01.0.13M.08\",\"acodec\":\"none\",\"width\":3840,\"height\":2160,\"tbr\":9000,\"url\":\"" + files + "missing\"}],"
					+ "\"subtitles\":{\"live_chat\":[],\"en\":[{\"ext\":\"json3\",\"url\":\"" + files + "missing\"},{\"ext\":\"vtt\",\"name\":\"English\",\"url\":\"" + files + "youtube-subtitles.vtt\"}]}}";
		}

		throw new PlaylistException("YouTube: Video unavailable");
	}
}
