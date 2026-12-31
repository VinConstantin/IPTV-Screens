package io.github.vinconstantin.minecraftiptv.client;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

import io.github.vinconstantin.minecraftiptv.client.gui.SearchScreen;
import io.github.vinconstantin.minecraftiptv.media.Natives;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.net.ScreenInfo;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/** Decides which screens to play, and how loud. Render thread only. */
public final class ClientScreens {
	/** Avoids starting and stopping repeatedly at the edge of the view distance. */
	private static final int HYSTERESIS = 8;

	private final ClientConfig config;
	private final Map<UUID, ClientScreen> screens = new HashMap<>();
	private final ImageCache images = new ImageCache();
	private Identifier dimension;
	private int serverViewDistance;
	private int volumeBeforeMute = 100;
	/** Turning the wheel changes the volume many times: save it once. */
	private int ticksUntilSave;

	ClientScreens(ClientConfig config) {
		this.config = config;
	}

	void onScreens(Payloads.Screens payload) {
		Set<UUID> present = new HashSet<>();

		for (ScreenInfo info : payload.screens()) {
			present.add(info.id());
			ClientScreen screen = screens.get(info.id());

			if (screen == null) {
				screens.put(info.id(), new ClientScreen(info));
			} else {
				screen.update(info);
			}
		}

		screens.entrySet().removeIf(entry -> {
			boolean gone = !present.contains(entry.getKey());

			if (gone) {
				entry.getValue().stop(false);
			}

			return gone;
		});
		dimension = payload.dimension();
		serverViewDistance = payload.maxViewDistance();
	}

