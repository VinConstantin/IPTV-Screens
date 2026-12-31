package io.github.vinconstantin.minecraftiptv.menu;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import io.github.vinconstantin.minecraftiptv.relay.Http;

/**
 * Downloads the posters and logos of the playlist and makes them small enough to send to the players, who only know
 * them by number: the addresses would reveal the provider. Server thread only, except for the work itself.
 */
public final class Thumbnails {
	/** Longest side, in pixels. */
	public static final int SIZE = 192;
	public static final int MAX_BYTES = 256 * 1024;
	private static final int MAX_DOWNLOAD = 8 * 1024 * 1024;
	private static final long MAX_PIXELS = 40_000_000;
	private static final int CACHED = 600;
	private static final byte[] NONE = {};

	private final Map<String, Integer> numbers = new HashMap<>();
	private final List<String> urls = new ArrayList<>();
	private final Executor executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("iptv-image-", 0).factory());
	private final Semaphore slots = new Semaphore(6);
	private final Map<Integer, CompletableFuture<byte[]>> cache = new LinkedHashMap<>(16, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Integer, CompletableFuture<byte[]>> eldest) {
			return size() > CACHED;
		}
	};

	/** The number of a picture, or 0 when there is none. */
	public int numberOf(String url) {
		if (url.isEmpty()) {
			return 0;
		}

		return numbers.computeIfAbsent(url, key -> {
			urls.add(key);
			return urls.size();
		});
	}

	/** A small PNG or JPEG file, or nothing when it is not available. */
	public CompletableFuture<byte[]> get(int number) {
		if (number < 1 || number > urls.size()) {
			return CompletableFuture.completedFuture(NONE);
		}

		String url = urls.get(number - 1);
		return cache.computeIfAbsent(number, key -> CompletableFuture.supplyAsync(() -> load(url), executor));
	}

	private byte[] load(String url) {
		try {
			slots.acquire();
		} catch (InterruptedException e) {
			return NONE;
		}

		try (Http.Response response = Http.get(url)) {
			byte[] small = shrink(response.limitedBody(MAX_DOWNLOAD).readAllBytes());
			return small.length <= MAX_BYTES ? small : NONE;
		} catch (IOException | RuntimeException e) {
			// Missing and damaged pictures are common in playlists.
			return NONE;
		} finally {
			slots.release();
		}
	}

	static byte[] shrink(byte[] file) throws IOException {
		BufferedImage image = read(file);
		float scale = Math.min(1, (float) SIZE / Math.max(image.getWidth(), image.getHeight()));
		int width = Math.max(1, Math.round(image.getWidth() * scale));
		int height = Math.max(1, Math.round(image.getHeight() * scale));
		boolean transparent = image.getColorModel().hasAlpha();

		// Halving keeps details that a single large step would skip.
		while (image.getWidth() >= width * 2 && image.getHeight() >= height * 2) {
			image = resize(image, image.getWidth() / 2, image.getHeight() / 2, transparent);
		}

		image = resize(image, width, height, transparent);
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(image, transparent ? "png" : "jpg", output);
		return output.toByteArray();
	}

	private static BufferedImage read(byte[] file) throws IOException {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
			Iterator<ImageReader> readers = ImageIO.getImageReaders(input);

			if (!readers.hasNext()) {
				throw new IOException("Unknown picture format");
			}

			ImageReader reader = readers.next();

			try {
				reader.setInput(input, true, true);
				int width = reader.getWidth(0);
				int height = reader.getHeight(0);

				if ((long) width * height > MAX_PIXELS) {
					throw new IOException("Picture too large");
				}

				ImageReadParam parameters = reader.getDefaultReadParam();
				int skip = Math.max(1, Math.max(width, height) / (SIZE * 8));
				parameters.setSourceSubsampling(skip, skip, 0, 0);
				return reader.read(0, parameters);
			} finally {
				reader.dispose();
			}
		}
	}

	private static BufferedImage resize(BufferedImage image, int width, int height, boolean transparent) {
		BufferedImage result = new BufferedImage(width, height, transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = result.createGraphics();
		graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		graphics.drawImage(image, 0, 0, width, height, null);
		graphics.dispose();
		return result;
	}
}
