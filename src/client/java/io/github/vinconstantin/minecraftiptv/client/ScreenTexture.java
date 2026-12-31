package io.github.vinconstantin.minecraftiptv.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;
import io.github.vinconstantin.minecraftiptv.client.media.VideoFrame;

/** GPU copy of the current picture of a screen. Render thread only. */
final class ScreenTexture implements AutoCloseable {
	private static int nextId;

	private final int width;
	private final int height;
	private final Identifier location = MinecraftIptv.id("screen/" + nextId++);
	private final TextureResources resources;

	ScreenTexture(int width, int height) {
		this.width = width;
		this.height = height;
		GpuDevice device = RenderSystem.getDevice();
		GpuTexture texture = device.createTexture(() -> "IPTV screen", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
				GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		resources = new TextureResources(texture, device.createTextureView(texture),
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
		Minecraft.getInstance().getTextureManager().registerProvider(location, new ExternalTextureProvider(resources));
	}

	boolean fits(VideoFrame frame) {
		return frame.width() == width && frame.height() == height;
	}

	void upload(VideoFrame frame) {
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(resources.texture(), frame.pixels(), 0, 0, 0, 0, width, height);
	}

	Identifier location() {
		return location;
	}

	float aspect() {
		return (float) width / height;
	}

	@Override
	public void close() {
		Minecraft.getInstance().getTextureManager().release(location);
		resources.close();
	}
}
