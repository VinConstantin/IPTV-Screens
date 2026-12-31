package io.github.vinconstantin.minecraftiptv.client;

import java.util.List;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.client.media.StreamPlayer;
import io.github.vinconstantin.minecraftiptv.client.media.Subtitle;
import io.github.vinconstantin.minecraftiptv.client.media.VideoFrame;
import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.net.ScreenInfo;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.relay.StreamStatus;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/** A screen as seen by this client. Render thread only. */
final class ClientScreen {
	private static final long RETRY_NANOS = 3_000_000_000L;
	private static final long CONTROLS_NANOS = 6_000_000_000L;

	private ScreenInfo info;
	private boolean watching;
	private StreamPlayer player;
	private ScreenTexture texture;
	/** Whether the texture belongs to the current session rather than to the moment before a pause or a jump. */
	private boolean fresh;
	private StreamStatus status = StreamStatus.CONNECTING;
	private String detail = "";
	private int unacknowledged;
	/** A YouTube video that this computer has to get, or null when the server sends everything. */
	private Payloads.Direct direct;
	/** Null until YouTube is set up. */
	private DirectPlayback playback;
	private long retryAt = System.nanoTime();
	private MenuView menu;
	private int position;
	private int duration;
	private boolean controlsOpen;
	private long controlsUsedAt;

	private MediaTracks tracks = MediaTracks.NONE;
	private boolean tracksOpen;
	private int trackScroll;
	/** Audio track of a channel chosen by this player, or -1 for the usual one. */
	private int liveAudio = -1;
	private List<Subtitle> subtitles = List.of();
	private VideoFrame subtitlePicture;
	private ScreenTexture subtitleTexture;

	ClientScreen(ScreenInfo info) {
		this.info = info;
	}

	ScreenInfo info() {
		return info;
	}

	boolean isWatching() {
		return watching;
	}

	/** True once a picture of the current session was shown. */
	boolean isShowingVideo() {
		return texture != null && fresh;
	}

	StreamPlayer player() {
		return player;
	}

	ScreenTexture texture() {
		return texture;
	}

	/** The open menu, or null. */
	MenuView menu() {
		return menu;
	}

	void setMenu(MenuView menu) {
		tracksOpen &= menu == null;
		this.menu = menu;
	}

	int position() {
		return position;
	}

	/** 0 when unknown. */
	int duration() {
		return duration;
	}

	void setProgress(int position, int duration) {
		this.position = position;
		this.duration = duration;

		if (playback != null) {
			playback.setClock(position, duration > 0);
		}
	}

	/** The controls stay visible during a pause. */
	boolean showsControls() {
		return menu == null && info.hasMedia()
				&& (!info.playing() || controlsOpen && System.nanoTime() - controlsUsedAt < CONTROLS_NANOS);
	}

	void openControls() {
		controlsOpen = true;
		controlsUsedAt = System.nanoTime();
	}

	void closeControls() {
		controlsOpen = false;
	}

	// ---- Languages ----

	void setTracks(MediaTracks tracks) {
		this.tracks = tracks;
	}

	/** Channels contain all their languages, while the server only sends the chosen ones of a file. */
	MediaTracks tracks() {
		if (info.live() && player != null && !player.audioTracks().isEmpty()) {
			tracks = new MediaTracks(player.audioTracks(), List.of(), player.selectedAudio(), -1);
		}

		return tracks;
	}

	boolean hasTrackChoice() {
		return tracks().audios().size() > 1 || !tracks().subtitles().isEmpty();
	}

	boolean showsTracks() {
		return tracksOpen && menu == null && info.hasMedia();
	}

	void openTracks() {
		tracksOpen = true;
		trackScroll = 0;
	}

	void closeTracks() {
		tracksOpen = false;
		openControls();
	}

	int trackScroll() {
		return trackScroll;
	}

	void scrollTracks(int lines) {
		trackScroll += lines;
	}

	void limitTrackScroll(int max) {
		trackScroll = Math.clamp(trackScroll, 0, Math.max(0, max));
	}

	void selectLiveAudio(int index) {
		if (player != null && index != player.selectedAudio()) {
			liveAudio = index;
			closePlayer();
		}

		closeTracks();
	}

	/** What to show at this moment. */
	List<Subtitle> subtitles() {
		return subtitles;
	}

	/** The picture of the last of the {@link #subtitles}, or null for texts. */
	ScreenTexture subtitleTexture() {
		return subtitleTexture;
	}

	private void updateSubtitles() {
		subtitles = player == null || !fresh ? List.of() : player.subtitles();
		VideoFrame picture = subtitles.isEmpty() ? null : subtitles.getLast().picture();

		if (picture != subtitlePicture) {
			if (subtitleTexture != null) {
				subtitleTexture.close();
			}

			subtitlePicture = picture;
			subtitleTexture = picture == null ? null : ImageCache.upload(picture);
		}
	}

	void send(ScreenAction action, int value, String text) {
		ClientPlayNetworking.send(new Payloads.Action(info.id(), action, menu == null ? 0 : menu.revision(), value, text));

		if (action == ScreenAction.SEEK) {
			// Several quick clicks must add up, without waiting for the server.
			position = value;
		} else if (action == ScreenAction.SET_AUDIO || action == ScreenAction.SET_SUBTITLES) {
			closeTracks();
		}
	}

