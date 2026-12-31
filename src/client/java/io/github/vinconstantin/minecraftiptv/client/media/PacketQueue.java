package io.github.vinconstantin.minecraftiptv.client.media;

import java.util.ArrayDeque;

import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;

/** Compressed packets waiting for a decoder thread. Owns the packets it contains. */
final class PacketQueue {
	private record Entry(AVPacket packet, int size, double time) {
	}

	private final ArrayDeque<Entry> entries = new ArrayDeque<>();
	private final double timeBase;
	private long bytes;
	private boolean finished;
	private boolean closed;

	PacketQueue(double timeBase) {
		this.timeBase = timeBase;
	}

	synchronized void add(AVPacket source) {
		if (closed) {
			return;
		}

		AVPacket packet = avcodec.av_packet_clone(source);

		if (packet == null) {
			return;
		}

		long timestamp = source.dts() != avutil.AV_NOPTS_VALUE ? source.dts() : source.pts();
		double time = timestamp == avutil.AV_NOPTS_VALUE ? Double.NaN : timestamp * timeBase;
		entries.addLast(new Entry(packet, source.size(), time));
		bytes += source.size();
		notifyAll();
	}

	/** Blocks for the next packet, which the caller must free. Returns null when there will be no more. */
	synchronized AVPacket take() {
		while (entries.isEmpty() && !finished && !closed) {
			if (!await(1000)) {
				return null;
			}
		}

		if (closed || entries.isEmpty()) {
			return null;
		}

		Entry entry = entries.removeFirst();
		bytes -= entry.size;
		return entry.packet;
	}

	synchronized boolean isEmpty() {
		return entries.isEmpty();
	}

	synchronized long bytes() {
		return bytes;
	}

	/** Waits until that many seconds are queued. */
	synchronized void awaitSeconds(double seconds) {
		while (!finished && !closed && queuedSeconds() < seconds) {
			if (!await(1000)) {
				return;
			}
		}
	}

	private double queuedSeconds() {
		if (entries.isEmpty()) {
			return 0;
		}

		// A timestamp jump inside the queue makes the difference meaningless: do not wait in that case.
		double span = entries.getLast().time - entries.getFirst().time;
		return span >= 0 && span < 60 ? span : Double.isNaN(span) ? entries.size() / 25.0 : 60;
	}

	private boolean await(long millis) {
		try {
			wait(millis);
			return true;
		} catch (InterruptedException e) {
			return false;
		}
	}

	/** No more packets will be added, but the queued ones are still valid. */
	synchronized void finish() {
		finished = true;
		notifyAll();
	}

	synchronized void close() {
		closed = true;
		entries.forEach(entry -> avcodec.av_packet_free(entry.packet));
		entries.clear();
		bytes = 0;
		notifyAll();
	}
}
