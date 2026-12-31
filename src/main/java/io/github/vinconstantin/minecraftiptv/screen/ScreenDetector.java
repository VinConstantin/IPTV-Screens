package io.github.vinconstantin.minecraftiptv.screen;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Finds the rectangle of screen blocks around a block. */
public final class ScreenDetector {
	private ScreenDetector() {
	}

	/** Either an area, or the reason why there is none. */
	public record Result(ScreenArea area, Problem problem, int width, int height, int blocks) {
	}

	public enum Problem {
		TOO_LARGE,
		NOT_RECTANGULAR
	}

	public static Result detect(BlockPos start, Direction facing, int maxSize, Predicate<BlockPos> isScreenBlock) {
		Direction right = facing.getCounterClockWise();
		Direction[] directions = {Direction.UP, Direction.DOWN, right, right.getOpposite()};
		Set<BlockPos> found = new HashSet<>();
		ArrayDeque<BlockPos> queue = new ArrayDeque<>();
		BlockPos min = start.immutable();
		BlockPos max = min;
		found.add(min);
		queue.add(min);

		while (!queue.isEmpty()) {
			BlockPos pos = queue.remove();
			min = BlockPos.min(min, pos);
			max = BlockPos.max(max, pos);
			ScreenArea area = new ScreenArea(min, max, facing);

			if (area.width() > maxSize || area.height() > maxSize) {
				return new Result(null, Problem.TOO_LARGE, area.width(), area.height(), found.size());
			}

			for (Direction direction : directions) {
				BlockPos neighbor = pos.relative(direction);

				if (!found.contains(neighbor) && isScreenBlock.test(neighbor)) {
					found.add(neighbor);
					queue.add(neighbor);
				}
			}
		}

		ScreenArea area = new ScreenArea(min, max, facing);
		Problem problem = found.size() == area.width() * area.height() ? null : Problem.NOT_RECTANGULAR;
		return new Result(problem == null ? area : null, problem, area.width(), area.height(), found.size());
	}
}
