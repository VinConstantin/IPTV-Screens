package io.github.vinconstantin.minecraftiptv.relay;

import static org.bytedeco.ffmpeg.global.avcodec.*;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import javax.imageio.ImageIO;

import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avcodec.AVSubtitle;
import org.bytedeco.ffmpeg.avcodec.AVSubtitleRect;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.PointerPointer;

/** Decodes the subtitles of a file, whatever their format, into {@link SubtitleCue}s. */
final class SubtitleReader implements AutoCloseable {
	/** Subtitles are drawn on a wall: more detail than this is not visible. */
	private static final int MAX_CANVAS_WIDTH = 1280;

	private final AVCodecContext codec;

	private SubtitleReader(AVCodecContext codec) {
		this.codec = codec;
	}

	static boolean supports(AVStream stream) {
		return avcodec_find_decoder(stream.codecpar().codec_id()) != null;
	}

	/** Returns null when the subtitles cannot be decoded. */
	static SubtitleReader open(AVStream stream) {
		AVCodec decoder = avcodec_find_decoder(stream.codecpar().codec_id());

		if (decoder == null) {
			return null;
		}

		AVCodecContext context = avcodec_alloc_context3(decoder);
		avcodec_parameters_to_context(context, stream.codecpar());
		context.pkt_timebase(stream.time_base());

		if (avcodec_open2(context, decoder, (PointerPointer<?>) null) < 0) {
			avcodec_free_context(context);
			return null;
		}

		return new SubtitleReader(context);
	}

	/** @param duration of the packet in milliseconds, or 0. Returns null when there is nothing to show or clear. */
	SubtitleCue read(AVPacket packet, int duration) {
		AVSubtitle subtitle = new AVSubtitle();
		int[] decoded = new int[1];

		if (avcodec_decode_subtitle2(codec, subtitle, decoded, packet) < 0 || decoded[0] == 0) {
			subtitle.close();
			return null;
		}

		try {
			long shown = subtitle.end_display_time() & 0xFFFFFFFFL;
			int length = duration > 0 ? duration : shown > 0 && shown < 600_000 ? (int) shown : 0;
			StringBuilder text = new StringBuilder();
			boolean bitmap = subtitle.num_rects() == 0;

			for (int i = 0; i < subtitle.num_rects(); i++) {
				AVSubtitleRect rect = subtitle.rects(i);

				if (rect.type() == SUBTITLE_BITMAP) {
					bitmap = true;
				} else {
					BytePointer source = rect.type() == SUBTITLE_ASS ? rect.ass() : rect.text();

					if (source != null && !source.isNull()) {
						String line = new String(source.getStringBytes(), StandardCharsets.UTF_8);
						text.append(text.isEmpty() ? "" : "\n").append(rect.type() == SUBTITLE_ASS ? plainText(line) : line.strip());
					}
				}
			}

			if (bitmap) {
				return picture(subtitle, length);
			}

			String all = text.toString().strip();
			return all.isEmpty() ? null : SubtitleCue.ofText(length, all.length() > 1000 ? all.substring(0, 1000) : all);
		} catch (IOException e) {
			return null;
		} finally {
			avsubtitle_free(subtitle);
			subtitle.close();
		}
	}

	/** The text of an ASS event, which follows eight fields separated by commas. */
	static String plainText(String event) {
		String[] fields = event.split(",", 9);
		String text = fields[fields.length - 1];

		if (text.matches("(?s).*\\{[^}]*\\\\p[1-9].*")) {
			// A drawing, not a text.
			return "";
		}

		return text.replaceAll("\\{[^}]*}", "").replaceAll("<[^>]{1,40}>", "").replaceAll("\\\\[Nn]", "\n").replace("\\h", " ").replace("\r", "").strip();
	}

	private SubtitleCue picture(AVSubtitle subtitle, int duration) throws IOException {
		int left = Integer.MAX_VALUE;
		int top = Integer.MAX_VALUE;
		int right = 0;
		int bottom = 0;

		for (int i = 0; i < subtitle.num_rects(); i++) {
			AVSubtitleRect rect = subtitle.rects(i);

			if (rect.w() > 0 && rect.h() > 0) {
				left = Math.min(left, rect.x());
				top = Math.min(top, rect.y());
				right = Math.max(right, rect.x() + rect.w());
				bottom = Math.max(bottom, rect.y() + rect.h());
			}
		}

		if (right <= left || bottom <= top || right > 8192 || bottom > 8192 || left < 0 || top < 0) {
			return SubtitleCue.ofText(0, "");
		}

		BufferedImage image = new BufferedImage(right - left, bottom - top, BufferedImage.TYPE_INT_ARGB);

		for (int i = 0; i < subtitle.num_rects(); i++) {
			draw(subtitle.rects(i), image, left, top);
		}

		int canvasWidth = Math.max(codec.width(), right);
		int canvasHeight = Math.max(codec.height(), bottom);
		double scale = Math.min(1, (double) MAX_CANVAS_WIDTH / canvasWidth);

		while (true) {
			byte[] file = png(image, scale);

			if (file.length < SubtitleCue.MAX_BYTES) {
				return new SubtitleCue(duration, "", canvasWidth, canvasHeight, left, top, right - left, bottom - top, file);
			}

			scale /= 1.5;
		}
	}

	private static void draw(AVSubtitleRect rect, BufferedImage image, int left, int top) {
		int width = rect.w();
		int height = rect.h();

		if (width <= 0 || height <= 0) {
			return;
		}

		int stride = rect.linesize(0);
		byte[] pixels = new byte[stride * height];
		new BytePointer(rect.data(0)).capacity(pixels.length).get(pixels);
		int[] palette = new int[256];
		new BytePointer(rect.data(1)).capacity(1024).asByteBuffer().order(java.nio.ByteOrder.nativeOrder()).asIntBuffer().get(palette);

		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				int color = palette[pixels[y * stride + x] & 0xFF];

				if (color >>> 24 != 0) {
					image.setRGB(rect.x() - left + x, rect.y() - top + y, color);
				}
			}
		}
	}

	private static byte[] png(BufferedImage image, double scale) throws IOException {
		BufferedImage result = image;

		if (scale < 1) {
			int width = Math.max(1, (int) (image.getWidth() * scale));
			int height = Math.max(1, (int) (image.getHeight() * scale));
			result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
			Graphics2D graphics = result.createGraphics();
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.drawImage(image, 0, 0, width, height, null);
			graphics.dispose();
		}

		ByteArrayOutputStream output = new ByteArrayOutputStream();
		ImageIO.write(result, "png", output);
		return output.toByteArray();
	}

	@Override
	public void close() {
		avcodec_free_context(codec);
	}
}
