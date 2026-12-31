package io.github.vinconstantin.minecraftiptv.screen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

class ScreenDetectorTest {
	private static Set<BlockPos> wall(int width, int height) {
		Set<BlockPos> blocks = new HashSet<>();
		BlockPos.betweenClosed(5, 60, 7, 4 + width, 59 + height, 7).forEach(pos -> blocks.add(pos.immutable()));
		return blocks;
	}

	@Test
	void findsRectangles() {
		Set<BlockPos> blocks = wall(16, 9);
		ScreenArea area = ScreenDetector.detect(new BlockPos(8, 62, 7), Direction.SOUTH, 64, blocks::contains).area();
		assertEquals(new ScreenArea(new BlockPos(5, 60, 7), new BlockPos(20, 68, 7), Direction.SOUTH), area);
		assertEquals(16, area.width());
		assertEquals(9, area.height());
		assertEquals(Direction.EAST, area.right());
	}

	@Test
	void rejectsHolesAndExtraBlocks() {
		Set<BlockPos> hole = wall(4, 4);
		hole.remove(new BlockPos(6, 61, 7));
		ScreenDetector.Result result = ScreenDetector.detect(new BlockPos(5, 60, 7), Direction.NORTH, 64, hole::contains);
		assertNull(result.area());
		assertEquals(ScreenDetector.Problem.NOT_RECTANGULAR, result.problem());
		assertEquals(15, result.blocks());
	}

	@Test
	void rejectsHugeWalls() {
		assertEquals(ScreenDetector.Problem.TOO_LARGE,
				ScreenDetector.detect(new BlockPos(5, 60, 7), Direction.SOUTH, 10, wall(11, 2)::contains).problem());
	}
}
