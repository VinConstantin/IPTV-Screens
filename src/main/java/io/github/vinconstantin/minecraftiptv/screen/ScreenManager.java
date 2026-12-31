package io.github.vinconstantin.minecraftiptv.screen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import io.github.vinconstantin.minecraftiptv.ScreenAccess;
import io.github.vinconstantin.minecraftiptv.ServerConfig;
import io.github.vinconstantin.minecraftiptv.menu.MenuView;
import io.github.vinconstantin.minecraftiptv.menu.PlayQueue;
import io.github.vinconstantin.minecraftiptv.menu.Thumbnails;
import io.github.vinconstantin.minecraftiptv.menu.TvMenu;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.net.ScreenInfo;
import io.github.vinconstantin.minecraftiptv.playlist.Catalog;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;
import io.github.vinconstantin.minecraftiptv.relay.FileSession;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.relay.StreamRelay;
import io.github.vinconstantin.minecraftiptv.relay.StreamStatus;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/** Server side of the mod: owns the screens and decides who receives what. Server thread only. */
public final class ScreenManager implements AutoCloseable {
	private static final long RELAY_LINGER_NANOS = 10_000_000_000L;
	/** A menu that hides a playing video closes by itself. */
	private static final long MENU_TIMEOUT_NANOS = 60_000_000_000L;
	private static final int RANGE_TOLERANCE = 24;
	/** Viewers are a little behind the clock, because of their buffer. */
	private static final double DIRECT_END_SECONDS = 3;
	private static final int MAX_DIRECT_SECONDS = 48 * 3600;

	private record ViewerKey(UUID player, UUID screen) {
	}

	/** @param screen null for channels, which screens can share; files have a position of their own */
	private record RelayKey(PlaylistSource source, String url, UUID screen) {
		private static RelayKey of(TvScreen screen, MediaItem media) {
			return new RelayKey(screen.source(), media.url(), media.isLive() ? null : screen.id());
		}
	}

	private record Closing(PlaylistSource source, StreamRelay relay) {
	}

	/**
	 * @param relay null while waiting for the provider's connection limit, or for a direct one
	 * @param direct whether the viewer does not need a relay
	 */
	private record Watching(int session, ResourceKey<Level> dimension, StreamRelay relay, boolean direct) {
	}

	/**
	 * A YouTube video, which every viewer gets from the site by themselves. YouTube refuses many servers, but not the players.
	 * The server only has the clock that keeps them together. It starts once the first viewer sees something.
	 */
	private static final class DirectVideo {
		private final ServerLevel level;
		private final FileSession file;
		private final double from;
		/** 0 before it starts. */
		private long startedAt;
		private long lastViewed = System.nanoTime();

		private DirectVideo(ServerLevel level, FileSession file) {
			this.level = level;
			this.file = file;
			from = file.position();
		}

		private double elapsed() {
			return startedAt == 0 ? 0 : (System.nanoTime() - startedAt) / 1e9;
		}

		private void update() {
			if (startedAt != 0) {
				file.setPosition(Math.min(from + elapsed(), file.duration()));
			}
		}

		private boolean hasEnded() {
			return startedAt != 0 && from + elapsed() > file.duration() + DIRECT_END_SECONDS;
		}
	}

	private static final class OpenMenu {
		private final TvMenu menu;
		private long lastUsed = System.nanoTime();

		private OpenMenu(TvMenu menu) {
			this.menu = menu;
		}
	}

	private final MinecraftServer server;
	private final ServerConfig config;
	/** Null when the server does not allow it. */
	private final YouTube youtube;
	private final CatalogLoader catalogs = new CatalogLoader();
	private final Thumbnails thumbnails = new Thumbnails();
	private final Map<RelayKey, StreamRelay> relays = new HashMap<>();
	/** Relays that were told to close, but may still be connected. */
	private final List<Closing> closing = new ArrayList<>();
	/** Progress of the movies and episodes that are being relayed, by screen. */
	private final Map<UUID, FileSession> files = new HashMap<>();
	private final Map<UUID, DirectVideo> directs = new HashMap<>();
	/** Languages of the current movie or episode, also kept during a pause. */
	private final Map<UUID, MediaTracks> tracks = new HashMap<>();
	/** The last languages each viewer was told about. */
	private final Map<ViewerKey, MediaTracks> sentTracks = new HashMap<>();
	private final Map<UUID, OpenMenu> menus = new HashMap<>();
	private final Map<UUID, PlayQueue> queues = new HashMap<>();
	private final Map<ViewerKey, Watching> viewers = new HashMap<>();
	private final Map<UUID, Integer> sessions = new HashMap<>();
	private final Map<UUID, ResourceKey<Level>> syncedDimensions = new HashMap<>();
	private int nextSession = 1;
	private int ticks;

