package io.github.vinconstantin.minecraftiptv;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import io.github.vinconstantin.minecraftiptv.menu.TvMenu;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.menu.PlayQueue;
import io.github.vinconstantin.minecraftiptv.playlist.Catalog;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.playlist.MediaItem;
import io.github.vinconstantin.minecraftiptv.playlist.MediaKind;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;
import io.github.vinconstantin.minecraftiptv.playlist.Season;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;
import io.github.vinconstantin.minecraftiptv.screen.ScreenDetector;
import io.github.vinconstantin.minecraftiptv.screen.ScreenManager;
import io.github.vinconstantin.minecraftiptv.screen.ScreenStorage;
import io.github.vinconstantin.minecraftiptv.screen.TvScreen;
import io.github.vinconstantin.minecraftiptv.youtube.YouTube;

/** The {@code /iptv} command. Every subcommand acts on the screen the player is looking at. */
public final class IptvCommand {
	private static final Predicate<CommandSourceStack> CAN_SETUP = ScreenAccess.command(ScreenAccess::canSetup, false);
	private static final Predicate<CommandSourceStack> CAN_USE = ScreenAccess.command(ScreenAccess::canUse, true);
	private static final double REACH = 64;
	private static final int MAX_SUGGESTIONS = 50;
	private static final int MAX_RESULTS = 15;
	private static final Pattern EPISODE = Pattern.compile("(.*?)\\s*\\bS(\\d+)\\s*E(\\d+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern RELATIVE_TIME = Pattern.compile("([+-])(\\d{1,6})");
	private static final Pattern TIME = Pattern.compile("(?:(?:(\\d{1,2}):)?(\\d{1,3}):)?(\\d{1,6})");
	private static final SimpleCommandExceptionType NOT_A_SCREEN = new SimpleCommandExceptionType(message("not_a_screen"));
	private static final SimpleCommandExceptionType NOT_CONFIGURED = new SimpleCommandExceptionType(message("not_configured"));
	private static final SimpleCommandExceptionType NOT_A_WALL = new SimpleCommandExceptionType(message("not_a_wall"));
	private static final SimpleCommandExceptionType NOTHING_PLAYING = new SimpleCommandExceptionType(message("nothing_playing"));
	private static final SimpleCommandExceptionType NOT_SEEKABLE = new SimpleCommandExceptionType(message("not_seekable"));
	private static final SimpleCommandExceptionType INVALID_TIME = new SimpleCommandExceptionType(message("invalid_time"));

	private IptvCommand() {
	}

	static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("iptv").requires(ScreenAccess.command(context -> ScreenAccess.canUse(context) || ScreenAccess.canSetup(context), true));
		root.executes(IptvCommand::openOrHelp);
		root.then(Commands.literal("help").executes(IptvCommand::help));
		root.then(Commands.literal("set").requires(CAN_SETUP)
				.then(Commands.argument("playlist", StringArgument.greedyString()).executes(IptvCommand::set)));
		root.then(Commands.literal("remove").requires(CAN_SETUP).executes(IptvCommand::remove));
		root.then(Commands.literal("refresh").requires(CAN_SETUP).executes(IptvCommand::refresh));
		root.then(Commands.literal("info").executes(IptvCommand::info));
		root.then(Commands.literal("menu").requires(CAN_USE).executes(IptvCommand::menu));
		root.then(playCommand("channel", MediaKind.LIVE));
		root.then(playCommand("movie", MediaKind.MOVIE));
		root.then(playCommand("series", MediaKind.SERIES));
		root.then(Commands.literal("youtube").requires(CAN_USE).executes(context -> youtube(context, ""))
				.then(Commands.argument("text", StringArgument.greedyString()).executes(context -> youtube(context, StringArgument.getString(context, "text")))));
		root.then(Commands.literal("search").requires(CAN_USE)
				.then(Commands.argument("text", StringArgument.greedyString()).executes(IptvCommand::search)));
		root.then(Commands.literal("next").requires(CAN_USE).executes(context -> step(context, 1)));
		root.then(Commands.literal("prev").requires(CAN_USE).executes(context -> step(context, -1)));
		root.then(Commands.literal("play").requires(CAN_USE).executes(context -> setPlaying(context, true)));
		root.then(Commands.literal("pause").requires(CAN_USE).executes(context -> setPlaying(context, false)));
		root.then(Commands.literal("stop").requires(CAN_USE).executes(IptvCommand::stop));
		root.then(Commands.literal("seek").requires(CAN_USE)
				.then(Commands.argument("time", StringArgument.greedyString()).executes(IptvCommand::seek)));
		// Shorthand: /iptv <server> <username> <password> [title]
		root.then(Commands.argument("playlist", StringArgument.greedyString()).requires(CAN_SETUP).executes(IptvCommand::set));
		dispatcher.register(root);
	}

