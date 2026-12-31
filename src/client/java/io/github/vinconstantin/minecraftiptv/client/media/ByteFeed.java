package io.github.vinconstantin.minecraftiptv.client.media;

import java.util.ArrayDeque;

/** Hands the network data over to the demuxer thread and counts what it consumed. */
final class ByteFeed {
	private final ArrayDeque<byte[]> blocks = new ArrayDeque<>();
	private int offset;
	private int consumed;
	private boolean closed;

	synchronized void add(byte[] block) {
		if (closed) {
			consumed += block.length;
		} else {
			blocks.addLast(block);
			notifyAll();
		}
	}

	/** Blocks until there is data. Returns -1 once closed. */
	synchronized int read(byte[] target, int length) {
		while (blocks.isEmpty() && !closed) {
			try {
				wait();
			} catch (InterruptedException e) {
				return -1;
			}
		}

		if (closed) {
			return -1;
		}

		byte[] block = blocks.getFirst();
		int count = Math.min(length, block.length - offset);
		System.arraycopy(block, offset, target, 0, count);
		offset += count;
		consumed += count;

		if (offset == block.length) {
			blocks.removeFirst();
			offset = 0;
		}

		return count;
	}

	/** Bytes consumed since the previous call. */
	synchronized int takeConsumed() {
		int result = consumed;
		consumed = 0;
		return result;
	}

	/** Unread data counts as consumed, since it will never be needed. */
	synchronized void close() {
		if (!closed) {
			closed = true;
			blocks.forEach(block -> consumed += block.length);
			consumed -= offset;
			blocks.clear();
			offset = 0;
			notifyAll();
		}
	}
}
