package io.github.vinconstantin.minecraftiptv.client;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.client.gui.IptvOptionsScreen;
import io.github.vinconstantin.minecraftiptv.client.gui.PlaylistScreen;
import io.github.vinconstantin.minecraftiptv.client.gui.SearchScreen;
import io.github.vinconstantin.minecraftiptv.client.media.StreamPlayer;
import io.github.vinconstantin.minecraftiptv.menu.MenuView.Tab;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;
import io.github.vinconstantin.minecraftiptv.relay.MediaTracks;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/** Plays with real screens: every click goes through the use key, aimed at the concrete. */
public class ScreenGameTest implements FabricClientGameTest {
	private static final int WALL_Y = -58;

	private ClientGameTestContext context;
	private FakeProvider provider;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		// The settings of a previous run may still be there.
		context.runOnClient(client -> {
			MinecraftIptvClient.config().settingsKeys = SettingsShortcut.DEFAULT;
			MinecraftIptvClient.config().volume = 100;
			MinecraftIptvClient.config().fadeWithDistance = true;
		});
		String realProvider = System.getenv("IPTV_TEST_PROVIDER");

		if (realProvider != null) {
			testRealProvider(realProvider, System.getenv("IPTV_TEST_COMMANDS").split(";"));
			return;
		}

		String realYouTube = System.getenv("IPTV_TEST_YOUTUBE");

		if (realYouTube != null) {
			testRealYouTube(realYouTube.split(";"));
			return;
		}

