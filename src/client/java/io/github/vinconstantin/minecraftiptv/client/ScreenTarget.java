package io.github.vinconstantin.minecraftiptv.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/**
 * The point of a screen the player is looking at.
 *
 * @param u from 0 on the left to 1 on the right
 * @param v from 0 at the top to 1 at the bottom
 */
record ScreenTarget(ClientScreen screen, float u, float v) {
	private static final double REACH = 64;

	/** Returns null when the player is not looking at a screen, or when something is in between. */
	static ScreenTarget find(Minecraft minecraft, Iterable<ClientScreen> screens, float partialTick) {
		Entity viewer = minecraft.getCameraEntity();

		if (viewer == null || minecraft.level == null || !screens.iterator().hasNext()) {
			return null;
		}

		Vec3 from = viewer.getEyePosition(partialTick);
		Vec3 to = from.add(viewer.getViewVector(partialTick).scale(REACH));
		BlockHitResult hit = minecraft.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer));

		if (hit.getType() != HitResult.Type.BLOCK) {
			return null;
		}

		for (ClientScreen screen : screens) {
			ScreenArea area = screen.info().area();

			if (area.facing() == hit.getDirection() && area.contains(hit.getBlockPos())) {
				Vec3 offset = hit.getLocation().subtract(area.box().getCenter());
				double right = offset.x * area.right().getStepX() + offset.z * area.right().getStepZ();
				return new ScreenTarget(screen, (float) (right / area.width() + 0.5), (float) (0.5 - offset.y / area.height()));
			}
		}

		return null;
	}
}
