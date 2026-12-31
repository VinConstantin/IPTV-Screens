package io.github.vinconstantin.minecraftiptv.youtube;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.relay.Http;

/**
 * Runs yt-dlp, which knows how to read YouTube, and Deno, which yt-dlp needs for it. Both are downloaded from their
 * official releases when an operator asks for it, and checked against the published SHA-256 sums.
 */
final class YouTubeTools implements YouTube.Backend {
	private static final Logger LOGGER = LoggerFactory.getLogger("MinecraftIPTV/YouTube");
	private static final String YT_DLP_RELEASE = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/";
	private static final String DENO_RELEASE = "https://github.com/denoland/deno/releases/latest/download/";
	private static final Pattern SHA_256 = Pattern.compile("\\b[0-9a-fA-F]{64}\\b");
	private static final long MAX_DOWNLOAD = 300L * 1024 * 1024;
	private static final int MAX_OUTPUT = 64 * 1024 * 1024;
	private static final int TIMEOUT_SECONDS = 60;
	/** YouTube changes often, and yt-dlp follows. */
	private static final Duration UPDATE_INTERVAL = Duration.ofDays(3);
	private static final Duration MIN_UPDATE_INTERVAL = Duration.ofHours(1);
	private static final int MAX_PROCESSES = 3;

	private static final Map<Path, YouTubeTools> SHARED = new ConcurrentHashMap<>();

	private final Path folder;
	private final Path ytDlp;
	private final Path deno;
	/** Its age tells when the last update was looked for. */
	private final Path checked;
	/** What to download, or null when there is nothing for this computer. */
	private final String ytDlpAsset;
	private final String denoAsset;
	/** An update takes all of them, so that nothing runs meanwhile. */
	private final Semaphore processes = new Semaphore(MAX_PROCESSES, true);

	/** In singleplayer, the server and the player use the same ones: neither may update them while the other runs them. */
	static YouTubeTools in(Path folder) {
		return SHARED.computeIfAbsent(folder.toAbsolutePath().normalize(), YouTubeTools::new);
	}

	private YouTubeTools(Path folder) {
		this.folder = folder;
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
		boolean arm = arch.equals("aarch64") || arch.equals("arm64");
		boolean supported = arm || arch.equals("amd64") || arch.equals("x86_64");
		boolean windows = os.startsWith("windows");
		String cpu = arm ? "aarch64" : "x86_64";

		if (windows && supported && !arm) {
			ytDlpAsset = "yt-dlp.exe";
			denoAsset = "deno-x86_64-pc-windows-msvc.zip";
		} else if (os.startsWith("mac") && supported) {
			ytDlpAsset = "yt-dlp_macos";
			denoAsset = "deno-" + cpu + "-apple-darwin.zip";
		} else if (os.startsWith("linux") && supported) {
			ytDlpAsset = arm ? "yt-dlp_linux_aarch64" : "yt-dlp_linux";
			denoAsset = "deno-" + cpu + "-unknown-linux-gnu.zip";
		} else {
			ytDlpAsset = null;
			denoAsset = null;
		}

		ytDlp = folder.resolve(windows ? "yt-dlp.exe" : "yt-dlp");
		deno = folder.resolve(windows ? "deno.exe" : "deno");
		checked = folder.resolve("last-update-check");
	}

	@Override
	public boolean isReady() {
		return Files.isRegularFile(ytDlp) && Files.isRegularFile(deno);
	}

	@Override
	public synchronized void install(IntConsumer percent) throws IOException {
		if (ytDlpAsset == null) {
			throw new PlaylistException("YouTube is not available on this kind of computer");
		}

		if (isReady()) {
			return;
		}

		LOGGER.info("Downloading yt-dlp and Deno from their official releases into {}", folder);
		Files.createDirectories(folder);

		if (!Files.isRegularFile(ytDlp)) {
			replace(download(YT_DLP_RELEASE + ytDlpAsset, ytDlpSum(), value -> percent.accept(value / 3)), ytDlp);
		}

		if (!Files.isRegularFile(deno)) {
			Path archive = download(DENO_RELEASE + denoAsset, denoSum(), value -> percent.accept(33 + value * 2 / 3));

			try {
				replace(extract(archive, deno.getFileName().toString()), deno);
			} finally {
				Files.deleteIfExists(archive);
			}
		}

		markChecked();
		LOGGER.info("YouTube is ready");
	}

	private String ytDlpSum() throws IOException {
		for (String line : text(YT_DLP_RELEASE + "SHA2-256SUMS").split("\n")) {
			String[] parts = line.strip().split("\\s+");

			if (parts.length == 2 && parts[1].equals(ytDlpAsset)) {
				return parts[0].toLowerCase(Locale.ROOT);
			}
		}

		throw new PlaylistException("The checksum of yt-dlp is missing");
	}

	private String denoSum() throws IOException {
		Matcher matcher = SHA_256.matcher(text(DENO_RELEASE + denoAsset + ".sha256sum"));

		if (!matcher.find()) {
			throw new PlaylistException("The checksum of Deno is missing");
		}

		return matcher.group().toLowerCase(Locale.ROOT);
	}

	@Override
	public String fetch(String url) throws IOException {
		return text(url);
	}

