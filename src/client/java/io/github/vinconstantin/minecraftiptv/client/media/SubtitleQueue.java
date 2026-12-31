package io.github.vinconstantin.minecraftiptv.client.media;

import java.util.ArrayList;
import java.util.List;

import io.github.vinconstantin.minecraftiptv.relay.SubtitleCue;

/** Subtitles waiting for their time to come. Filled by the demuxer thread, read by the render thread. */
final class SubtitleQueue {
	private static final int MAX_SUBTITLES = 500;

	private final List<Subtitle> subtitles = new ArrayList<>();

	synchronized void add(double start, SubtitleCue cue) {
		if (cue.isClear() || cue.text().isEmpty()) {
			// A picture replaces the previous one.
			subtitles.replaceAll(old -> old.end() > start ? new Subtitle(old.start(), start, old.cue(), old.picture()) : old);
		} else {
			subtitles.replaceAll(old -> old.end() == Double.POSITIVE_INFINITY ? new Subtitle(old.start(), start, old.cue(), old.picture()) : old);
		}

		if (!cue.isClear() && subtitles.size() < MAX_SUBTITLES) {
			double end = cue.duration() > 0 ? start + cue.duration() / 1000.0 : Double.POSITIVE_INFINITY;
			subtitles.add(new Subtitle(start, end, cue, cue.picture().length == 0 ? null : PictureDecoder.decode(cue.picture())));
		}
	}

	/** What to show at this time. Forgets what is over. */
	synchronized List<Subtitle> at(double time) {
		subtitles.removeIf(subtitle -> subtitle.end() <= time);
		return subtitles.stream().filter(subtitle -> subtitle.start() <= time).toList();
	}
}
