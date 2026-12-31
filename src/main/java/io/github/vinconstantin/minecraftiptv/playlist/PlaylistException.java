package io.github.vinconstantin.minecraftiptv.playlist;

import java.io.IOException;

/** A playlist problem whose message is safe to show to players: it never contains URLs or credentials. */
public class PlaylistException extends IOException {
	private final int httpStatus;

	public PlaylistException(String message) {
		this(message, 0);
	}

	public PlaylistException(String message, int httpStatus) {
		super(message);
		this.httpStatus = httpStatus;
	}

	/** The status the server answered with, or 0 for any other problem. */
	public int httpStatus() {
		return httpStatus;
	}
}
