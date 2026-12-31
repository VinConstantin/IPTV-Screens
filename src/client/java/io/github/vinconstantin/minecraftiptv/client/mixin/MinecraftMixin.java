package io.github.vinconstantin.minecraftiptv.client.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.github.vinconstantin.minecraftiptv.client.MinecraftIptvClient;

/** Lets screens react to the use key from further away than blocks normally do, and stops them with the world. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	/**
	 * Silences the screens before anything else. Fabric's disconnect event comes from the network thread, and the game
	 * discards the tasks of other threads when it disconnects.
	 */
	@Inject(method = {"disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", "clearClientLevel"}, at = @At("HEAD"))
	private void minecraftiptv$stopScreens(CallbackInfo info) {
		MinecraftIptvClient.screens().clear();
	}

	/** The first call handles new presses of the key. */
	@WrapWithCondition(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;startUseItem()V", ordinal = 0))
	private boolean minecraftiptv$clickScreen(Minecraft minecraft) {
		if (MinecraftIptvClient.screens().capturesUseKey()) {
			MinecraftIptvClient.screens().click();
			return false;
		}

		return true;
	}

	/** The second call repeats the action while the key is held. */
	@WrapWithCondition(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;startUseItem()V", ordinal = 1))
	private boolean minecraftiptv$holdOnScreen(Minecraft minecraft) {
		return !MinecraftIptvClient.screens().capturesUseKey();
	}
}
