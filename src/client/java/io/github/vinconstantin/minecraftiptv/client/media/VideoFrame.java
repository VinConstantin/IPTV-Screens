package io.github.vinconstantin.minecraftiptv.client.media;

import java.nio.ByteBuffer;

/**
 * An RGBA picture.
 *
 * @param pixels direct buffer of exactly width * height * 4 bytes
 */
public record VideoFrame(ByteBuffer pixels, int width, int height) {
}
