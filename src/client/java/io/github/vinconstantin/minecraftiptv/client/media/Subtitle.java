package io.github.vinconstantin.minecraftiptv.client.media;

import io.github.vinconstantin.minecraftiptv.relay.SubtitleCue;

/**
 * A subtitle with the time it is visible, in seconds of the stream.
 *
 * @param picture null for a text
 */
public record Subtitle(double start, double end, SubtitleCue cue, VideoFrame picture) {
}
