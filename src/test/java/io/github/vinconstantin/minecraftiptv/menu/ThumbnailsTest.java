package io.github.vinconstantin.minecraftiptv.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

class ThumbnailsTest {
	private static BufferedImage shrink(int width, int height, int type, String format) throws IOException {
		ByteArrayOutputStream file = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(width, height, type), format, file);
		return ImageIO.read(new ByteArrayInputStream(Thumbnails.shrink(file.toByteArray())));
	}

	@Test
	void keepsProportionsAndTransparency() throws IOException {
		BufferedImage poster = shrink(600, 900, BufferedImage.TYPE_INT_RGB, "jpg");
		assertEquals(128, poster.getWidth());
		assertEquals(192, poster.getHeight());

		BufferedImage logo = shrink(1000, 500, BufferedImage.TYPE_INT_ARGB, "png");
		assertEquals(192, logo.getWidth());
		assertTrue(logo.getColorModel().hasAlpha());
		assertEquals(50, shrink(50, 40, BufferedImage.TYPE_INT_ARGB, "png").getWidth(), "small pictures are not enlarged");
	}
}
