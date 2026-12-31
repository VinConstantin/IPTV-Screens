package io.github.vinconstantin.minecraftiptv.relay;

/** Playback progress of a movie or an episode, in seconds. Written by the relay, read by the server thread. */
public final class FileSession {
	private volatile double position;
	/** 0 while unknown. */
	private volatile double duration;

	public FileSession(double position) {
		this.position = position;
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