	public ScreenManager(MinecraftServer server, ServerConfig config) {
		this.server = server;
		this.config = config;
		youtube = config.youtube ? new YouTube(FabricLoader.getInstance().getGameDir().resolve("iptv-screens").resolve("youtube"), () -> 1080) : null;
	}

	public ServerConfig config() {
		return config;
	}

	public CatalogLoader catalogs() {
		return catalogs;
	}

	/** Null when the server does not allow it. */
	public YouTube youtube() {
		return youtube;
	}

	public static boolean isScreenBlock(Level level, BlockPos pos) {
		return level.getBlockState(pos).getBlock() == Blocks.CONCRETE.black();
	}

	// ---- Changing screens ----

	/** Adds or updates a screen, replacing any other screen that used the same blocks. */
	public void put(ServerLevel level, TvScreen screen) {
		ScreenStorage storage = ScreenStorage.of(level);

		for (TvScreen other : List.copyOf(storage.all())) {
			if (!other.id().equals(screen.id()) && other.area().overlaps(screen.area())) {
				forget(storage, other.id());
			}
		}

		storage.put(screen);
		stopViewers(screen.id());
		closeFile(screen.id());
		sessions.put(screen.id(), nextSession++);
		syncAll(level);
	}

	public void remove(ServerLevel level, UUID id) {
		forget(ScreenStorage.of(level), id);
		syncAll(level);
	}

	private void forget(ScreenStorage storage, UUID id) {
		storage.remove(id);
		stopViewers(id);
		closeFile(id);
		sessions.remove(id);
		menus.remove(id);
		tracks.remove(id);
		queues.remove(id);
	}

	/** Starts anything from the beginning. */
	public void play(ServerLevel level, UUID id, MediaItem media) {
		play(level, id, media, 0, PlayQueue.EMPTY);
	}

	/** Starts the first video of a list. */
	public void play(ServerLevel level, UUID id, PlayQueue queue) {
		play(level, id, queue.items().getFirst(), 0, queue);
	}

	private void play(ServerLevel level, UUID id, MediaItem media, double position, PlayQueue queue) {
		TvScreen screen = current(level, id);

		if (screen != null) {
			menus.remove(id);
			tracks.remove(id);
			queues.put(id, queue);
			put(level, screen.withMedia(Optional.of(media), position));
			sendMenu(level, id);
		}
	}

	public void setPlaying(ServerLevel level, UUID id, boolean playing) {
		TvScreen screen = current(level, id);

		if (screen != null && screen.media().isPresent() && screen.playing() != playing) {
			put(level, screen.withPlaying(playing));
		}
	}

	/** Has no effect on channels. */
	public void seek(ServerLevel level, UUID id, double seconds) {
		TvScreen screen = current(level, id);

		if (screen != null && screen.media().isPresent() && !screen.media().get().isLive()) {
			FileSession file = files.get(id);
			double end = file == null || file.duration() <= 0 ? Double.MAX_VALUE : Math.max(0, file.duration() - 5);
			put(level, screen.withPosition(Math.clamp(seconds, 0, end)));
		}
	}

	/** Changes the language of a movie or an episode, which continues from where it was. */
	private void selectTrack(ServerLevel level, UUID id, boolean subtitles, int index) {
		TvScreen screen = current(level, id);
		MediaTracks available = tracks.get(id);

		if (screen == null || available == null) {
			return;
		}

		List<MediaTracks.Track> list = subtitles ? available.subtitles() : available.audios();

		if (index == (subtitles ? available.subtitle() : available.audio()) || index >= list.size() || index < 0 && !subtitles) {
			return;
		}

		Optional<MediaTracks.Choice> choice = index < 0 ? Optional.empty() : Optional.of(MediaTracks.Choice.of(list, index));
		tracks.put(id, new MediaTracks(available.audios(), available.subtitles(), subtitles ? available.audio() : index,
				subtitles ? Math.max(-1, index) : available.subtitle()));
		put(level, subtitles ? screen.withTracks(screen.audio(), choice) : screen.withTracks(choice, screen.subtitles()));
	}

