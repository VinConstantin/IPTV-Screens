package io.github.vinconstantin.minecraftiptv.client.media;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Iterator;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/** Reads the small PNG and JPEG files sent by the server. */
public final class PictureDecoder {
	private static final int MAX_SIZE = 2048;

	private PictureDecoder() {
	}

	/** Returns null when the file is empty or damaged. */
	public static VideoFrame decode(byte[] file) {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
			Iterator<ImageReader> readers = ImageIO.getImageReaders(input);

			if (!readers.hasNext()) {
				return null;
			}

			ImageReader reader = readers.next();

			try {
				reader.setInput(input, true, true);
				return reader.getWidth(0) > MAX_SIZE || reader.getHeight(0) > MAX_SIZE ? null : toFrame(reader.read(0));
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	private static VideoFrame toFrame(BufferedImage image) {
		int width = image.getWidth();
		int height = image.getHeight();
		int[] colors = image.getRGB(0, 0, width, height, null, 0, width);
		ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4);

		for (int color : colors) {
			pixels.put((byte) (color >> 16)).put((byte) (color >> 8)).put((byte) color).put((byte) (color >>> 24));
		}

		return new VideoFrame(pixels.flip(), width, height);
	}
}
