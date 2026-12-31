package io.github.vinconstantin.minecraftiptv.relay;

import java.io.IOException;
import java.util.List;

import io.github.vinconstantin.minecraftiptv.relay.MediaTracks.Track;

/**
 * Where to read a video from. Usually everything is in one file, but some sites keep the picture, the sound of each
 * language and the subtitles apart.
 *
 * @param audios when empty, the sound is in the file of the picture
 * @param subtitles when empty, the subtitles are in the file of the picture, if any
 * @param pieceSize how many bytes to ask for at once, or 0 to ask for the whole file
 */
public record MediaFiles(String video, List<Part> audios, List<Part> subtitles, int pieceSize) {
	public record Part(String url, Track track) {
	}

	/** Finds the files right before they are opened, off the server thread. Called again after a failure. */
	public interface Locator {
		MediaFiles locate() throws IOException;
	}

	static MediaFiles single(String url) {
		return new MediaFiles(url, List.of(), List.of(), 0);
	}
}