	/** Back to the menu, with nothing selected. */
	public void stop(ServerLevel level, UUID id) {
		TvScreen screen = current(level, id);

		if (screen != null) {
			menus.remove(id);
			tracks.remove(id);
			put(level, screen.withMedia(Optional.empty(), 0));
		}
	}

	/** Plays the next or previous channel or episode. The callback receives false when there is none. */
	public void step(ServerLevel level, UUID id, int offset, Consumer<Boolean> callback) {
		TvScreen screen = ScreenStorage.of(level).get(id);

		if (screen == null || screen.media().isEmpty()) {
			callback.accept(false);
			return;
		}

		MediaItem media = screen.media().get();

		if (media.kind().isYouTube()) {
			PlayQueue queue = queues.getOrDefault(id, PlayQueue.EMPTY);
			Optional<MediaItem> next = queue.step(media, offset);
			next.ifPresent(video -> play(level, id, video, 0, queue));
			callback.accept(next.isPresent());
			return;
		}

		catalogs.load(screen.source()).thenCompose(catalog -> catalog.step(media, offset)).whenCompleteAsync((next, error) -> {
			TvScreen now = ScreenStorage.of(level).get(id);

			// Somebody may have chosen something else meanwhile.
			if (now == null || !now.media().equals(Optional.of(media))) {
				return;
			}

			if (error == null && next.isPresent()) {
				play(level, id, next.get());
				callback.accept(true);
			} else {
				callback.accept(false);
			}
		}, server);
	}

	/** The saved screen, with the live position if it is playing a file. */
	public TvScreen current(ServerLevel level, UUID id) {
		TvScreen screen = ScreenStorage.of(level).get(id);
		updateDirect(id);
		FileSession file = files.get(id);
		return screen == null || file == null ? screen : screen.withPosition(file.position());
	}

	private void onFileEnded(ServerLevel level, UUID id, FileSession file) {
		// Ignore it if the screen moved on in the meantime.
		if (files.get(id) != file) {
			return;
		}

		TvScreen screen = ScreenStorage.of(level).get(id);
		files.remove(id);
		directs.remove(id);

		if (screen != null) {
			// Watching it again starts from the beginning.
			screen = screen.withPosition(0);
			ScreenStorage.of(level).put(screen);
		}

		MediaKind kind = screen == null ? null : screen.media().map(MediaItem::kind).orElse(null);

		if (kind == MediaKind.EPISODE || kind == MediaKind.YOUTUBE && queues.getOrDefault(id, PlayQueue.EMPTY).continues()) {
			step(level, id, 1, found -> {
				if (!found) {
					stop(level, id);
				}
			});
		} else {
			stop(level, id);
		}
	}

	// ---- Menus ----

	public void openMenu(ServerLevel level, UUID id) {
		TvScreen screen = ScreenStorage.of(level).get(id);

		if (screen != null) {
			menu(level, screen).lastUsed = System.nanoTime();
			sendMenu(level, id);
		}
	}

	/** Shows the YouTube page, or what a text finds there. */
	public void openYouTube(ServerLevel level, UUID id, String query) {
		TvScreen screen = ScreenStorage.of(level).get(id);

		if (screen != null) {
			OpenMenu open = menu(level, screen);
			open.lastUsed = System.nanoTime();
			open.menu.openYouTube(query);
		}
	}

	private OpenMenu menu(ServerLevel level, TvScreen screen) {
		UUID id = screen.id();
		return menus.computeIfAbsent(id, key -> new OpenMenu(new TvMenu(server, thumbnails::numberOf, new TvMenu.Host() {
			@Override
			public TvScreen screen() {
				return current(level, id);
			}

			@Override
			public CompletableFuture<Catalog> catalog() {
				return catalogs.load(screen.source());
			}

			@Override
			public YouTube youtube() {
				return youtube;
			}

			@Override
			public void play(MediaItem media, double position, PlayQueue queue) {
				ScreenManager.this.play(level, id, media, position, queue);
			}

			@Override
			public void changed() {
				sendMenu(level, id);
			}
		})));
	}