	void update(ScreenInfo newInfo) {
		if (newInfo.session() != info.session()) {
			boolean sameMedia = newInfo.hasMedia() && newInfo.title().equals(info.title());
			// The server already forgot about the previous session.
			watching = false;
			stop(sameMedia);

			if (!sameMedia) {
				position = 0;
				duration = 0;
				tracks = MediaTracks.NONE;
				tracksOpen = false;
				liveAudio = -1;
			}
		}

		info = newInfo;
	}

	void setWatching(boolean watch) {
		if (watching != watch) {
			watching = watch;
			ClientPlayNetworking.send(new Payloads.Watch(info.id(), info.session(), watch));

			if (!watch) {
				stop(false);
			}
		}
	}

	void onDirect(Payloads.Direct payload) {
		if (watching && payload.session() == info.session()) {
			closePlayback();
			direct = payload;
			startPlayback();
		}
	}

	/** Call it regularly: YouTube may have become ready. */
	void startPlayback() {
		if (direct == null || playback != null || !MinecraftIptvClient.youtube().isReady()) {
			return;
		}

		int session = direct.session();
		playback = new DirectPlayback(MinecraftIptvClient.youtube(), direct, info.title(), position, duration > 0, new DirectPlayback.Output() {
			@Override
			public void onData(byte[] data, boolean discontinuity) {
				ClientScreen.this.onData(new Payloads.Data(info.id(), session, discontinuity, data), MinecraftIptvClient.config());
			}

			@Override
			public void onStatus(StreamStatus status, String detail) {
				ClientScreen.this.onStatus(new Payloads.Status(info.id(), session, status, detail));
			}
		});
	}

	/** Whether this player has to accept a download before watching. */
	boolean needsYouTube() {
		return direct != null && playback == null;
	}

	private void closePlayback() {
		direct = null;

		if (playback != null) {
			playback.close();
			playback = null;
		}
	}

	void onStatus(Payloads.Status payload) {
		if (watching && payload.session() == info.session()) {
			status = payload.status();
			detail = payload.detail();
		}
	}

	void onData(Payloads.Data payload, ClientConfig config) {
		if (!watching || payload.session() != info.session()) {
			return;
		}

		if (player != null && (payload.discontinuity() || player.hasEnded())) {
			if (!payload.discontinuity()) {
				retryAt = System.nanoTime() + RETRY_NANOS;
			}

			closePlayer();
		}

		if (player == null) {
			if (System.nanoTime() - retryAt < 0) {
				unacknowledged += payload.data().length;
				return;
			}

			player = new StreamPlayer(config.maxQuality, config.bufferSeconds, info.live() ? liveAudio : -1);
		}

		player.feed(payload.data());
	}

	void acknowledge() {
		if (player != null) {
			unacknowledged += player.takeConsumed();
		}

		if (unacknowledged > 0 && playback != null) {
			playback.acknowledge(unacknowledged);
		} else if (unacknowledged > 0 && watching) {
			ClientPlayNetworking.send(new Payloads.Ack(info.id(), info.session(), unacknowledged));
		}

		unacknowledged = 0;
	}

	/** Copies the newest picture to the GPU. */
	void uploadFrame() {
		uploadPicture();
		updateSubtitles();
	}

	private void uploadPicture() {
		VideoFrame frame = player == null ? null : player.pollFrame();

		if (frame == null) {
			return;
		}

		if (texture == null || !texture.fits(frame)) {
			if (texture != null) {
				texture.close();
			}

			texture = new ScreenTexture(frame.width(), frame.height());
		}

		texture.upload(frame);
		player.recycle(frame);
		fresh = true;
	}

	/** What to write on the screen, or null when the picture or the menu speaks for itself. */
	Component message() {
		if (menu != null || !info.playing()) {
			return null;
		} else if (Natives.hasFailed()) {
			return Component.translatable("minecraftiptv.screen.unavailable");
		} else if (!watching) {
			return null;
		} else if (needsYouTube()) {
			return youTubeMessage();
		}

		return switch (status) {
			case FAILED -> Component.literal(detail);
			case CONNECTING -> fresh ? null : Component.translatable("minecraftiptv.screen.connecting");
			case LIVE -> fresh ? null : Component.translatable("minecraftiptv.screen.buffering");
		};
	}

	private static Component youTubeMessage() {
		YouTube youtube = MinecraftIptvClient.youtube();

		if (youtube.isInstalling()) {
			return Component.translatable("minecraftiptv.menu.youtube.installing.loading", youtube.installed());
		} else if (youtube.installationProblem() != null) {
			return Component.literal(CatalogLoader.describe(youtube.installationProblem()));
		}

		return Component.translatable("minecraftiptv.screen.youtube_setup");
	}

	private void closePlayer() {
		player.close();
		unacknowledged += player.takeConsumed();
		player = null;
	}

	/** @param keepPicture whether to leave the last picture on the screen */
	void stop(boolean keepPicture) {
		closePlayback();

		if (player != null) {
			closePlayer();
		}

		updateSubtitles();

		if (texture != null && !keepPicture) {
			texture.close();
			texture = null;
		}

		fresh = false;
		unacknowledged = 0;
		status = StreamStatus.CONNECTING;
		detail = "";
		retryAt = System.nanoTime();
	}
}