	private static LiteralArgumentBuilder<CommandSourceStack> playCommand(String name, MediaKind kind) {
		return Commands.literal(name).requires(CAN_USE)
				.then(Commands.argument("title", StringArgument.greedyString())
						.suggests(SuggestionProviders.serverOnly((server, context, builder) -> suggest(context.getSource().entity(), builder, kind)))
						.executes(context -> play(context, kind)));
	}

	private static MutableComponent message(String key, Object... args) {
		return Component.translatable("minecraftiptv.command." + key, args);
	}

	private static BlockHitResult lookedAt(ServerPlayer player) {
		Vec3 from = player.getEyePosition();
		Vec3 to = from.add(player.getLookAngle().scale(REACH));
		return player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
	}

	private static Optional<TvScreen> findScreen(ServerPlayer player) {
		BlockHitResult hit = lookedAt(player);

		if (hit.getType() != HitResult.Type.BLOCK) {
			return Optional.empty();
		}

		return ScreenStorage.of(player.level()).all().stream()
				.filter(screen -> screen.area().facing() == hit.getDirection() && screen.area().contains(hit.getBlockPos()))
				.findFirst();
	}

	private static TvScreen screen(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		return findScreen(context.getSource().getPlayerOrException()).orElseThrow(NOT_CONFIGURED::create);
	}

	private static ServerLevel level(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		return context.getSource().getPlayerOrException().level();
	}

	private static MediaItem media(TvScreen screen) throws CommandSyntaxException {
		return screen.media().orElseThrow(NOTHING_PLAYING::create);
	}

	private static ScreenDetector.Result detect(ServerPlayer player) throws CommandSyntaxException {
		BlockHitResult hit = lookedAt(player);
		ServerLevel level = player.level();

		if (hit.getType() != HitResult.Type.BLOCK || !ScreenManager.isScreenBlock(level, hit.getBlockPos())) {
			throw NOT_A_SCREEN.create();
		} else if (hit.getDirection().getAxis().isVertical()) {
			throw NOT_A_WALL.create();
		}

		int maxSize = MinecraftIptv.screens().config().maxScreenSize;
		return ScreenDetector.detect(hit.getBlockPos(), hit.getDirection(), maxSize,
				pos -> level.hasChunkAt(pos) && ScreenManager.isScreenBlock(level, pos));
	}

	/** Runs the action on the server thread once the content is available, or reports why it is not. */
	private static <T> void whenLoaded(CommandSourceStack source, PlaylistSource playlist, Function<Catalog, CompletableFuture<T>> content,
			Consumer<T> action) {
		MinecraftIptv.screens().catalogs().load(playlist).thenCompose(content).whenCompleteAsync((value, error) -> {
			if (error != null) {
				source.sendFailure(message("playlist_failed", CatalogLoader.describe(error)));
			} else {
				action.accept(value);
			}
		}, source.getServer());
	}

	private static int help(CommandContext<CommandSourceStack> context) {
		context.getSource().sendSuccess(() -> message("help"), false);
		return 1;
	}

	/** The player typed the command alone, and has no default playlist. */
	private static int openOrHelp(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		ServerPlayer player = context.getSource().getPlayer();
		return player != null && openMenu(player) ? 1 : help(context);
	}

	private static boolean openMenu(ServerPlayer player) {
		Optional<TvScreen> screen = ScreenAccess.canUse(player.getPermissionContext()) ? findScreen(player) : Optional.empty();
		screen.ifPresent(found -> MinecraftIptv.screens().openMenu(player.level(), found.id()));
		return screen.isPresent();
	}

