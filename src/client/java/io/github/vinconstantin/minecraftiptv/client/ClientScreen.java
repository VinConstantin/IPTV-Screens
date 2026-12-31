package io.github.vinconstantin.minecraftiptv.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.chat.Component;

import io.github.vinconstantin.minecraftiptv.client.media.StreamPlayer;
import io.github.vinconstantin.minecraftiptv.client.media.VideoFrame;
import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.net.ScreenInfo;
import io.github.vinconstantin.minecraftiptv.relay.StreamStatus;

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
	private long retryAt = System.nanoTime();
	private MenuView menu;
	private int position;
	private int duration;
	private boolean controlsOpen;
	private long controlsUsedAt;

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

	void send(ScreenAction action, int value, String text) {
		ClientPlayNetworking.send(new Payloads.Action(info.id(), action, menu == null ? 0 : menu.revision(), value, text));

		if (action == ScreenAction.SEEK) {
			// Several quick clicks must add up, without waiting for the server.
			position = value;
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

			player = new StreamPlayer(config.maxQuality, config.bufferSeconds);
		}

		player.feed(payload.data());
	}

	void acknowledge() {
		if (player != null) {
			unacknowledged += player.takeConsumed();
		}

		if (unacknowledged > 0 && watching) {
			ClientPlayNetworking.send(new Payloads.Ack(info.id(), info.session(), unacknowledged));
		}

		unacknowledged = 0;
	}

	/** Copies the newest picture to the GPU. */
	void uploadFrame() {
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
		}

		return switch (status) {
			case FAILED -> Component.literal(detail);
			case CONNECTING -> fresh ? null : Component.translatable("minecraftiptv.screen.connecting");
			case LIVE -> fresh ? null : Component.translatable("minecraftiptv.screen.buffering");
		};
	}

	private void closePlayer() {
		player.close();
		unacknowledged += player.takeConsumed();
		player = null;
	}

	/** @param keepPicture whether to leave the last picture on the screen */
	void stop(boolean keepPicture) {
		if (player != null) {
			closePlayer();
		}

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
