package io.github.vinconstantin.minecraftiptv.relay;

import java.util.Optional;

/** Playback progress of a movie or an episode, in seconds. Written by the relay, read by the server thread. */
public final class FileSession {
	private volatile double position;
	/** 0 while unknown. */
	private volatile double duration;

	private volatile MediaTracks tracks = MediaTracks.NONE;
	private final Optional<MediaTracks.Choice> audio;
	private final Optional<MediaTracks.Choice> subtitles;

	public FileSession(double position, Optional<MediaTracks.Choice> audio, Optional<MediaTracks.Choice> subtitles) {
		this.position = position;
		this.audio = audio;
		this.subtitles = subtitles;
	}

	Optional<MediaTracks.Choice> audio() {
		return audio;
	}

	Optional<MediaTracks.Choice> subtitles() {
		return subtitles;
	}

	/** {@link MediaTracks#NONE} until the file is open. */
	public MediaTracks tracks() {
		return tracks;
	}

	void setTracks(MediaTracks tracks) {
		this.tracks = tracks;
	}

	public double position() {
		return position;
	}

	public double duration() {
		return duration;
	}

	void setPosition(double position) {
		this.position = position;
	}

	void setDuration(double duration) {
		this.duration = duration;
	}
}
