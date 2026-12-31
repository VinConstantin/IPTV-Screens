package io.github.vinconstantin.minecraftiptv.client;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

import io.github.vinconstantin.minecraftiptv.client.media.PictureDecoder;
import io.github.vinconstantin.minecraftiptv.client.media.VideoFrame;
import io.github.vinconstantin.minecraftiptv.net.Payloads;

/** Posters and logos of the menus, requested from the server the first time they are visible. Render thread only. */
final class ImageCache {
	private static final int MAX_IMAGES = 300;

	private static final class Image {
		private ScreenTexture texture;
	}

	private final Map<Integer, Image> images = new LinkedHashMap<>(16, 0.75F, true);
	/** Changes with the server, whose numbers mean something else. */
	private int generation;

	/** Returns null while it is loading, or when there is none. */
	ScreenTexture get(int number) {
		if (number == 0) {
			return null;
		}

		Image image = images.get(number);

		if (image == null) {
			image = new Image();
			images.put(number, image);
			ClientPlayNetworking.send(new Payloads.ImageRequest(number));
		}

		return image.texture;
	}

	void onImage(Payloads.Image payload) {
		if (payload.data().length == 0) {
			return;
		}

		int requestedIn = generation;
		CompletableFuture.supplyAsync(() -> PictureDecoder.decode(payload.data())).thenAcceptAsync(frame -> {
			Image image = images.get(payload.image());

			if (frame != null && image != null && image.texture == null && requestedIn == generation) {
				image.texture = upload(frame);
			}
		}, Minecraft.getInstance());
	}

	static ScreenTexture upload(VideoFrame frame) {
		ScreenTexture texture = new ScreenTexture(frame.width(), frame.height());
		texture.upload(frame);
		return texture;
	}

	/** Must run before drawing: afterwards, the textures of this frame are in use. */
	void trim() {
		Iterator<Image> oldest = images.values().iterator();

		for (int excess = images.size() - MAX_IMAGES; excess > 0; excess--) {
			close(oldest.next());
			oldest.remove();
		}
	}

	void clear() {
		images.values().forEach(ImageCache::close);
		images.clear();
		generation++;
	}

	private static void close(Image image) {
		if (image.texture != null) {
			image.texture.close();
		}
	}
}