	private static String text(String url) throws IOException {
		try (Http.Response response = Http.get(url)) {
			return new String(response.limitedBody(1024 * 1024).readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw Http.sanitize(e);
		}
	}

	/** Returns a temporary file, whose content is the expected one. */
	private Path download(String url, String sum, IntConsumer percent) throws IOException {
		Path file = Files.createTempFile(folder, "download", ".tmp");
		boolean success = false;

		try (Http.Response response = Http.get(url); OutputStream output = Files.newOutputStream(file)) {
			long size = response.connection().getContentLengthLong();
			MessageDigest digest = sha256();
			InputStream input = response.limitedBody(MAX_DOWNLOAD);
			byte[] buffer = new byte[64 * 1024];
			long done = 0;

			for (int count; (count = input.read(buffer)) > 0;) {
				output.write(buffer, 0, count);
				digest.update(buffer, 0, count);
				done += count;
				percent.accept(size <= 0 ? 0 : (int) Math.min(100, done * 100 / size));
			}

			if (!HexFormat.of().formatHex(digest.digest()).equals(sum)) {
				throw new PlaylistException("A download was damaged: its checksum is wrong");
			}

			success = true;
			return file;
		} catch (IOException e) {
			throw Http.sanitize(e);
		} finally {
			if (!success) {
				Files.deleteIfExists(file);
			}
		}
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private Path extract(Path archive, String name) throws IOException {
		try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
			for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
				if (entry.getName().equals(name)) {
					Path file = Files.createTempFile(folder, "download", ".tmp");
					Files.copy(zip, file, StandardCopyOption.REPLACE_EXISTING);
					return file;
				}
			}
		}

		throw new PlaylistException("Deno is missing from its download");
	}

	private static void replace(Path temporary, Path target) throws IOException {
		try {
			// Has no effect on Windows, where it is not needed either.
			temporary.toFile().setExecutable(true, true);
			Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	private void markChecked() throws IOException {
		Files.writeString(checked, "");
		Files.setLastModifiedTime(checked, FileTime.from(Instant.now()));
	}

	private boolean checkedWithin(Duration age) {
		try {
			return Files.getLastModifiedTime(checked).toInstant().isAfter(Instant.now().minus(age));
		} catch (IOException e) {
			return false;
		}
	}

	@Override
	public boolean update() {
		return update(MIN_UPDATE_INTERVAL);
	}

	/** Returns whether there is a new version. A failure is not a problem: the old one may still work. */
	private synchronized boolean update(Duration interval) {
		if (checkedWithin(interval)) {
			return false;
		}

		processes.acquireUninterruptibly(MAX_PROCESSES);

		try {
			markChecked();
			String sum = ytDlpSum();

			if (sum.equals(HexFormat.of().formatHex(sha256().digest(Files.readAllBytes(ytDlp))))) {
				return false;
			}

			replace(download(YT_DLP_RELEASE + ytDlpAsset, sum, value -> { }), ytDlp);
			LOGGER.info("Updated yt-dlp");
			return true;
		} catch (IOException e) {
			LOGGER.warn("Could not update yt-dlp: {}", e.getMessage());
			return false;
		} finally {
			processes.release(MAX_PROCESSES);
		}
	}

	@Override
	public String run(List<String> arguments) throws IOException {
		if (!isReady()) {
			throw new PlaylistException("YouTube is not set up yet");
		}

		update(UPDATE_INTERVAL);
		List<String> command = new ArrayList<>(List.of(ytDlp.toString(), "--ignore-config", "--no-plugin-dirs", "--no-warnings",
				"--js-runtimes", "deno:" + deno, "--cache-dir", folder.resolve("cache").toString()));
		command.addAll(arguments);

		try {
			processes.acquire();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new PlaylistException("Closed");
		}

		try {
			return output(new ProcessBuilder(command).directory(folder.toFile()).start());
		} finally {
			processes.release();
		}
	}

	private static String output(Process process) throws IOException {
		StringBuffer errors = new StringBuffer();
		Thread.ofVirtual().start(() -> {
			try (InputStream stream = process.getErrorStream()) {
				errors.append(new String(stream.readNBytes(64 * 1024), StandardCharsets.UTF_8));
				stream.transferTo(OutputStream.nullOutputStream());
			} catch (IOException e) {
				// The process ended.
			}
		});
		Thread watchdog = Thread.ofVirtual().start(() -> {
			try {
				if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
					kill(process);
				}
			} catch (InterruptedException e) {
				// Not needed anymore.
			}
		});

		try (InputStream stream = process.getInputStream()) {
			process.getOutputStream().close();
			String output = new String(stream.readNBytes(MAX_OUTPUT), StandardCharsets.UTF_8);

			if (process.waitFor() == 0 && !output.isBlank()) {
				return output;
			}

			// The other thread may still be reading the explanation.
			for (int i = 0; i < 20 && errors.isEmpty(); i++) {
				Thread.sleep(10);
			}

			LOGGER.warn("yt-dlp failed: {}", errors.toString().strip());
			throw new PlaylistException(explain(errors.toString()));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new PlaylistException("Closed");
		} finally {
			watchdog.interrupt();
			kill(process);
		}
	}

	private static void kill(Process process) {
		process.descendants().forEach(ProcessHandle::destroyForcibly);
		process.destroyForcibly();
	}

	/** Turns "ERROR: [youtube] id: Private video. Sign in if..." into "Private video". */
	static String explain(String errors) {
		for (String line : errors.split("\n")) {
			if (line.startsWith("ERROR:")) {
				String message = line.substring("ERROR:".length()).strip().replaceFirst("^\\[[^]]*]\\s*(?:[\\w-]+:\\s+)?", "");
				String sentence = message.split("(?<=[.;!?])\\s|\\(caused by|https?://", 2)[0].strip();
				return "YouTube: " + (sentence.length() > 150 ? sentence.substring(0, 150) + "..." : sentence);
			}
		}

		return "YouTube did not answer";
	}
}