	/** The player typed the command alone, and has a default playlist. */
	static void onSetup(ServerPlayer player, Payloads.Setup payload) {
		CommandSourceStack source = player.createCommandSourceStack();

		if (!ScreenAccess.canSetup(player.getPermissionContext())) {
			if (!openMenu(player)) {
				source.sendFailure(message("no_setup_permission"));
			}

			return;
		}

		try {
			PlaylistSource playlist = PlaylistSource.of(payload.url(), payload.username(), payload.password());
			Optional<TvScreen> existing = findScreen(player);

			// Nothing to change: keep what it is playing.
			if (existing.isPresent() && existing.get().source().equals(playlist) && existing.get().area().equals(detect(player).area())) {
				openMenu(player);
			} else {
				set(source, new PlaylistSource.Parsed(playlist, ""));
			}
		} catch (PlaylistException e) {
			source.sendFailure(Component.literal(e.getMessage()));
		} catch (CommandSyntaxException e) {
			source.sendFailure(ComponentUtils.fromMessage(e.getRawMessage()));
		}
	}

	private static int set(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		try {
			return set(context.getSource(), PlaylistSource.parse(StringArgument.getString(context, "playlist")));
		} catch (PlaylistException e) {
			context.getSource().sendFailure(Component.literal(e.getMessage()));
			return 0;
		}
	}

	private static int set(CommandSourceStack source, PlaylistSource.Parsed parsed) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ScreenDetector.Result result = detect(player);
		ServerLevel level = player.level();

		if (result.problem() != null) {
			source.sendFailure(problem(result));
			return 0;
		}

