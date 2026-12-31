package io.github.vinconstantin.minecraftiptv.client;

import java.io.IOException;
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
import net.minecraft.world.phys.Vec3;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.client.gui.IptvOptionsScreen;
import io.github.vinconstantin.minecraftiptv.client.gui.SearchScreen;
import io.github.vinconstantin.minecraftiptv.net.ScreenAction;
import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/** Plays with real screens: every click goes through the use key, aimed at the concrete. */
public class ScreenGameTest implements FabricClientGameTest {
	private static final int WALL_Y = -58;

	private ClientGameTestContext context;
	private FakeProvider provider;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		String realProvider = System.getenv("IPTV_TEST_PROVIDER");

		if (realProvider != null) {
			testRealProvider(realProvider, System.getenv("IPTV_TEST_COMMANDS").split(";"));
			return;
		}

		try (FakeProvider provider = new FakeProvider()) {
			this.provider = provider;

			TestWorldSave save;

			try (TestSingleplayerContext world = context.worldBuilder().create()) {
				save = world.getWorldSave();
				world.getConnection().waitForChunksRender();
				buildWall(world.getServer());
				testSetup();
				testLive();
				testMovie();
				testSeriesAndSearch();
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

			try (TestDedicatedServerContext server = context.worldBuilder().createServer();
					TestDedicatedServerConnection connection = server.connect()) {
				connection.waitForChunksRender();
				server.runCommand("op @a");
				buildWall(server);
				command("iptv set " + provider.url() + " " + FakeProvider.USER + " " + FakeProvider.PASSWORD + " channel:Channel 7");
				await("video on a dedicated server", 40, () -> screen() != null && screen().isShowingVideo());
				check(screen().info().title().equals("Channel 7"), "wrong channel: " + screen().info().title());
				screenshot("7-dedicated-server");
			}

			check(provider.refusedStreams.get() == 0, provider.refusedStreams.get() + " streams opened before the previous one was closed");
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** @param login what follows /iptv, @param commands what to play, such as "channel Some Channel" */
	private void testRealProvider(String login, String[] commands) {
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			buildWall(world.getServer());
			command("iptv " + login);
			await("menu", 60, () -> screen() != null && screen().menu() != null);
			clickRow("Live TV");
			context.waitTicks(20);
			screenshot("real-menu");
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
		command("iptv " + provider.url() + " " + FakeProvider.USER + " " + FakeProvider.PASSWORD);
		await("menu", 20, () -> screen() != null && screen().menu() != null);
		check(area().width() == 16 && area().height() == 9, "wrong size");
		screenshot("1-home");
	}

	private void testLive() {
		clickRow("Live TV");
		clickRow("News");
		await("channels", 10, () -> hasRow("Channel 1"));
		clickButton(box -> box.action() == ScreenAction.MENU_PAGE && box.value() == 1);
		await("second page", 10, () -> hasRow("Channel 9"));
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
		clickRow("Movies");
		clickRow("Bars, the Movie (2026)");
		await("movie", 40, () -> screen().isShowingVideo() && screen().info().title().startsWith("Bars") && screen().duration() > 0);
		check(Math.abs(screen().duration() - 90) <= 1, "wrong duration " + screen().duration());
		check(screen().position() < 30, "must start at the beginning, not at " + screen().position());

		openControls();
		ScreenUi.Box track = button(box -> box.action() == ScreenAction.SEEK && box.width() > 100);
		click(track, 0.6F);
		await("jump", 40, () -> screen().isShowingVideo() && screen().position() >= 50 && screen().position() < 75);
		openControls();
		screenshot("4-movie");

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

	private void testSeriesAndSearch() {
		clickRow("TV Shows");
		clickRow("Test Show");
		await("seasons", 10, () -> hasRow("Season 2"));
		clickRow("Season 1");
		clickRow("Test Show S01E01");
		await("episode", 40, () -> screen().isShowingVideo() && screen().info().title().equals("Test Show S01E01"));
		command("iptv seek 85");
		await("next episode after the end", 40, () -> screen().info().title().equals("Test Show S01E02"));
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

	private void testOptions() {
		context.setScreen(() -> new IptvOptionsScreen(null));
		context.waitTicks(5);
		screenshot("6-options");
		context.setScreen(() -> null);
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
		return screen.menu() != null && screen.menu().rows().stream().anyMatch(row -> row.label().getString().equals(label));
	}

	private void clickRow(String label) {
		await("row " + label, 15, () -> hasRow(label));
		clickButton(box -> box.action() == ScreenAction.MENU_ROW && box.text().getString().equals(label));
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

	private ScreenUi.Box button(Predicate<ScreenUi.Box> predicate) {
		return context.computeOnClient(client -> ScreenUi.of(screen0()).boxes().stream()
				.filter(box -> box.isButton() && predicate.test(box)).findFirst()
				.orElseThrow(() -> new AssertionError("button not found")));
	}

	private void clickButton(Predicate<ScreenUi.Box> predicate) {
		click(button(predicate), 0.5F);
	}

	private void click(ScreenUi.Box box, float across) {
		ScreenUi ui = context.computeOnClient(client -> ScreenUi.of(screen0()));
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
