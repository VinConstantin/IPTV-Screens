package io.github.vinconstantin.minecraftiptv.media;

import java.util.concurrent.CompletableFuture;

import net.fabricmc.loader.api.FabricLoader;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avfilter;
import org.bytedeco.ffmpeg.global.avformat;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacpp.Loader;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;

/** Extracts and loads FFmpeg, in the background because the first time takes a few seconds. */
public final class Natives {
	private static CompletableFuture<Boolean> loading;

	private Natives() {
	}

	/** Starts loading if needed. The result is false when FFmpeg does not work on this computer. */
	public static synchronized CompletableFuture<Boolean> load() {
		if (loading == null) {
			// Must be set before the first JavaCPP class is initialized.
			System.setProperty("org.bytedeco.javacpp.cachedir",
					FabricLoader.getInstance().getGameDir().toAbsolutePath().resolve("minecraftiptv-natives").toString());
			// JavaCPP would otherwise count the memory of the whole game against its own limit.
			System.setProperty("org.bytedeco.javacpp.maxBytes", "0");
			System.setProperty("org.bytedeco.javacpp.maxPhysicalBytes", "0");
			loading = CompletableFuture.supplyAsync(Natives::loadNow, task -> Thread.ofPlatform().daemon().name("iptv-natives").start(task));
		}

		return loading;
	}

	private static boolean loadNow() {
		try {
			Loader.load(avutil.class);
			Loader.load(avcodec.class);
			Loader.load(avformat.class);
			Loader.load(avfilter.class);
			// Broken packets are normal when joining a live stream: do not flood the console.
			avutil.av_log_set_level(avutil.AV_LOG_FATAL);
			MinecraftIptv.LOGGER.info("FFmpeg {} loaded", avutil.av_version_info().getString());
			return true;
		} catch (Throwable e) {
			MinecraftIptv.LOGGER.error("FFmpeg could not be loaded, videos cannot be played", e);
			return false;
		}
	}

	public static boolean isReady() {
		return load().getNow(false);
	}

	public static boolean hasFailed() {
		return load().isDone() && !load().getNow(false);
	}
}
