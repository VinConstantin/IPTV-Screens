package io.github.vinconstantin.minecraftiptv.relay;

import java.util.function.Consumer;

/** Produces whole MPEG-TS packets at the speed they should be watched. */
interface StreamSource extends AutoCloseable {
	/** Blocks until the end of the stream, or until {@link #close} is called from another thread. */
	void run(Consumer<byte[]> output) throws Exception;

	@Override
	void close();
}
