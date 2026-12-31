package io.github.vinconstantin.minecraftiptv.client.media;

/** The stream time that should be on screen right now. Driven by the sound card, or by the system clock without audio. */
final class PlaybackClock {
	/** When the sound card stops reporting progress (buffering), video must stop as well. */
	private static final double MAX_AUDIO_EXTRAPOLATION = 0.25;

	private double time = Double.NaN;
	private long setAt;
	private boolean audio;

	synchronized void setFromAudio(double time) {
		this.time = time;
		this.setAt = System.nanoTime();
		this.audio = true;
	}

	synchronized void setFromSystem(double time) {
		this.time = time;
		this.setAt = System.nanoTime();
		this.audio = false;
	}

	/** NaN until playback started. */
	synchronized double now() {
		double elapsed = (System.nanoTime() - setAt) / 1e9;
		return time + (audio ? Math.min(elapsed, MAX_AUDIO_EXTRAPOLATION) : elapsed);
	}
}
