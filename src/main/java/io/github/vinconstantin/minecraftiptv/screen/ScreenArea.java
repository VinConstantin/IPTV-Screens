package io.github.vinconstantin.minecraftiptv.screen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.AABB;

/** A vertical rectangle of blocks whose {@code facing} side shows the picture. */
public record ScreenArea(BlockPos min, BlockPos max, Direction facing) {
	public static final Codec<ScreenArea> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("min").forGetter(ScreenArea::min),
			BlockPos.CODEC.fieldOf("max").forGetter(ScreenArea::max),
			Direction.CODEC.fieldOf("facing").forGetter(ScreenArea::facing)
	).apply(i, ScreenArea::new));

	public static final StreamCodec<ByteBuf, ScreenArea> STREAM_CODEC = StreamCodec.composite(
			BlockPos.STREAM_CODEC, ScreenArea::min,
			BlockPos.STREAM_CODEC, ScreenArea::max,
			Direction.STREAM_CODEC, ScreenArea::facing,
			ScreenArea::new
	);

	/** The direction that goes from left to right for somebody watching the screen. */
	public Direction right() {
		return facing.getCounterClockWise();
	}

	public int width() {
		return facing.getAxis() == Direction.Axis.Z ? max.getX() - min.getX() + 1 : max.getZ() - min.getZ() + 1;
	}

	public int height() {
		return max.getY() - min.getY() + 1;
	}

	public AABB box() {
		return new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
	}

	public boolean contains(BlockPos pos) {
		return pos.getX() >= min.getX() && pos.getX() <= max.getX()
				&& pos.getY() >= min.getY() && pos.getY() <= max.getY()
				&& pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
	}

	/** Whether both areas would draw on the same block face. */
	public boolean overlaps(ScreenArea other) {
		return facing == other.facing
				&& min.getX() <= other.max.getX() && max.getX() >= other.min.getX()
				&& min.getY() <= other.max.getY() && max.getY() >= other.min.getY()
				&& min.getZ() <= other.max.getZ() && max.getZ() >= other.min.getZ();
	}
}