	private void closeMenu(ServerLevel level, UUID id) {
		menus.remove(id);
		// A screen with nothing to show opens its menu again.
		sendMenu(level, id);
	}

	private void sendMenu(ServerLevel level, UUID id) {
		TvScreen screen = ScreenStorage.of(level).get(id);

		if (screen != null) {
			Payloads.Menu payload = menuPayload(level, screen);

			for (ServerPlayer player : level.players()) {
				if (ServerPlayNetworking.canSend(player, Payloads.Menu.TYPE)) {
					ServerPlayNetworking.send(player, payload);
				}
			}
		}
	}

	private Payloads.Menu menuPayload(ServerLevel level, TvScreen screen) {
		OpenMenu open = screen.media().isEmpty() ? menu(level, screen) : menus.get(screen.id());
		return new Payloads.Menu(screen.id(), Optional.ofNullable(open).map(menu -> menu.menu.view(screen.media().isPresent())));
	}

	public void onAction(ServerPlayer player, Payloads.Action payload) {
		ServerLevel level = player.level();
		UUID id = payload.screen();
		TvScreen screen = ScreenStorage.of(level).get(id);

		if (screen == null || player.isSpectator() || !inRange(player, screen)) {
			return;
		}

		if (!ScreenAccess.canUse(player.getPermissionContext())) {
			player.sendSystemMessage(Component.translatable("minecraftiptv.command.no_permission"));
			return;
		}

		OpenMenu open = menus.get(id);

		if (open != null) {
			open.lastUsed = System.nanoTime();
		}

		switch (payload.action()) {
			case OPEN_MENU -> openMenu(level, id);
			case CLOSE_MENU -> closeMenu(level, id);
			case SET_PLAYING -> setPlaying(level, id, payload.value() != 0);
			case SEEK -> seek(level, id, payload.value());
			case STEP -> step(level, id, payload.value() < 0 ? -1 : 1, found -> { });
			case SET_AUDIO -> selectTrack(level, id, false, payload.value());
			case SET_SUBTITLES -> selectTrack(level, id, true, payload.value());
			case MENU_ENTRY -> {
				if (open != null && !open.menu.click(payload.revision(), payload.value(), ScreenAccess.canSetup(player.getPermissionContext()))) {
					player.sendSystemMessage(Component.translatable("minecraftiptv.command.no_setup_permission"));
				}
			}
			case MENU_BACK -> {
				if (open != null) {
					open.menu.back();
				}
			}
			case MENU_TAB -> {
				if (open != null) {
					open.menu.openTab(MenuView.Tab.values()[Math.floorMod(payload.value(), MenuView.Tab.values().length)]);
				}
			}
			case MENU_SCROLL -> {
				if (open != null) {
					open.menu.scroll(payload.value());
				}
			}
			case MENU_SEARCH -> {
				if (open != null) {
					open.menu.search(payload.text());
				}
			}
		}
	}

	public void onImageRequest(ServerPlayer player, Payloads.ImageRequest payload) {
		thumbnails.get(payload.image()).thenAcceptAsync(data -> {
			if (!player.hasDisconnected()) {
				ServerPlayNetworking.send(player, new Payloads.Image(payload.image(), data));
			}
		}, server);
	}

	// ---- Synchronization ----

	private int session(UUID id) {
		return sessions.computeIfAbsent(id, key -> nextSession++);
	}

	private void syncAll(ServerLevel level) {
		for (ServerPlayer player : level.players()) {
			sync(player);
		}
	}

	private void sync(ServerPlayer player) {
		if (!ServerPlayNetworking.canSend(player, Payloads.Screens.TYPE)) {
			return;
		}

		ServerLevel level = player.level();
		List<ScreenInfo> infos = new ArrayList<>();
		List<TvScreen> screens = List.copyOf(ScreenStorage.of(level).all());

		for (TvScreen screen : screens) {
			infos.add(new ScreenInfo(screen.id(), screen.area(), session(screen.id()), screen.media().map(MediaItem::name).orElse(""),
					screen.media().map(MediaItem::isLive).orElse(true), screen.isPlaying()));
		}

		ServerPlayNetworking.send(player, new Payloads.Screens(level.dimension().identifier(), config.maxViewDistance, infos));

		for (TvScreen screen : screens) {
			ServerPlayNetworking.send(player, menuPayload(level, screen));
		}

		syncedDimensions.put(player.getUUID(), level.dimension());
	}