		ScreenArea area = result.area();
		MinecraftIptv.screens().catalogs().forget(parsed.source());
		source.sendSuccess(() -> message("loading"), false);
		whenLoaded(source, parsed.source(), CompletableFuture::completedFuture, catalog -> {
			UUID id = UUID.randomUUID();
			MinecraftIptv.screens().put(level, TvScreen.create(id, area, parsed.source(), catalog.maxConnections()));
			source.sendSuccess(() -> message("created", area.width(), area.height()), false);

			if (!parsed.query().isEmpty()) {
				playTitle(source, level, id, parsed.source(), parsed.query());
			}
		});
		return 1;
	}

	/** The optional title at the end of the setup command: "movie:name", "series:name S01E02", "channel:name" or just a channel name. */
	private static void playTitle(CommandSourceStack source, ServerLevel level, UUID id, PlaylistSource playlist, String title) {
		int colon = title.indexOf(':');
		String prefix = colon < 0 ? "" : title.substring(0, colon).toLowerCase(Locale.ROOT);
		MediaKind kind = switch (prefix) {
			case "movie" -> MediaKind.MOVIE;
			case "series" -> MediaKind.SERIES;
			default -> MediaKind.LIVE;
		};
		String query = kind != MediaKind.LIVE || prefix.equals("channel") ? title.substring(colon + 1) : title;
		playTitle(source, level, id, playlist, kind, query);
	}

	private static void playTitle(CommandSourceStack source, ServerLevel level, UUID id, PlaylistSource playlist, MediaKind kind, String query) {
		whenLoaded(source, playlist, catalog -> resolve(catalog, kind, query), found -> found.ifPresentOrElse(media -> {
			MinecraftIptv.screens().play(level, id, media);
			source.sendSuccess(() -> message("playing", media.name()), false);
		}, () -> source.sendFailure(message("no_match", query))));
	}

	/** Finds something that can be played: for a show, one of its episodes. */
	private static CompletableFuture<Optional<MediaItem>> resolve(Catalog catalog, MediaKind kind, String query) {
		if (kind != MediaKind.SERIES) {
			return catalog.best(kind, query);
		}

		Matcher matcher = EPISODE.matcher(query.strip());
		boolean precise = matcher.matches();
		int season = precise ? Integer.parseInt(matcher.group(2)) : -1;
		int episode = precise ? Integer.parseInt(matcher.group(3)) : 1;
		return catalog.best(kind, precise ? matcher.group(1) : query).thenCompose(show -> {
			if (show.isEmpty()) {
				return CompletableFuture.completedFuture(Optional.empty());
			}

			return catalog.seasons(show.get().id()).thenApply(seasons -> seasons.stream()
					.filter(candidate -> !precise || candidate.number() == season)
					.findFirst()
					.map(Season::episodes)
					.filter(episodes -> episode >= 1 && episode <= episodes.size())
					.map(episodes -> episodes.get(episode - 1)));
		});
	}

	private static int play(CommandContext<CommandSourceStack> context, MediaKind kind) throws CommandSyntaxException {
		TvScreen screen = screen(context);
		playTitle(context.getSource(), level(context), screen.id(), screen.source(), kind, StringArgument.getString(context, "title"));
		return 1;
	}

	/** Opens YouTube on the screen, or plays the best match. Black concrete without a playlist becomes a screen for YouTube only. */
	private static int youtube(CommandContext<CommandSourceStack> context, String query) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ScreenManager manager = MinecraftIptv.screens();
		YouTube youtube = manager.youtube();

		if (youtube == null) {
			source.sendFailure(message("youtube_disabled"));
			return 0;
		}

		Optional<TvScreen> existing = findScreen(player);
		UUID id = existing.map(TvScreen::id).orElseGet(UUID::randomUUID);

		if (existing.isEmpty()) {
			if (!ScreenAccess.canSetup(player.getPermissionContext())) {
				throw NOT_CONFIGURED.create();
			}

			ScreenDetector.Result result = detect(player);

			if (result.problem() != null) {
				source.sendFailure(problem(result));
				return 0;
			}

			ScreenArea area = result.area();
			manager.put(player.level(), TvScreen.create(id, area, PlaylistSource.YOUTUBE, 0));
			source.sendSuccess(() -> message("created", area.width(), area.height()), false);
		}

		if (query.isBlank() || !youtube.isReady()) {
			manager.openYouTube(player.level(), id, "");
			return 1;
		}

		ServerLevel level = player.level();
		source.sendSuccess(() -> message("youtube_searching"), false);
		youtube.search(query).thenApply(results -> PlayQueue.of(results, YouTube.isPlaylist(query))).whenCompleteAsync((found, error) -> {
			if (error != null) {
				source.sendFailure(Component.literal(CatalogLoader.describe(error)));
			} else if (found.items().isEmpty()) {
				source.sendFailure(message("no_match", query));
			} else {
				manager.play(level, id, found);
				source.sendSuccess(() -> message("playing", found.items().getFirst().name()), false);
			}
		}, source.getServer());
		return 1;
	}

	private static Component problem(ScreenDetector.Result result) {
		return switch (result.problem()) {
			case TOO_LARGE -> message("too_large", MinecraftIptv.screens().config().maxScreenSize);
			case NOT_RECTANGULAR -> message("not_rectangular", result.blocks(), result.width(), result.height());
		};
	}

	private static int remove(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		MinecraftIptv.screens().remove(level(context), screen(context).id());
		context.getSource().sendSuccess(() -> message("removed"), false);
		return 1;
	}

	private static int refresh(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		TvScreen screen = screen(context);
		CommandSourceStack source = context.getSource();
		MinecraftIptv.screens().catalogs().forget(screen.source());
		source.sendSuccess(() -> message("loading"), false);
		whenLoaded(source, screen.source(), CompletableFuture::completedFuture, catalog -> source.sendSuccess(() -> message("refreshed"), false));
		return 1;
	}

	private static int info(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		TvScreen screen = screen(context);
		Component title = screen.media().<Component>map(media -> Component.literal(media.name())).orElse(message("info.nothing"));
		Component state = message(screen.isPlaying() ? "info.playing" : "info.stopped");
		context.getSource().sendSuccess(() -> message("info", screen.area().width(), screen.area().height(), title, state), false);
		return 1;
	}

	private static int menu(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		MinecraftIptv.screens().openMenu(level(context), screen(context).id());
		return 1;
	}

	private static int setPlaying(CommandContext<CommandSourceStack> context, boolean playing) throws CommandSyntaxException {
		TvScreen screen = screen(context);
		MediaItem media = media(screen);
		MinecraftIptv.screens().setPlaying(level(context), screen.id(), playing);
		context.getSource().sendSuccess(() -> message(playing ? "playing" : "paused", media.name()), false);
		return 1;
	}

	private static int stop(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		TvScreen screen = screen(context);
		media(screen);
		MinecraftIptv.screens().stop(level(context), screen.id());
		context.getSource().sendSuccess(() -> message("stopped"), false);
		return 1;
	}

	private static int step(CommandContext<CommandSourceStack> context, int offset) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerLevel level = level(context);
		TvScreen screen = screen(context);
		media(screen);
		MinecraftIptv.screens().step(level, screen.id(), offset, found -> {
			if (found) {
				ScreenStorage.of(level).get(screen.id()).media().ifPresent(media -> source.sendSuccess(() -> message("playing", media.name()), false));
			} else {
				source.sendFailure(message("no_next"));
			}
		});
		return 1;
	}

	private static int seek(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		TvScreen screen = screen(context);

		if (media(screen).isLive()) {
			throw NOT_SEEKABLE.create();
		}

		String text = StringArgument.getString(context, "time").strip();
		Matcher relative = RELATIVE_TIME.matcher(text);
		Matcher absolute = TIME.matcher(text);
		ScreenManager manager = MinecraftIptv.screens();
		double target;

		if (relative.matches()) {
			int offset = Integer.parseInt(relative.group(2));
			target = manager.current(level(context), screen.id()).position() + (relative.group(1).equals("-") ? -offset : offset);
		} else if (absolute.matches()) {
			target = number(absolute.group(1)) * 3600 + number(absolute.group(2)) * 60 + number(absolute.group(3));
		} else {
			throw INVALID_TIME.create();
		}

		manager.seek(level(context), screen.id(), target);
		int seconds = (int) Math.max(0, target);
		String time = String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
		context.getSource().sendSuccess(() -> message("seeking", time), false);
		return 1;
	}

	private static int number(String text) {
		return text == null ? 0 : Integer.parseInt(text);
	}

	private static int search(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		TvScreen screen = screen(context);
		String text = StringArgument.getString(context, "text");
		List<MediaKind> kinds = List.of(MediaKind.LIVE, MediaKind.MOVIE, MediaKind.SERIES);
		whenLoaded(source, screen.source(), catalog -> catalog.search(kinds, text), matches -> {
			if (matches.isEmpty()) {
				source.sendFailure(message("no_match", text));
				return;
			}

			source.sendSuccess(() -> message("results", matches.size(), text), false);

			for (MediaItem item : matches.subList(0, Math.min(MAX_RESULTS, matches.size()))) {
				source.sendSuccess(() -> result(item), false);
			}

			if (matches.size() > MAX_RESULTS) {
				source.sendSuccess(() -> message("results.more", matches.size() - MAX_RESULTS).withStyle(ChatFormatting.GRAY), false);
			}
		});
		return 1;
	}

	private static Component result(MediaItem item) {
		String subcommand = switch (item.kind()) {
			case LIVE -> "channel";
			case MOVIE -> "movie";
			case SERIES, EPISODE -> "series";
			case YOUTUBE, YOUTUBE_LIVE -> "youtube";
		};
		String command = "/iptv " + subcommand + " #" + item.id();
		MutableComponent line = Component.literal("> " + item.name()).withStyle(style -> style
				.withColor(ChatFormatting.AQUA)
				.withClickEvent(new ClickEvent.RunCommand(command))
				.withHoverEvent(new HoverEvent.ShowText(message("results.click"))));
		MutableComponent detail = Component.literal("  ").append(Component.translatable("minecraftiptv.menu." + TvMenu.kindKey(item.kind())));

		if (!item.category().isEmpty()) {
			detail.append(" - " + item.category());
		}

		return line.append(detail.withStyle(ChatFormatting.DARK_GRAY));
	}

	private static CompletableFuture<Suggestions> suggest(Entity entity, SuggestionsBuilder builder, MediaKind kind) {
		Optional<TvScreen> screen = entity instanceof ServerPlayer player ? findScreen(player) : Optional.empty();

		if (screen.isEmpty()) {
			return builder.buildFuture();
		}

		return MinecraftIptv.screens().catalogs().load(screen.get().source())
				.thenCompose(catalog -> catalog.search(List.of(kind), builder.getRemaining()))
				.handle((matches, error) -> {
					if (matches != null) {
						Set<String> names = new HashSet<>();
						matches.stream().limit(MAX_SUGGESTIONS).forEach(item -> {
							// Several items can share a name: only their id tells them apart.
							if (names.add(item.name())) {
								builder.suggest(item.name(), Component.literal(item.category()));
							} else {
								builder.suggest("#" + item.id(), Component.literal(item.name() + " - " + item.category()));
							}
						});
					}

					return builder.build();
				});
	}
}
