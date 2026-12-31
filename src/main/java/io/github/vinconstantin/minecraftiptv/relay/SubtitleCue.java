package io.github.vinconstantin.minecraftiptv.relay;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * A subtitle, as carried in a data stream next to the video. Either a text, a picture, or neither to clear the
 * previous one. The time it appears at is that of its packet.
 *
 * @param duration in milliseconds, or 0 to stay until the next one
 * @param canvasWidth size of the video that the position of the picture refers to
 * @param picture PNG file, or empty
 */
public record SubtitleCue(int duration, String text, int canvasWidth, int canvasHeight, int x, int y, int width, int height, byte[] picture) {
	/** Longer packets have no length in MPEG-TS, which would delay them until the next one. */
	static final int MAX_BYTES = 60_000;
	private static final byte[] NO_PICTURE = {};

	static SubtitleCue ofText(int duration, String text) {
		return new SubtitleCue(duration, text, 0, 0, 0, 0, 0, 0, NO_PICTURE);
	}

	public boolean isClear() {
		return text.isEmpty() && picture.length == 0;
	}

	byte[] encode() {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeInt(duration);
			byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
			output.writeShort(encoded.length);
			output.write(encoded);

			for (int value : new int[] {canvasWidth, canvasHeight, x, y, width, height}) {
				output.writeShort(value);
			}

			output.writeInt(picture.length);
			output.write(picture);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}

		return bytes.toByteArray();
	}

	public static SubtitleCue decode(byte[] bytes) throws IOException {
		try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
			int duration = input.readInt();
			String text = new String(input.readNBytes(input.readUnsignedShort()), StandardCharsets.UTF_8);
			int[] values = new int[6];

			for (int i = 0; i < values.length; i++) {
				values[i] = input.readUnsignedShort();
			}

			int length = input.readInt();

			if (duration < 0 || length < 0 || length > bytes.length) {
				throw new IOException("Damaged subtitle");
			}

			return new SubtitleCue(duration, text, values[0], values[1], values[2], values[3], values[4], values[5], input.readNBytes(length));
		}
	}
}