	// ---- Viewers ----

	public void onWatch(ServerPlayer player, Payloads.Watch payload) {
		ViewerKey key = new ViewerKey(player.getUUID(), payload.screen());
		Watching previous = viewers.remove(key);

		if (previous != null) {
			detach(key, previous);
		}

		if (payload.watching()) {
			watch(player, key, payload.session());
		}
	}

	private void watch(ServerPlayer player, ViewerKey key, int session) {
		ServerLevel level = player.level();
		TvScreen screen = ScreenStorage.of(level).get(key.screen);

		if (screen == null || !screen.isPlaying() || session != session(key.screen) || !inRange(player, screen)) {
			return;
		}

		sentTracks.remove(key);

		if (screen.media().orElseThrow().kind().isYouTube()) {
			viewers.put(key, new Watching(session, level.dimension(), null, true));
			watchDirect(player, level, screen, session);
			return;
		}

		StreamRelay relay = relay(level, screen, screen.media().orElseThrow());
		viewers.put(key, new Watching(session, level.dimension(), relay, false));
		StreamRelay.Viewer viewer = new StreamRelay.Viewer() {
			@Override
			public void onData(byte[] data, boolean discontinuity) {
				ServerPlayNetworking.send(player, new Payloads.Data(key.screen, session, discontinuity, data));
			}

			@Override
			public void onStatus(StreamStatus status, String detail) {
				ServerPlayNetworking.send(player, new Payloads.Status(key.screen, session, status, detail));
			}
		};

		if (relay == null) {
			viewer.onStatus(StreamStatus.FAILED, "This account only allows " + screen.maxConnections() + " stream(s) at the same time");
		} else {
			relay.addViewer(key, viewer);
		}
	}

	private void watchDirect(ServerPlayer player, ServerLevel level, TvScreen screen, int session) {
		UUID id = screen.id();
		MediaItem media = screen.media().orElseThrow();

		if (youtube == null) {
			ServerPlayNetworking.send(player, new Payloads.Status(id, session, StreamStatus.FAILED, "YouTube is turned off on this server"));
			return;
		} else if (!ServerPlayNetworking.canSend(player, Payloads.Direct.TYPE)) {
			ServerPlayNetworking.send(player, new Payloads.Status(id, session, StreamStatus.FAILED, "Update IPTV Screens to version 1.5.0 or later to watch YouTube here"));
			return;
		}

		if (!media.isLive()) {
			DirectVideo direct = directs.computeIfAbsent(id, key -> new DirectVideo(level, new FileSession(screen.position(), screen.audio(), screen.subtitles())));
			direct.lastViewed = System.nanoTime();
			direct.update();
			files.put(id, direct.file);
			ServerPlayNetworking.send(player, new Payloads.Progress(id, (int) direct.file.position(), (int) direct.file.duration()));
		}

		ServerPlayNetworking.send(player, new Payloads.Direct(id, session, media.id(), media.isLive(), screen.audio(), screen.subtitles()));
	}

	/** Somebody opened a YouTube video: now its duration and its languages are known. */
	public void onDirectReport(ServerPlayer player, Payloads.DirectReport payload) {
		UUID id = payload.screen();
		Watching watching = viewers.get(new ViewerKey(player.getUUID(), id));
		DirectVideo direct = directs.get(id);

		if (watching == null || !watching.direct || direct == null || watching.session != payload.session() || payload.session() != session(id)
				|| direct.startedAt != 0) {
			return;
		}

		if (payload.live()) {
			MediaItem media = ScreenStorage.of(direct.level).get(id).media().orElseThrow();

			if (ScreenAccess.canUse(player.getPermissionContext())) {
				play(direct.level, id, new MediaItem(MediaKind.YOUTUBE_LIVE, media.id(), media.name(), media.category(), media.parent(), media.url(), media.image()),
						0, queues.getOrDefault(id, PlayQueue.EMPTY));
			}
		} else if (payload.duration() > 0) {
			direct.file.setDuration(Math.min(payload.duration(), MAX_DIRECT_SECONDS));
			direct.file.setTracks(payload.tracks());
			direct.startedAt = System.nanoTime();
		}
	}

