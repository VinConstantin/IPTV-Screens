package io.github.vinconstantin.minecraftiptv.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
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
	private static final int TEXT_COLOR = 0xFFFFFFFF;
	private static final int DETAIL_COLOR = 0xFF9FB0C0;
	private static final int HOVER_COLOR = 0xFF2F8FD8;
	private static final int MESSAGE_BACKGROUND = 0xC0101418;

	/**
	 * @param texture null without a picture
	 * @param cursorX where the player is looking, or negative
	 */
	private record State(ScreenArea area, Identifier texture, float aspect, Component title, Component message, ScreenUi ui, float cursorX,
			float cursorY) {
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
		ScreenTarget target = screens.target(context.deltaTracker().getGameTimeDeltaPartialTick(true));

		for (ClientScreen screen : screens.visible()) {
			screen.uploadFrame();
			ScreenArea area = screen.info().area();

			if (!context.level().hasChunkAt(area.min()) || !context.level().hasChunkAt(area.max())) {
				continue;
			}

			ScreenTexture texture = screen.texture();
			ScreenUi ui = ScreenUi.of(screen);
			boolean targeted = target != null && target.screen() == screen;
			states.add(new State(area, texture == null ? null : texture.location(), texture == null ? 1 : texture.aspect(),
					Component.literal(screen.info().title()), screen.message(), ui,
					targeted ? target.u() * ui.width() : -1, targeted ? target.v() * ui.height() : -1));
		}
	}

	void submit(LevelSubmitContext context) {
		Vec3 camera = context.levelState().cameraRenderState.pos;

		for (State state : states) {
			if (state.texture != null) {
				submitPicture(context, state, camera);
			}

			if (state.message != null || !state.ui.boxes().isEmpty()) {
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
		Painter painter = new Painter(context, poseStack, Minecraft.getInstance().font, (float) LAYER * ui.unitsPerBlock());
		ScreenUi.Box hovered = state.cursorX < 0 ? null : ui.buttonAt(state.cursorX, state.cursorY);

		if (state.message != null) {
			painter.message(ui, state.title, state.message);
		}

		for (ScreenUi.Box box : ui.boxes()) {
			painter.box(box, box == hovered);
		}

		if (state.cursorX >= 0 && !ui.boxes().isEmpty()) {
			painter.fill(state.cursorX - 1.5F, state.cursorY - 1.5F, 3, 3, TEXT_COLOR);
		}

		poseStack.popPose();
	}

	/** Draws every shape slightly in front of the previous one. */
	private static final class Painter {
		private final LevelSubmitContext context;
		private final PoseStack poseStack;
		private final Font font;
		private final float step;
		private int order;

		private Painter(LevelSubmitContext context, PoseStack poseStack, Font font, float layer) {
			this.context = context;
			this.poseStack = poseStack;
			this.font = font;
			this.step = layer / 10;
		}

		private void raise() {
			order++;
			poseStack.translate(0, 0, step);
		}

		private void fill(float x, float y, float width, float height, int color) {
			raise();
			context.submitNodeCollector().order(order).submitTextBackground(poseStack, x, y, x + width, y + height, color,
					Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT);
		}

		private void text(String text, float x, float y, int color) {
			context.submitNodeCollector().order(order).submitText(poseStack, x, y, Component.literal(text).getVisualOrderText(), false,
					Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0);
		}

		private String fit(String text, float width) {
			if (font.width(text) <= width) {
				return text;
			}

			return font.plainSubstrByWidth(text, Math.max(0, (int) width - font.width("..."))) + "...";
		}

		private void box(ScreenUi.Box box, boolean hovered) {
			if (box.color() != 0) {
				fill(box.x(), box.y(), box.width(), box.height(), hovered ? HOVER_COLOR : box.color());
			}

			String text = box.text().getString();
			String detail = box.detail().getString();

			if (text.isEmpty() && detail.isEmpty()) {
				return;
			}

			raise();
			float y = box.y() + (box.height() - font.lineHeight) / 2 + 1;
			float available = box.width() - 8;

			if (!detail.isEmpty()) {
				detail = fit(detail, available * 0.4F);
				float detailWidth = font.width(detail);
				text(detail, box.x() + box.width() - 4 - detailWidth, y, hovered ? TEXT_COLOR : DETAIL_COLOR);
				available -= detailWidth + 6;
			}

			text = fit(text, available);
			text(text, box.centered() ? box.x() + (box.width() - font.width(text)) / 2 : box.x() + 4, y, TEXT_COLOR);
		}

		private void message(ScreenUi ui, Component title, Component message) {
			String first = fit(title.getString(), ui.width() - 24);
			String second = fit(message.getString(), ui.width() - 24);
			float width = Math.max(font.width(first), font.width(second)) + 16;
			float x = (ui.width() - width) / 2;
			float y = ui.height() / 2 - 16;
			fill(x, y, width, 32, MESSAGE_BACKGROUND);
			raise();
			text(first, (ui.width() - font.width(first)) / 2F, y + 6, TEXT_COLOR);
			text(second, (ui.width() - font.width(second)) / 2F, y + 18, DETAIL_COLOR);
		}
	}
}
