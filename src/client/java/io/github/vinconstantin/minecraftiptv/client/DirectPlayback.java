package io.github.vinconstantin.minecraftiptv.client;

import java.util.List;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.relay.FileSession;
import io.github.vinconstantin.minecraftiptv.relay.MediaFiles;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.relay.StreamRelay;
import io.github.vinconstantin.minecraftiptv.relay.StreamStatus;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/**
 * Gets a YouTube video from the site and hands it to a screen, in place of the Minecraft server, whose clock it follows.
 * Render thread only, except where noted.
 */
final class DirectPlayback implements AutoCloseable {
	/** What a screen receives. Always called on the render thread, never after {@link #close}. */
	interface Output {
		void onData(byte[] data, boolean discontinuity);

		void onStatus(StreamStatus status, String detail);
	}

	/** @param at when it was received, or 0 while the clock of the server is stopped */
	private record Clock(double position, long at) {
		private double now() {
			return at == 0 ? position : position + (System.nanoTime() - at) / 1e9;
		}
	}

	private final Payloads.Direct direct;
	private final Output output;
	private final StreamRelay relay;
	/** Null for a livestream. */
	private final FileSession file;
	/** Read by the relay. */
	private volatile Clock clock;
	private boolean reported;
	private boolean closed;

	/** @param position of the server, in seconds, @param running whether it advances */
	DirectPlayback(YouTube youtube, Payloads.Direct direct, String title, double position, boolean running, Output output) {
		this.direct = direct;
		this.output = output;
		setClock(position, running);
		MediaItem item = new MediaItem(direct.live() ? MediaKind.YOUTUBE_LIVE : MediaKind.YOUTUBE, direct.video(), title, "", "", "", "");

		if (direct.live()) {
			file = null;
			relay = StreamRelay.live(youtube.live(item), title);
		} else {
			file = new FileSession(position, direct.audio(), direct.subtitles());
			// The server decides when to continue with something else.
			relay = StreamRelay.file(locator(youtube.files(item)), title, file, () -> { });
		}

		relay.addViewer(this, new StreamRelay.Viewer() {
			@Override
			public void onData(byte[] data, boolean discontinuity) {
				Minecraft.getInstance().execute(() -> receive(data, discontinuity));
			}

			@Override
			public void onStatus(StreamStatus status, String detail) {
				Minecraft.getInstance().execute(() -> {
					if (!closed) {
						output.onStatus(status, detail);
					}
				});
			}
		});
		relay.start(List.of());
	}

	/** Finding the files takes some seconds, while the others may already be watching. */
	private MediaFiles.Locator locator(MediaFiles.Locator files) {
		return () -> {
			try {
				MediaFiles found = files.locate();
				file.setPosition(clock.now());
				return found;
			} catch (YouTube.LiveNowException e) {
				Minecraft.getInstance().execute(() -> report(true, 0, MediaTracks.NONE));
				throw e;
			}
		};
	}

	void setClock(double position, boolean running) {
		clock = new Clock(position, running ? System.nanoTime() : 0);
	}

	private void receive(byte[] data, boolean discontinuity) {
		if (closed) {
			return;
		}

		if (file != null && !reported) {
			reported = true;
			report(false, (int) Math.ceil(file.duration()), file.tracks());
		}

		output.onData(data, discontinuity);
	}

	private void report(boolean live, int duration, MediaTracks tracks) {
		if (!closed && ClientPlayNetworking.canSend(Payloads.DirectReport.TYPE)) {
			ClientPlayNetworking.send(new Payloads.DirectReport(direct.screen(), direct.session(), live, duration, tracks));
		}
	}

	/** These bytes were consumed, more can follow. */
	void acknowledge(int bytes) {
		relay.acknowledge(this, bytes);
	}

	@Override
	public void close() {
		closed = true;
		relay.close();
	}
}