		try (FakeProvider provider = new FakeProvider()) {
			this.provider = provider;

			if ("dedicated".equals(System.getenv("IPTV_TEST_PART"))) {
				testDedicatedServer();
				return;
			}

			if ("youtube".equals(System.getenv("IPTV_TEST_PART"))) {
				try (TestSingleplayerContext world = context.worldBuilder().create()) {
					world.getConnection().waitForChunksRender();
					buildWall(world.getServer());
					command("iptv " + provider.url() + " " + FakeProvider.USER + " " + FakeProvider.PASSWORD);
					await("screen", 20, () -> screen() != null && screen().menu() != null);
					testYouTube(world.getServer());
				}

				return;
			}

			TestWorldSave save;

			try (TestSingleplayerContext world = context.worldBuilder().create()) {
				save = world.getWorldSave();
				world.getConnection().waitForChunksRender();
				buildWall(world.getServer());
				testSetup();
				testLive();
				testMovie();
				testSeriesAndSearch();
				testYouTube(world.getServer());
				testOptions();
				command("iptv movie bars");
				await("movie before leaving", 40, () -> screen().isShowingVideo() && screen().info().title().startsWith("Bars"));
				command("iptv seek 45");
				await("position before leaving", 40, () -> screen().isShowingVideo() && screen().position() >= 45);
			}

			await("closed stream after leaving", 10, () -> provider.activeStreams.get() == 0);

			try (TestSingleplayerContext world = save.open()) {
				world.getConnection().waitForChunksRender();
				await("same movie after coming back", 40, () -> screen() != null && screen().isShowingVideo() && screen().position() >= 40);
				check(screen().info().title().startsWith("Bars") && screen().position() < 70, "resumed at " + screen().position());
				testRemoval(world.getServer());
			}

			testDedicatedServer();
			check(provider.refusedStreams.get() == 0, provider.refusedStreams.get() + " streams opened before the previous one was closed");
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private void testDedicatedServer() {
		try (TestDedicatedServerContext server = context.worldBuilder().createServer()) {
			{
				// Not closed by the test framework, since the player leaves by themselves.
				TestDedicatedServerConnection connection = server.connect();
				connection.waitForChunksRender();
				server.runCommand("op @a");
				buildWall(server);
				command("iptv set " + provider.url() + " " + FakeProvider.USER + " " + FakeProvider.PASSWORD + " channel:Channel 7");
				await("video on a dedicated server", 40, () -> screen() != null && screen().isShowingVideo());
				check(screen().info().title().equals("Channel 7"), "wrong channel: " + screen().info().title());
				screenshot("7-dedicated-server");

				// Nobody is close enough: the provider must not be used for nothing.
				server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 400.5 180 0");
				await("closed stream without players nearby", 20, () -> provider.activeStreams.get() == 0);
				server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 10.5 180 0");
				await("video after coming back", 40, () -> screen() != null && screen().isShowingVideo());
				command("iptv movie bars");
				await("movie with sound", 40, () -> screen().isShowingVideo() && screen().info().title().startsWith("Bars")
						&& (MinecraftIptvClient.screens().playedSamples() > 0 || !hasSoundCard()));
				testDirectClock(server);
				command("iptv movie bars");
				await("movie after YouTube", 40, () -> screen().isShowingVideo() && screen().info().title().startsWith("Bars"));
				StreamPlayer player = screen().player();

				// Like a player does it.
				context.setScreen(() -> new PauseScreen(true));
				context.waitTicks(2);
				context.clickScreenButton("menu.disconnect");
				check(player.isClosed(), "the player must stop at once");
				await("closed stream on the empty server", 5, () -> provider.activeStreams.get() == 0);
				long samples = player.playedSamples();
				long until = System.nanoTime() + 2_000_000_000L;
				await("2 seconds outside of the server", 4, () -> System.nanoTime() > until);
				// The piece that was being written can still end: at most 0.2 of these 2 seconds.
				check(player.playedSamples() - samples <= 9600, "the sound continues after leaving the server: " + (player.playedSamples() - samples));
			}

			try (TestDedicatedServerConnection connection = server.connect()) {
				connection.waitForChunksRender();
				await("movie after joining again", 40, () -> screen() != null && screen().isShowingVideo() && screen().info().title().startsWith("Bars"));
			}
		}
	}

	/** On a real server, whose clock goes on while a player is away for a moment. */
	private void testDirectClock(TestDedicatedServerContext server) {
		server.runOnServer(ignored -> {
			FakeYouTube backend = new FakeYouTube(provider, true);
			backend.install(percent -> { });
			MinecraftIptv.screens().youtube().setBackend(backend);
		});
		context.runOnClient(client -> {
			FakeYouTube backend = new FakeYouTube(provider, false);
			backend.install(percent -> { });
			MinecraftIptvClient.youtube().setBackend(backend);
		});
		command("iptv youtube https://youtu.be/video_____4");
		await("YouTube on a server that YouTube blocks", 40, () -> screen().info().title().equals("Video 4") && screen().isShowingVideo() && screen().duration() > 0);
		command("iptv seek 30");
		await("jump on a server", 40, () -> screen().isShowingVideo() && screen().position() >= 30 && screen().duration() > 0);
		long left = System.nanoTime();
		int before = screen().position();
		server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 400.5 180 0");
		await("nothing while away", 10, () -> screen() == null || !screen().isWatching());
		await("5 seconds away", 8, () -> System.nanoTime() - left > 5_000_000_000L);
		server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 10.5 180 0");
		await("YouTube after coming back", 40, () -> screen() != null && screen().isShowingVideo());
		double expected = before + (System.nanoTime() - left) / 1e9;
		check(Math.abs(screen().position() - expected) <= 2.5, "the clock is at " + screen().position() + " instead of " + expected);

		// Without anybody for longer, it waits.
		server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 400.5 180 0");
		long leftAgain = System.nanoTime();
		int last = screen().position();
		await("18 seconds away", 20, () -> System.nanoTime() - leftAgain > 18_000_000_000L);
		server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 10.5 180 0");
		await("YouTube after a long time", 40, () -> screen() != null && screen().isShowingVideo());
		check(screen().position() - last <= 15, "nobody watched, but it went from " + last + " to " + screen().position());
	}

	/** @param login what follows /iptv, @param commands what to play, such as "channel Some Channel" */
	private void testRealProvider(String login, String[] commands) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			buildWall(world.getServer());
			command("iptv " + login);
			await("menu", 60, () -> screen() != null && screen().menu() != null);
			for (Tab tab : List.of(Tab.LIVE, Tab.MOVIES, Tab.SERIES)) {
				openTab(tab);
				await("categories", 60, () -> !screen().menu().entries().isEmpty());
				screenshot("real-menu-" + tab);
				clickButton(box -> box.action() == ScreenAction.MENU_ENTRY && box.value() == 0);
				await("pictures", 20, () -> screen().menu().canGoBack() && !screen().menu().entries().isEmpty());
				context.waitTicks(100);
				screenshot("real-items-" + tab);
			}

			int session = screen().info().session();

			for (int i = 0; i < commands.length; i++) {
				int previous = session;
				command("iptv " + commands[i]);
				await("video of " + commands[i], 60, () -> screen().info().session() != previous && screen().isShowingVideo());
				session = screen().info().session();
				long samples = MinecraftIptvClient.screens().playedSamples();
				long until = System.nanoTime() + 8_000_000_000L;
				await("8 seconds of playback", 12, () -> System.nanoTime() > until);
				long played = MinecraftIptvClient.screens().playedSamples() - samples;
				MinecraftIptv.LOGGER.info("[test] {}: {} samples played in 8 s, position {}/{}", commands[i], played, screen().position(),
						screen().duration());
				openControls();
				screenshot("real-" + i);

				if (screen().hasTrackChoice()) {
					MediaTracks tracks = screen().tracks();
					MinecraftIptv.LOGGER.info("[test] tracks {}", tracks);
					openLanguages();
					screenshot("real-languages-" + i);

					if (screen().duration() > 600) {
						// Nobody talks at the beginning of most movies.
						int opening = screen().info().session();
						command("iptv seek " + (int) (screen().duration() / 3));
						await("jump", 60, () -> screen().info().session() != opening && screen().isShowingVideo());
					}

					for (int subtitle = 0; subtitle < Math.min(tracks.subtitles().size(), 3); subtitle++) {
						int wanted = subtitle;
						int before = screen().info().session();
						openLanguages();
						clickButton(box -> box.action() == ScreenAction.SET_SUBTITLES && box.value() == wanted);
						await("subtitles " + tracks.subtitles().get(wanted), 60, () -> screen().info().session() != before && screen().isShowingVideo());
						long limit = System.nanoTime() + 25_000_000_000L;
						await("some text or 25 seconds", 30, () -> !screen().subtitles().isEmpty() || System.nanoTime() > limit);
						MinecraftIptv.LOGGER.info("[test] visible subtitles: {}", screen().subtitles().size());
						screenshot("real-subtitles-" + i + "-" + subtitle);
					}

					session = screen().info().session();
				}
			}
		}
	}

	private void buildWall(TestServerContext server) {
		server.runCommand("gamemode creative @a");
		server.runCommand("time set noon");
		server.runCommand("fill -8 " + WALL_Y + " 0 7 " + (WALL_Y + 8) + " 0 black_concrete");
		server.runCommand("setblock 0 " + (WALL_Y + 2) + " 10 stone");
		server.runCommand("tp @a 0.5 " + (WALL_Y + 3) + " 10.5 180 0");
		context.waitTicks(20);
	}

	private void testSetup() {
		command("iptv " + provider.url() + " " + FakeProvider.USER + " wrong");
		context.waitTicks(40);
		check(screen() == null, "wrong password must not create a screen");
		context.runOnClient(client -> MinecraftIptvClient.config().setPlaylist(null));
		// Without a default playlist, the command alone asks for one.
		command("iptv");
		await("playlist form", 5, () -> context.computeOnClient(client -> client.gui.screen() instanceof PlaylistScreen));
		context.getInput().typeChars(provider.url() + "/get.php?username=" + FakeProvider.USER + "&password=" + FakeProvider.PASSWORD);
		context.waitTicks(3);
		context.clickScreenButton("minecraftiptv.playlist.test");
		context.waitTicks(40);
		context.takeScreenshot("0-playlist");
		context.clickScreenButton("minecraftiptv.playlist.save_and_use");
		await("menu", 20, () -> screen() != null && screen().menu() != null);
		check(area().width() == 16 && area().height() == 9, "wrong size");
		screenshot("1-home");
		ClientConfig saved = ClientConfig.load();
		check(new PlaylistSource(provider.url(), FakeProvider.USER, FakeProvider.PASSWORD).equals(saved.playlist()), "the default playlist must be saved");
	}

	private void testLive() {
		openTab(Tab.LIVE);
		clickRow("News");
		await("channels", 10, () -> hasRow("Channel 1"));
		aim(0.5F, 0.5F);
		int slot = context.computeOnClient(client -> client.player.getInventory().getSelectedSlot());
		context.getInput().scroll(-1);
		await("one line down", 10, () -> hasRow("Channel 13") && !hasRow("Channel 1"));
		check(slot == context.computeOnClient(client -> client.player.getInventory().getSelectedSlot()), "the hotbar must not scroll");
		clickButton(box -> box.action() == ScreenAction.MENU_SCROLL && box.value() > 0);
		await("the end", 10, () -> hasRow("Channel 20"));
		context.waitTicks(20);
		screenshot("2-channels");
		clickRow("Channel 9");
		await("live video", 40, () -> screen().isShowingVideo());
		check(screen().menu() == null, "the menu must close");
		await("sound", 10, () -> MinecraftIptvClient.screens().playedSamples() > 48_000 || !hasSoundCard());
		aim(0.5F, 0.3F);
		use();
		await("controls", 5, () -> screen().showsControls());
		screenshot("3-live");
		clickButton(box -> box.action() == ScreenAction.STEP && box.value() == 1);
		await("next channel", 40, () -> screen().info().title().equals("Channel 10") && screen().isShowingVideo());
		check(provider.activeStreams.get() == 1, "only one stream may be open, not " + provider.activeStreams.get());
	}

	private void testMovie() {
		command("iptv menu");
		await("menu", 10, () -> screen().menu() != null);
		openTab(Tab.MOVIES);
		await("posters", 10, () -> hasRow("Bars, the Movie (2026)"));
		context.waitTicks(30);
		screenshot("2-movies");
		clickRow("Bars, the Movie (2026)");
		await("movie", 40, () -> screen().isShowingVideo() && screen().info().title().startsWith("Bars") && screen().duration() > 0);
		check(Math.abs(screen().duration() - 90) <= 1, "wrong duration " + screen().duration());
		check(screen().position() < 30, "must start at the beginning, not at " + screen().position());

		openControls();
		ScreenUi.Button track = button(box -> box.action() == ScreenAction.SEEK && box.width() > 100);
		click(track, 0.6F);
		await("jump", 40, () -> screen().isShowingVideo() && screen().position() >= 50 && screen().position() < 75);
		openControls();
		screenshot("4-movie");

		testVolume();
		testLanguages();
		openControls();
		clickButton(box -> box.action() == ScreenAction.SET_PLAYING);
		await("pause", 10, () -> !screen().info().playing());
		await("closed connection", 20, () -> provider.activeStreams.get() == 0);
		check(screen().texture() != null, "the picture must stay during a pause");
		int paused = screen().position();
		clickButton(box -> box.action() == ScreenAction.SET_PLAYING);
		await("resume", 40, () -> screen().isShowingVideo());
		check(Math.abs(screen().position() - paused) < 12, "resumed at " + screen().position() + " instead of " + paused);

		// Reaching the end goes back to the menu.
		command("iptv seek 1:24");
		await("end of the movie", 40, () -> !screen().info().hasMedia() && screen().menu() != null);
	}

	private void testVolume() {
		openControls();
		click(button(box -> box.label().equals("volume")), 0.75F);
		int volume = MinecraftIptvClient.config().volume;
		check(volume >= 145 && volume <= 155, "wrong volume " + volume);
		context.takeScreenshot("4-volume");
		context.getInput().scroll(1);
		context.waitTicks(2);
		check(MinecraftIptvClient.config().volume == volume + 5, "the wheel must change the volume");
		clickButton(box -> box.label().equals("volume mute"));
		check(MinecraftIptvClient.config().volume == 0, "must be muted");
		context.waitTicks(25);
		check(ClientConfig.load().volume == 0, "the volume must be saved");
		clickButton(box -> box.label().equals("volume mute"));
		check(MinecraftIptvClient.config().volume == volume + 5, "must be as loud as before");
		context.runOnClient(client -> MinecraftIptvClient.screens().setVolume(100));
	}

	private void testLanguages() {
		check(screen().tracks().audios().size() == 2 && screen().tracks().subtitles().size() == 3, "wrong tracks " + screen().tracks());
		check(screen().tracks().audio() == 0 && screen().tracks().subtitle() == -1, "wrong default tracks");
		int position = screen().position();
		selectTrack(ScreenAction.SET_AUDIO, 1);
		check(Math.abs(screen().position() - position) < 12, "changing the language moved to " + screen().position() + " from " + position);
		selectTrack(ScreenAction.SET_SUBTITLES, 0);
		check(screen().tracks().audio() == 1, "the audio language must stay");
		await("French subtitles", 15, () -> hasSubtitle("Sous-titre"));
		// They come from the same second of the movie as the picture: number n is visible from 5n - 4.5 to 5n - 0.5.
		String text = screen().subtitles().getFirst().cue().text();
		int number = Integer.parseInt(text.split("\n")[0].replaceAll("\\D", ""));
		check(Math.abs(screen().position() - (5 * number - 2.5)) < 5, text + " at " + screen().position());
		screenshot("4-subtitles");
		selectTrack(ScreenAction.SET_SUBTITLES, 2);
		await("picture subtitles", 15, () -> !screen().subtitles().isEmpty() && screen().subtitleTexture() != null);
		screenshot("4-subtitles-picture");
		selectTrack(ScreenAction.SET_SUBTITLES, 1);
		await("English subtitles", 15, () -> hasSubtitle("Subtitle"));
	}

	private boolean hasSubtitle(String start) {
		return screen().subtitles().stream().anyMatch(subtitle -> subtitle.cue().text().startsWith(start));
	}

	private void selectTrack(ScreenAction action, int index) {
		int session = screen().info().session();
		openLanguages();
		screenshot("4-languages");

		for (int i = 0; i < 100 && context.computeOnClient(client -> ScreenUi.of(screen0(), null, -1, -1).buttons().stream()
				.noneMatch(box -> box.action() == action && box.value() == index)); i++) {
			context.getInput().scroll(-1);
			context.waitTick();
		}

		clickButton(box -> box.action() == action && box.value() == index);
		await(action + " " + index, 40, () -> screen().info().session() != session && screen().isShowingVideo()
				&& (action == ScreenAction.SET_AUDIO ? screen().tracks().audio() : screen().tracks().subtitle()) == index);
	}

	private void openLanguages() {
		if (!screen().showsTracks()) {
			openControls();
			String label = context.computeOnClient(client -> Component.translatable("minecraftiptv.menu.languages").getString());
			clickButton(box -> box.label().equals(label));
			check(screen().showsTracks(), "the languages must open");
		}
	}

	private void openTab(Tab tab) {
		clickButton(box -> box.action() == ScreenAction.MENU_TAB && box.value() == tab.ordinal());
		await("tab " + tab, 15, () -> screen().menu() != null && screen().menu().tab() == tab);
	}

	private void testSeriesAndSearch() {
		screenshot("5-home");
		check(hasRow("Channel 10") && hasRow("Bars, the Movie (2026)"), "recently watched items must be on the home page");
		openTab(Tab.SERIES);
		clickRow("Test Show");
		await("seasons", 10, () -> hasRow("Season 2"));
		clickRow("Season 1");
		clickRow("Test Show S01E01");
		await("episode", 40, () -> screen().isShowingVideo() && screen().info().title().equals("Test Show S01E01"));
		command("iptv seek 85");
		await("next episode after the end", 40, () -> screen().info().title().equals("Test Show S01E02") && screen().isShowingVideo());
		await("the same languages", 5, () -> screen().tracks().audio() == 1 && screen().tracks().subtitle() == 1);
		command("iptv series test show s02e01");
		await("episode by command", 40, () -> screen().info().title().equals("Test Show S02E01") && screen().isShowingVideo());

		command("iptv menu");
		await("menu", 10, () -> screen().menu() != null);
		clickButton(box -> box.action() == ScreenAction.MENU_SEARCH);
		await("search box", 5, () -> context.computeOnClient(client -> client.gui.screen() instanceof SearchScreen));
		context.getInput().typeChars("bars movie");
		context.waitTick();
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		await("search results", 10, () -> hasRow("Bars, the Movie (2026)"));
		screenshot("5-search");
	}

	private void testYouTube(TestServerContext server) {
		server.runOnServer(ignored -> MinecraftIptv.screens().youtube().setBackend(new FakeYouTube(provider, true)));
		context.runOnClient(client -> MinecraftIptvClient.youtube().setBackend(new FakeYouTube(provider, false)));
		command("iptv menu");
		await("menu", 10, () -> screen().menu() != null);
		openTab(Tab.YOUTUBE);
		screenshot("8-youtube-setup");
		clickButton(box -> box.action() == ScreenAction.MENU_ENTRY && box.value() == 0);
		await("topics", 10, () -> hasRow("Gaming"));
		screenshot("8-youtube");
		String label = context.computeOnClient(client -> Component.translatable("minecraftiptv.menu.youtube.search").getString());
		clickButton(box -> box.label().equals(label));
		await("search box", 5, () -> context.computeOnClient(client -> client.gui.screen() instanceof SearchScreen));
		context.getInput().typeChars("bars & \"quotes\" é");
		context.waitTick();
		context.takeScreenshot("8-youtube-search-box");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		await("videos", 10, () -> hasRow("Video 2") && !hasRow("Not Yet"));
		screenshot("8-youtube-results");
		clickRow("Some Channel");
		await("videos of the channel", 10, () -> hasRow("Video 5"));
		clickButton(box -> box.action() == ScreenAction.MENU_BACK);
		await("results", 10, () -> hasRow("Video 2"));
		clickRow("Video 1");
		String accept = context.computeOnClient(client -> Component.translatable("minecraftiptv.menu.youtube.accept").getString());
		await("question before the download", 10, () -> screen().needsYouTube() && screen().menu() == null);
		context.waitTicks(20);
		check(screen().needsYouTube() && screen().position() == 0, "nothing may start without an answer");
		screenshot("8-youtube-question");
		clickButton(box -> box.label().equals(accept));
		await("YouTube video", 40, () -> screen().isShowingVideo() && screen().info().title().equals("Video 1") && screen().duration() > 0);
		check(Math.abs(screen().duration() - 90) <= 1, "wrong duration " + screen().duration());
		check(screen().tracks().audios().stream().map(MediaTracks.Track::language).toList().equals(List.of("en", "fr"))
				&& screen().tracks().audio() == 0 && screen().tracks().subtitles().size() == 1, "wrong tracks " + screen().tracks());
		long samples = MinecraftIptvClient.screens().playedSamples();
		await("sound of YouTube", 10, () -> MinecraftIptvClient.screens().playedSamples() > samples + 48_000 || !hasSoundCard());
		selectTrack(ScreenAction.SET_SUBTITLES, 0);
		command("iptv seek 45");
		await("jump in YouTube", 40, () -> screen().isShowingVideo() && screen().position() >= 40 && screen().position() < 60);
		await("YouTube subtitles", 15, () -> hasSubtitle("Subtitle"));
		String text = screen().subtitles().getFirst().cue().text();
		int number = Integer.parseInt(text.split("\n")[0].replaceAll("\\D", ""));
		check(Math.abs(screen().position() - (5 * number - 2.5)) < 5, text + " at " + screen().position());
		selectTrack(ScreenAction.SET_AUDIO, 1);
		openControls();
		screenshot("8-youtube-video");
		openControls();
		clickButton(box -> box.action() == ScreenAction.STEP && box.value() == 1);
		await("next video of the list", 40, () -> screen().info().title().equals("Video 2") && screen().isShowingVideo());

		command("iptv youtube https://youtu.be/video_____4?t=5");
		await("video from a link", 40, () -> screen().info().title().equals("Video 4") && screen().isShowingVideo());
		command("iptv youtube https://youtu.be/live______1");
		await("video that turns out to be live", 40, () -> screen().info().title().equals("Live 1") && screen().info().live() && screen().isShowingVideo());
		command("iptv youtube https://www.youtube.com/playlist?list=PL01234567890123");
		await("first video of a playlist", 40, () -> screen().info().title().equals("Video 3") && screen().isShowingVideo());

		// The videos of a playlist follow each other.
		command("iptv seek 85");
		await("second video of the playlist", 40, () -> screen().info().title().equals("Video 4") && screen().isShowingVideo());
		command("iptv menu");
		await("menu", 10, () -> screen().menu() != null);
		check(hasRow("Video 4"), "recent YouTube videos must be on the home page");
		UUID id = screen().info().id();
		server.runOnServer(minecraft -> MinecraftIptv.screens().openYouTube(minecraft.overworld(), id, "https://www.youtube.com/playlist?list=PL01234567890123"));
		await("videos of the playlist", 10, () -> screen().menu().tab() == Tab.YOUTUBE && hasRow("Video 3"));
		clickRow("Video 3");
		await("playlist", 40, () -> screen().menu() == null && screen().isShowingVideo());
		command("iptv seek 85");
		await("next video of the playlist", 40, () -> screen().info().title().equals("Video 4") && screen().isShowingVideo());
	}

	/** With the real site. @param queries what to play, separated by semicolons */
	private void testRealYouTube(String[] queries) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			buildWall(world.getServer());
			command("iptv youtube");
			await("menu without a playlist", 10, () -> screen() != null && screen().menu() != null && screen().menu().tab() == Tab.YOUTUBE);

			if (!hasRow("Gaming")) {
				screenshot("yt-setup");
				clickButton(box -> box.action() == ScreenAction.MENU_ENTRY && box.value() == 0);
				context.waitTicks(20);
				screenshot("yt-installing");
				await("installation", 120, () -> hasRow("Gaming"));
			}

			screenshot("yt-topics");
			clickRow("Minecraft");
			await("videos", 30, () -> screen().menu().entries().size() == 8);
			context.waitTicks(60);
			screenshot("yt-videos");

			for (int i = 0; i < queries.length; i++) {
				int session = screen().info().session();
				long startedAt = System.nanoTime();
				command("iptv youtube " + queries[i]);
				await("video of " + queries[i], 60, () -> screen().info().session() != session && screen().isShowingVideo());
				double delay = (System.nanoTime() - startedAt) / 1e9;
				long samples = MinecraftIptvClient.screens().playedSamples();
				long until = System.nanoTime() + 8_000_000_000L;
				await("8 seconds of playback", 12, () -> System.nanoTime() > until);
				MinecraftIptv.LOGGER.info("[test] {}: '{}' after {} s, {} samples in 8 s, position {}/{}, live {}, tracks {}", queries[i], screen().info().title(),
						delay, MinecraftIptvClient.screens().playedSamples() - samples, screen().position(), screen().duration(), screen().info().live(), screen().tracks());

				if (!screen().info().live()) {
					int before = screen().info().session();
					command("iptv seek 120");
					await("jump", 40, () -> screen().info().session() != before && screen().isShowingVideo() && screen().position() >= 115);
					int english = screen().tracks().subtitles().stream().map(MediaTracks.Track::language).toList().indexOf("en");

					if (english >= 0) {
						selectTrack(ScreenAction.SET_SUBTITLES, english);
						await("real subtitles", 30, () -> !screen().subtitles().isEmpty());
						MinecraftIptv.LOGGER.info("[test] subtitle at {}: {}", screen().position(), screen().subtitles().getFirst().cue().text());
					}
				}

				openControls();
				screenshot("yt-" + i);
			}
		}
	}

	private void testOptions() {
		check(ClientScreens.distanceGain(16, 32, true) == 0.25F && ClientScreens.distanceGain(33, 32, true) == 0, "sound must fade");
		check(ClientScreens.distanceGain(31, 32, false) == 1 && ClientScreens.distanceGain(33, 32, false) == 0, "sound must stay the same in its radius");
		await("video behind the settings", 40, () -> screen().isShowingVideo() || screen().menu() != null);
		command("iptv movie bars");
		await("movie", 40, () -> screen().isShowingVideo());

		// Typing both letters quickly is not the shortcut.
		hold(3, InputConstants.KEY_T, InputConstants.KEY_V);
		check(context.computeOnClient(client -> client.gui.screen() instanceof ChatScreen), "the chat must stay open");
		context.setScreen(() -> null);
		hold(12, InputConstants.KEY_T, InputConstants.KEY_V);
		check(context.computeOnClient(client -> client.gui.screen() instanceof IptvOptionsScreen), "T + V must open the settings");
		context.takeScreenshot("6-options-general");
		context.clickScreenButton("minecraftiptv.options.tab.picture");
		context.waitTicks(3);
		context.takeScreenshot("6-options-picture");
		context.clickScreenButton("minecraftiptv.options.tab.sound");
		context.clickScreenButton("minecraftiptv.options.fade.false");
		context.waitTicks(3);
		context.takeScreenshot("6-options-sound");
		check(!MinecraftIptvClient.config().fadeWithDistance, "the volume must be fixed");
		context.clickScreenButton("minecraftiptv.options.fade.true");

		// Another shortcut.
		context.clickScreenButton("minecraftiptv.options.tab.general");
		context.runOnClient(client -> client.gui.screen().children().stream().filter(Button.class::isInstance).map(Button.class::cast)
				.filter(button -> button.getMessage().getString().startsWith("Hold ")).findFirst().orElseThrow()
				.onPress(new KeyEvent(InputConstants.KEY_RETURN, 0, 0, false)));
		hold(2, InputConstants.KEY_J, InputConstants.KEY_K);
		check(MinecraftIptvClient.config().settingsKeys.equals(List.of("key.keyboard.j", "key.keyboard.k")), "wrong shortcut " + MinecraftIptvClient.config().settingsKeys);
		context.clickScreenButton("gui.done");
		check(ClientConfig.load().settingsKeys.equals(List.of("key.keyboard.j", "key.keyboard.k")), "the shortcut must be saved");
		hold(12, InputConstants.KEY_T, InputConstants.KEY_V);
		check(context.computeOnClient(client -> client.gui.screen() instanceof ChatScreen), "the old shortcut must not work anymore");
		context.setScreen(() -> null);
		hold(12, InputConstants.KEY_J, InputConstants.KEY_K);
		check(context.computeOnClient(client -> client.gui.screen() instanceof IptvOptionsScreen), "the new shortcut must work");
		context.setScreen(() -> null);
		context.runOnClient(client -> MinecraftIptvClient.config().settingsKeys = SettingsShortcut.DEFAULT);
	}

	private void hold(int ticks, int first, int second) {
		context.getInput().holdKey(first);
		context.waitTicks(2);
		context.getInput().holdKey(second);
		context.waitTicks(ticks);
		context.getInput().releaseKey(second);
		context.getInput().releaseKey(first);
		context.waitTicks(2);
	}

	private void testRemoval(TestServerContext server) {
		server.runCommand("setblock 0 " + WALL_Y + " 0 air");
		await("removed screen", 10, () -> screen() == null);
		await("closed stream", 20, () -> provider.activeStreams.get() == 0);
		check(server.computeOnServer(ignored -> MinecraftIptv.screens() != null), "server still runs");
	}

	// ---- Helpers ----

	private ClientScreen screen() {
		return context.computeOnClient(client -> {
			var all = MinecraftIptvClient.screens().visible();
			return all.isEmpty() ? null : all.iterator().next();
		});
	}

	private ScreenArea area() {
		return screen().info().area();
	}

	private static boolean hasSoundCard() {
		return javax.sound.sampled.AudioSystem.getMixerInfo().length > 0;
	}

	private void command(String command) {
		aim(0.5F, 0.3F);
		context.runOnClient(client -> client.player.connection.sendCommand(command));
		context.waitTicks(3);
	}

	private boolean hasRow(String label) {
		ClientScreen screen = screen();
		return screen.menu() != null && screen.menu().entries().stream().anyMatch(row -> row.label().getString().equals(label));
	}

	private void clickRow(String label) {
		await("row " + label, 15, () -> hasRow(label));
		clickButton(box -> box.action() == ScreenAction.MENU_ENTRY && box.label().equals(label));
	}

	private void openControls() {
		if (!context.computeOnClient(client -> screen0().showsControls())) {
			aim(0.5F, 0.3F);
			use();
		}
	}

	private static ClientScreen screen0() {
		return MinecraftIptvClient.screens().visible().iterator().next();
	}

	private ScreenUi.Button button(Predicate<ScreenUi.Button> predicate) {
		return context.computeOnClient(client -> ScreenUi.of(screen0(), null, -1, -1).buttons().stream()
				.filter(predicate).findFirst()
				.orElseThrow(() -> new AssertionError("button not found")));
	}

	private void clickButton(Predicate<ScreenUi.Button> predicate) {
		click(button(predicate), 0.5F);
	}

	private void click(ScreenUi.Button box, float across) {
		ScreenUi ui = context.computeOnClient(client -> ScreenUi.of(screen0(), null, -1, -1));
		aim((box.x() + box.width() * across) / ui.width(), (box.y() + box.height() / 2) / ui.height());
		use();
	}

	/** Turns the player towards a point of the wall, which exists even before the screen does. */
	private void aim(float u, float v) {
		Vec3 eye = context.computeOnClient(client -> client.player.getEyePosition());
		double x = -8 + 16 * u - eye.x;
		double y = WALL_Y + 9 * (1 - v) - eye.y;
		double z = 1 - eye.z;
		context.getInput().lookAt((float) Math.toDegrees(Math.atan2(-x, z)), (float) -Math.toDegrees(Math.atan2(y, Math.hypot(x, z))));
		context.waitTick();
	}

	private void use() {
		context.getInput().pressKey(options -> options.keyUse);
		context.waitTicks(3);
	}

	/** Streams run in real time, whatever the speed of the game during tests. */
	private void await(String what, int seconds, BooleanSupplier condition) {
		long deadline = System.nanoTime() + seconds * 1_000_000_000L;

		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				screenshot("failure");
				ClientScreen screen = screen();
				throw new AssertionError("Timed out waiting for: " + what + (screen == null ? "" : " - " + screen.info() + " position "
						+ screen.position() + "/" + screen.duration() + " message " + screen.message()));
			}

			context.waitTick();

			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
		}

		MinecraftIptv.LOGGER.info("[test] ok: {}", what);
	}

	private void screenshot(String name) {
		aim(0.5F, 0.5F);
		context.runOnClient(client -> client.gui.hud.getChat().clearMessages(false));
		context.waitTicks(2);
		context.takeScreenshot(name);
	}

	private static void check(boolean condition, String message) {
		if (!condition) {
			throw new AssertionError(message);
		}
	}
}