	void onStatus(Payloads.Status payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.onStatus(payload);
		}
	}

	void onDirect(Payloads.Direct payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.onDirect(payload);
		}
	}

	void onData(Payloads.Data payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.onData(payload, config);
		}
	}

	void onProgress(Payloads.Progress payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.setProgress(payload.position(), payload.duration());
		}
	}

	void onMenu(Payloads.Menu payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.setMenu(payload.view().orElse(null));
		}
	}

	void onImage(Payloads.Image payload) {
		images.onImage(payload);
	}

	void onTracks(Payloads.Tracks payload) {
		ClientScreen screen = screens.get(payload.screen());

		if (screen != null) {
			screen.setTracks(payload.tracks());
		}
	}

	ImageCache images() {
		return images;
	}

	/** The point of a screen the player is looking at, or null. */
	ScreenTarget target(float partialTick) {
		return ScreenTarget.find(Minecraft.getInstance(), visible(), partialTick);
	}

	/** Whether the use key belongs to a screen right now, instead of to the held item. Sneaking always uses the item. */
	public boolean capturesUseKey() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.player != null && !minecraft.player.isSpectator() && !minecraft.player.isSecondaryUseActive()
				&& !(minecraft.hitResult instanceof EntityHitResult) && target(1) != null;
	}

	/** Clicks on the screen the player is looking at. */
	public void click() {
		ScreenTarget target = target(1);

		if (target == null) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		ClientScreen screen = target.screen();
		ScreenUi ui = ScreenUi.of(screen, null, target.u(), target.v());
		float x = target.u() * ui.width();
		ScreenUi.Button button = ui.buttonAt(x, target.v() * ui.height());

		if (button != null) {
			if (screen.menu() == null) {
				screen.openControls();
			}

			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK));

			if (button.local() != null) {
				button.local().accept(button.valueAt(x));
			} else if (button.action() == ScreenAction.MENU_SEARCH) {
				minecraft.gui.setScreen(new SearchScreen(screen.menu() != null && screen.menu().tab() == MenuView.Tab.YOUTUBE, text -> screen.send(ScreenAction.MENU_SEARCH, 0, text)));
			} else {
				screen.send(button.action(), button.valueAt(x), "");
			}
		} else if (screen.showsTracks()) {
			screen.closeTracks();
		} else if (screen.menu() == null) {
			if (screen.showsControls()) {
				screen.closeControls();
			} else {
				screen.openControls();
			}
		}
	}

	/** Scrolls the list the player is looking at, if there is one, instead of the hotbar. */
	public boolean scroll(int lines) {
		ScreenTarget target = capturesUseKey() ? target(1) : null;

		if (target == null) {
			return false;
		}

		ClientScreen screen = target.screen();
		ScreenUi ui = ScreenUi.of(screen, null, target.u(), target.v());
		ScreenUi.Button button = ui.buttonAt(target.u() * ui.width(), target.v() * ui.height());

		if (button != null && button.isVolume() || screen.showsControls() && screen.menu() == null && !screen.showsTracks()) {
			setVolume(config.volume + 5 * lines);
			screen.openControls();
			return true;
		} else if (screen.showsTracks()) {
			screen.scrollTracks(-lines);
			return true;
		} else if (screen.menu() == null) {
			return false;
		}

		if (screen.menu().total() > screen.menu().style().size() && lines != 0) {
			screen.send(ScreenAction.MENU_SCROLL, -lines, "");
		}

		return true;
	}

	/** Only for this player. */
	void setVolume(int volume) {
		config.volume = Math.clamp(Math.round(volume / 5F) * 5, 0, ClientConfig.MAX_VOLUME);
		ticksUntilSave = 20;
	}

	void toggleMute() {
		if (config.volume > 0) {
			volumeBeforeMute = config.volume;
			setVolume(0);
		} else {
			setVolume(volumeBeforeMute);
		}
	}

	/** Uses the default playlist on the wall the player is looking at. Returns false when there is none. */
	boolean setupDefault() {
		PlaylistSource playlist = config.playlist();

		if (playlist == null || !ClientPlayNetworking.canSend(Payloads.Setup.TYPE)) {
			return false;
		}

		ClientPlayNetworking.send(new Payloads.Setup(playlist.url(), playlist.username(), playlist.password()));
		return true;
	}

	/** Stops everything, when leaving a world or a server. */
	public void clear() {
		if (ticksUntilSave > 0) {
			ticksUntilSave = 0;
			config.save();
		}

		images.clear();
		screens.values().forEach(screen -> screen.stop(false));
		screens.clear();
		dimension = null;
	}

	/** The screens of the current dimension. */
	Collection<ClientScreen> visible() {
		Minecraft minecraft = Minecraft.getInstance();
		boolean here = minecraft.level != null && minecraft.level.dimension().identifier().equals(dimension);
		return here && config.enabled ? screens.values() : List.of();
	}

	/**
	 * What the closest screen looks like.
	 *
	 * @param texture null without a picture
	 * @param title empty when nothing is selected
	 * @param message what it says instead of showing a picture, or null
	 */
	public record Preview(double wallAspect, Identifier texture, double pictureAspect, String title, Component message) {
	}

	/** Returns null without a screen around the player. */
	public Preview preview() {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player == null) {
			return null;
		}

		Vec3 position = minecraft.player.getEyePosition();
		return visible().stream()
				.filter(screen -> distance(screen, position) <= config.viewDistance)
				.min(Comparator.comparingDouble(screen -> distance(screen, position)))
				.map(screen -> {
					ScreenTexture texture = screen.texture();
					ScreenArea area = screen.info().area();
					return new Preview((double) area.width() / area.height(), texture == null ? null : texture.location(),
							texture == null ? 1 : texture.aspect(), screen.info().title(), screen.message());
				}).orElse(null);
	}

	/** Number of screens showing a picture; used by the tests. */
	public int playingCount() {
		return (int) screens.values().stream().filter(screen -> screen.isShowingVideo()).count();
	}

	/** Audio samples played by all screens; used by the tests. */
	public long playedSamples() {
		return screens.values().stream().filter(screen -> screen.player() != null).mapToLong(screen -> screen.player().playedSamples()).sum();
	}

	void tick(Minecraft minecraft) {
		if (ticksUntilSave > 0 && --ticksUntilSave == 0) {
			config.save();
		}

		if (minecraft.level == null) {
			clear();
			return;
		}

		if (screens.isEmpty() || minecraft.player == null || !ClientPlayNetworking.canSend(Payloads.Watch.TYPE)) {
			return;
		}

		Vec3 position = minecraft.player.getEyePosition();
		int range = Math.min(config.viewDistance, serverViewDistance);
		Set<ClientScreen> wanted = new HashSet<>();

		if (Natives.isReady()) {
			visible().stream()
					.filter(screen -> screen.info().playing())
					.filter(screen -> distance(screen, position) <= range + (screen.isWatching() ? HYSTERESIS : 0))
					.sorted(Comparator.comparingDouble(screen -> distance(screen, position)))
					.limit(config.maxScreens)
					.forEach(wanted::add);
		}

		// Stop first, which can free a connection for the screens that start.
		screens.values().stream().filter(screen -> !wanted.contains(screen)).forEach(screen -> screen.setWatching(false));
		wanted.forEach(screen -> screen.setWatching(true));

		for (ClientScreen screen : screens.values()) {
			screen.startPlayback();
			screen.acknowledge();

			if (screen.player() != null) {
				screen.player().setMaxHeight(config.maxQuality);
				updateVolume(minecraft, screen);
			}
		}
	}

	private static double distance(ClientScreen screen, Vec3 position) {
		return Math.sqrt(screen.info().area().box().distanceToSqr(position));
	}

	/** From 0, silent, to 1. */
	static float distanceGain(double distance, int hearingDistance, boolean fade) {
		if (!fade) {
			return distance <= hearingDistance ? 1 : 0;
		}

		float linear = (float) Math.max(0, 1 - distance / hearingDistance);
		return linear * linear;
	}

	private void updateVolume(Minecraft minecraft, ClientScreen screen) {
		Camera camera = minecraft.gameRenderer.mainCamera();
		Vec3 position = camera.position();
		double distance = distance(screen, position);
		boolean muted = minecraft.isPaused() || config.muteWhenUnfocused && !minecraft.isWindowActive();
		float gain = muted ? 0 : distanceGain(distance, config.hearingDistance, config.fadeWithDistance);
		gain *= config.volume / 100F * minecraft.options.getFinalSoundSourceVolume(SoundSource.RECORDS);
		float pan = 0;

		if (config.directionalSound) {
			AABB box = screen.info().area().box();
			Vec3 direction = box.getCenter().subtract(position).normalize();
			Vector3fc left = camera.leftVector();
			pan = -(float) (direction.x * left.x() + direction.y * left.y() + direction.z * left.z());
		}

		// The far ear still hears the screen, only softer.
		screen.player().setVolume(gain * (1 - 0.7F * Math.max(0, pan)), gain * (1 - 0.7F * Math.max(0, -pan)));
	}
}
