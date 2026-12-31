package io.github.vinconstantin.minecraftiptv.playlist;

import java.io.IOException;

/** A playlist problem whose message is safe to show to players: it never contains URLs or credentials. */
public class PlaylistException extends IOException {
	public PlaylistException(String message) {
		super(message);
	}
}
