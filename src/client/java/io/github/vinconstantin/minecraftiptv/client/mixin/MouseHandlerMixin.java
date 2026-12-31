package io.github.vinconstantin.minecraftiptv.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.MouseHandler;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import io.github.vinconstantin.minecraftiptv.client.MinecraftIptvClient;

/** Lets the mouse wheel scroll the menu of a screen instead of the hotbar. */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
	@ModifyExpressionValue(method = "onScroll", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/ScrollWheelHandler;onMouseScroll(DD)Lorg/joml/Vector2i;"))
	private Vector2i minecraftiptv$scrollMenu(Vector2i wheel) {
		// Without movement, the game does nothing.
		return wheel.y != 0 && MinecraftIptvClient.screens().scroll(wheel.y) ? new Vector2i() : wheel;
	}
}
