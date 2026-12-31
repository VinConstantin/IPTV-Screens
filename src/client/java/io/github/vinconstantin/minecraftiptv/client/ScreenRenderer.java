package io.github.vinconstantin.minecraftiptv.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;

import io.github.vinconstantin.minecraftiptv.screen.ScreenArea;

/** Draws the pictures in front of the concrete, with the menu, controls and messages on top. */
final class ScreenRenderer {
	/** Distance between the blocks, the picture and what is above it: large enough not to flicker from far away. */
	private static final double LAYER = 0.01;

	/** @param texture null without a picture */
	private record State(ScreenArea area, Identifier texture, float aspect, ScreenUi ui) {
	}

	private final ClientScreens screens;
	private final ClientConfig config;
	private final List<State> states = new ArrayList<>();

	ScreenRenderer(ClientScreens screens, ClientConfig config) {
		this.screens = screens;
		this.config = config;
	}

	void extract(LevelExtractionContext context) {
		states.clear();
		screens.images().trim();
		ScreenTarget target = screens.target(context.deltaTracker().getGameTimeDeltaPartialTick(true));

		for (ClientScreen screen : screens.visible()) {
			screen.uploadFrame();
			ScreenArea area = screen.info().area();

			if (!context.level().hasChunkAt(area.min()) || !context.level().hasChunkAt(area.max())) {
				continue;
			}

			ScreenTexture texture = screen.texture();
			boolean targeted = target != null && target.screen() == screen;
			ScreenUi ui = ScreenUi.of(screen, screens.images(), targeted ? target.u() : -1, targeted ? target.v() : -1);
			states.add(new State(area, texture == null ? null : texture.location(), texture == null ? 1 : texture.aspect(), ui));
		}
	}

	void submit(LevelSubmitContext context) {
		Vec3 camera = context.levelState().cameraRenderState.pos;

		for (State state : states) {
			if (state.texture != null) {
				submitPicture(context, state, camera);
			}

			if (!state.ui.rects().isEmpty() || !state.ui.pictures().isEmpty()) {
				submitUi(context, state, camera);
			}
		}
	}

	/** The center of the visible face, relative to the camera. */
	private static Vec3 center(ScreenArea area, Vec3 camera, int layer) {
		Direction facing = area.facing();
		double depth = 0.5 + layer * LAYER;
		return area.box().getCenter().add(facing.getStepX() * depth, 0, facing.getStepZ() * depth).subtract(camera);
	}

	private void submitPicture(LevelSubmitContext context, State state, Vec3 camera) {
		ScreenArea area = state.area;
		float halfWidth = area.width() / 2F;
		float halfHeight = area.height() / 2F;
		float ratio = state.aspect / (halfWidth / halfHeight);
		float cropU = 0;
		float cropV = 0;

		if (config.fit == ClientConfig.Fit.FIT) {
			if (ratio > 1) {
				halfHeight /= ratio;
			} else {
				halfWidth *= ratio;
			}
		} else if (config.fit == ClientConfig.Fit.CROP) {
			if (ratio > 1) {
				cropU = (1 - 1 / ratio) / 2;
			} else {
				cropV = (1 - ratio) / 2;
			}
		}

		Vec3 center = center(area, camera, 1);
		float x = (float) center.x;
		float z = (float) center.z;
		float rightX = area.right().getStepX() * halfWidth;
		float rightZ = area.right().getStepZ() * halfWidth;
		float top = (float) center.y + halfHeight;
		float bottom = (float) center.y - halfHeight;
		float u0 = cropU;
		float u1 = 1 - cropU;
		float v0 = cropV;
		float v1 = 1 - cropV;
		int level = Math.round(config.brightness * 2.55F);
		int color = 0xFF000000 | level << 16 | level << 8 | level;
		int light = LightCoordsUtil.FULL_BRIGHT;

		context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.text(state.texture), (pose, buffer) -> {
			buffer.addVertex(pose, x - rightX, bottom, z - rightZ).setColor(color).setUv(u0, v1).setLight(light);
			buffer.addVertex(pose, x + rightX, bottom, z + rightZ).setColor(color).setUv(u1, v1).setLight(light);
			buffer.addVertex(pose, x + rightX, top, z + rightZ).setColor(color).setUv(u1, v0).setLight(light);
			buffer.addVertex(pose, x - rightX, top, z - rightZ).setColor(color).setUv(u0, v0).setLight(light);
		});
	}

	private static void submitUi(LevelSubmitContext context, State state, Vec3 camera) {
		ScreenUi ui = state.ui;
		Vec3 center = center(state.area, camera, 2);
		float scale = 1 / ui.unitsPerBlock();
		PoseStack poseStack = context.poseStack();
		poseStack.pushPose();
		poseStack.translate(center.x, center.y, center.z);
		poseStack.rotateDegrees(Axis.YP, -state.area.facing().toYRot());
		// From here on, coordinates are those of the layout: from the top left corner, downwards.
		poseStack.scale(scale, -scale, scale);
		poseStack.translate(-ui.width() / 2, -ui.height() / 2, 0);
		Font font = Minecraft.getInstance().font;

		for (int layer = ScreenUi.LAYER_BACKGROUND; layer <= ScreenUi.LAYER_TEXT; layer++) {
			var collector = context.submitNodeCollector().order(layer + 1);

			for (ScreenUi.Rect rect : ui.rects()) {
				if (rect.layer() == layer) {
					collector.submitTextBackground(poseStack, rect.x(), rect.y(), rect.x() + rect.width(), rect.y() + rect.height(), rect.color(),
							Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT);
				}
			}

			for (ScreenUi.Image image : ui.pictures()) {
				if (image.layer() == layer) {
					collector.submitCustomGeometry(poseStack, RenderTypes.text(image.texture()), (pose, buffer) -> drawImage(pose, buffer, image));
				}
			}

			if (layer == ScreenUi.LAYER_TEXT) {
				for (ScreenUi.Text text : ui.texts()) {
					poseStack.pushPose();
					poseStack.translate(text.x(), text.y(), 0);
					poseStack.scale(text.scale(), text.scale(), 1);
					collector.submitText(poseStack, 0, 0, Component.literal(text.text()).getVisualOrderText(), false,
							Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, text.color(), 0, 0);
					poseStack.popPose();
				}
			}

			// The next layer is slightly in front.
			poseStack.translate(0, 0, (float) LAYER * ui.unitsPerBlock() / 5);
		}

		poseStack.popPose();
	}

	private static void drawImage(PoseStack.Pose pose, VertexConsumer buffer, ScreenUi.Image image) {
		float right = image.x() + image.width();
		float bottom = image.y() + image.height();
		int light = LightCoordsUtil.FULL_BRIGHT;
		buffer.addVertex(pose, image.x(), bottom, 0).setColor(image.color()).setUv(image.u0(), image.v1()).setLight(light);
		buffer.addVertex(pose, right, bottom, 0).setColor(image.color()).setUv(image.u1(), image.v1()).setLight(light);
		buffer.addVertex(pose, right, image.y(), 0).setColor(image.color()).setUv(image.u1(), image.v0()).setLight(light);
		buffer.addVertex(pose, image.x(), image.y(), 0).setColor(image.color()).setUv(image.u0(), image.v0()).setLight(light);
	}
}