	private void updateDirect(UUID id) {
		DirectVideo direct = directs.get(id);

		if (direct != null) {
			direct.update();
		}
	}

	private void updateDirects() {
		for (ViewerKey key : viewers.keySet()) {
			DirectVideo direct = directs.get(key.screen);

			if (direct != null) {
				direct.lastViewed = System.nanoTime();
			}
		}

		closeDirects(RELAY_LINGER_NANOS);

		for (Map.Entry<UUID, DirectVideo> entry : List.copyOf(directs.entrySet())) {
			entry.getValue().update();

			if (entry.getValue().hasEnded()) {
				onFileEnded(entry.getValue().level, entry.getKey(), entry.getValue().file);
			}
		}
	}

	/** Stops the videos that nobody has been watching for some time, which continue from there later. */
	private void closeDirects(long afterNanos) {
		for (Map.Entry<UUID, DirectVideo> entry : List.copyOf(directs.entrySet())) {
			UUID id = entry.getKey();

			if (viewers.keySet().stream().noneMatch(key -> key.screen.equals(id)) && System.nanoTime() - entry.getValue().lastViewed >= afterNanos) {
				savePosition(id);
				files.remove(id);
				directs.remove(id);
			}
		}
	}

	private boolean inRange(ServerPlayer player, TvScreen screen) {
		double range = config.maxViewDistance + RANGE_TOLERANCE;
		return screen.area().box().distanceToSqr(player.position()) <= range * range;
	}

	/** Returns null when the provider does not allow another simultaneous stream. */
	private StreamRelay relay(ServerLevel level, TvScreen screen, MediaItem media) {
		RelayKey key = RelayKey.of(screen, media);
		StreamRelay existing = relays.get(key);

		if (existing != null) {
			return existing;
		}

		if (screen.maxConnections() > 0) {
			// Make room by dropping the streams of this account that nobody watches anymore.
			closeRelays((other, relay) -> other.source.equals(key.source) && !relay.hasViewers());
			long active = relays.keySet().stream().filter(other -> other.source.equals(key.source)).count();

			if (active >= screen.maxConnections()) {
				return null;
			}
		}

		StreamRelay relay;

		if (media.isLive()) {
			relay = StreamRelay.live(media.url(), media.name());
		} else {
			FileSession file = new FileSession(screen.position(), screen.audio(), screen.subtitles());
			files.put(screen.id(), file);
			Runnable onEnded = () -> server.execute(() -> onFileEnded(level, screen.id(), file));
			relay = StreamRelay.file(media.url(), media.name(), file, onEnded);
		}

		relays.put(key, relay);
		closing.removeIf(old -> !old.relay.isRunning());
		relay.start(closing.stream().filter(old -> old.source.equals(key.source)).map(Closing::relay).toList());
		return relay;
	}

	private void closeRelays(BiPredicate<RelayKey, StreamRelay> condition) {
		relays.entrySet().removeIf(entry -> {
			if (!condition.test(entry.getKey(), entry.getValue())) {
				return false;
			}

			if (entry.getKey().screen != null) {
				savePosition(entry.getKey().screen);
				files.remove(entry.getKey().screen);
			}

			entry.getValue().close();
			closing.add(new Closing(entry.getKey().source, entry.getValue()));
			return true;
		});
	}

	private void closeFile(UUID screen) {
		// The caller already stored the position it wants.
		directs.remove(screen);
		files.remove(screen);
		closeRelays((key, relay) -> screen.equals(key.screen));
	}

	private void savePosition(UUID id) {
		updateDirect(id);
		FileSession file = files.get(id);

		if (file != null) {
			for (ServerLevel level : server.getAllLevels()) {
				TvScreen screen = ScreenStorage.of(level).get(id);

				if (screen != null) {
					ScreenStorage.of(level).put(screen.withPosition(file.position()));
				}
			}
		}
	}

	public void onAck(ServerPlayer player, Payloads.Ack payload) {
		ViewerKey key = new ViewerKey(player.getUUID(), payload.screen());
		Watching watching = viewers.get(key);

		if (watching != null && watching.relay != null && watching.session == payload.session()) {
			watching.relay.acknowledge(key, payload.bytes());
		}
	}

	public void onDisconnect(ServerPlayer player) {
		syncedDimensions.remove(player.getUUID());
		stopViewers(key -> key.player.equals(player.getUUID()));
		sentTracks.keySet().removeIf(key -> key.player.equals(player.getUUID()));
		// Do not wait for a tick: an empty server can stop ticking.
		closeRelays((key, relay) -> !relay.hasViewers());
		closeDirects(0);
	}

	private void stopViewers(UUID screen) {
		stopViewers(key -> key.screen.equals(screen));
	}

	private void stopViewers(Predicate<ViewerKey> condition) {
		viewers.entrySet().removeIf(entry -> {
			if (!condition.test(entry.getKey())) {
				return false;
			}

			detach(entry.getKey(), entry.getValue());
			return true;
		});
	}

	private static void detach(ViewerKey key, Watching watching) {
		if (watching.relay != null) {
			watching.relay.removeViewer(key);
		}
	}

	// ---- Periodic work ----

	public void tick() {
		// Covers joining as well as changing dimension.
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.level().dimension() != syncedDimensions.get(player.getUUID())) {
				sync(player);
			}
		}

		if (++ticks % 20 == 0) {
			removeBrokenScreens();
			updateViewers();
			updateDirects();
			sendProgress();
			closeIdleMenus();
			List.copyOf(menus.values()).forEach(open -> open.menu.tick());
			closeRelays((key, relay) -> relay.idleNanos() > RELAY_LINGER_NANOS);
		}
	}

	private void removeBrokenScreens() {
		for (ServerLevel level : server.getAllLevels()) {
			for (TvScreen screen : List.copyOf(ScreenStorage.of(level).all())) {
				if (!isIntact(level, screen.area())) {
					remove(level, screen.id());
				}
			}
		}
	}

	private static boolean isIntact(ServerLevel level, ScreenArea area) {
		if (!level.hasChunksAt(area.min(), area.max())) {
			return true;
		}

		for (BlockPos pos : BlockPos.betweenClosed(area.min(), area.max())) {
			if (!isScreenBlock(level, pos)) {
				return false;
			}
		}

		return true;
	}

	private void updateViewers() {
		for (Map.Entry<ViewerKey, Watching> entry : List.copyOf(viewers.entrySet())) {
			ViewerKey key = entry.getKey();
			Watching watching = entry.getValue();
			ServerPlayer player = server.getPlayerList().getPlayer(key.player);
			TvScreen screen = player == null || player.level().dimension() != watching.dimension
					? null : ScreenStorage.of(player.level()).get(key.screen);

			if (screen == null || !inRange(player, screen)) {
				viewers.remove(key);
				detach(key, watching);
			} else if (watching.relay == null && !watching.direct && ticks % 60 == 0) {
				watch(player, key, watching.session);
			}
		}
	}

	private void sendProgress() {
		for (ViewerKey key : viewers.keySet()) {
			FileSession file = files.get(key.screen);
			ServerPlayer player = server.getPlayerList().getPlayer(key.player);

			if (file != null && player != null) {
				ServerPlayNetworking.send(player, new Payloads.Progress(key.screen, (int) file.position(), (int) file.duration()));
				MediaTracks available = file.tracks();

				if (available != MediaTracks.NONE && sentTracks.put(key, available) != available) {
					tracks.put(key.screen, available);
					ServerPlayNetworking.send(player, new Payloads.Tracks(key.screen, available));
				}
			}
		}

		if (ticks % 200 == 0) {
			// Survives a crash of the server.
			List.copyOf(files.keySet()).forEach(this::savePosition);
		}
	}

	private void closeIdleMenus() {
		for (ServerLevel level : server.getAllLevels()) {
			for (TvScreen screen : List.copyOf(ScreenStorage.of(level).all())) {
				OpenMenu open = menus.get(screen.id());

				if (open != null && screen.isPlaying() && System.nanoTime() - open.lastUsed > MENU_TIMEOUT_NANOS) {
					closeMenu(level, screen.id());
				}
			}
		}
	}

	/** Called before the last save of the world. */
	@Override
	public void close() {
		closeRelays((key, relay) -> true);
		viewers.clear();
		closeDirects(0);
		menus.clear();
	}
}
