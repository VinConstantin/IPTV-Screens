package io.github.vinconstantin.minecraftiptv;

import java.util.function.Predicate;

import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;

import io.github.vinconstantin.minecraftiptv.screen.ScreenManager;

/**
 * Who may do what. Permission mods can decide with the nodes {@code minecraftiptv:setup} and {@code minecraftiptv:use};
 * otherwise the levels of the server config apply, and the owner of a singleplayer world can do everything.
 */
public final class ScreenAccess {
	private static final Identifier SETUP = MinecraftIptv.id("setup");
	private static final Identifier USE = MinecraftIptv.id("use");

	private ScreenAccess() {
	}

	/** Creating, configuring and removing screens. */
	public static boolean canSetup(PermissionContext context) {
		return check(context, SETUP, config().setupPermissionLevel);
	}

	/** Choosing what a screen plays. */
	public static boolean canUse(PermissionContext context) {
		return check(context, USE, config().channelPermissionLevel);
	}

	/** Clicking a harmless command in the chat does not ask for a confirmation. */
	static Predicate<CommandSourceStack> command(Predicate<PermissionContext> condition, boolean harmless) {
		return PermissionPredicates.custom(condition, harmless);
	}

	private static ServerConfig config() {
		ScreenManager manager = MinecraftIptv.screensOrNull();
		return manager == null ? new ServerConfig() : manager.config();
	}

	private static boolean check(PermissionContext context, Identifier node, int level) {
		MinecraftServer server = context.get(PermissionContext.SERVER);
		boolean owner = server != null && context.get(PermissionContext.ENTITY) instanceof ServerPlayer player
				&& server.isSingleplayerOwner(player.nameAndId());
		return owner || context.checkPermission(node, PermissionLevel.byId(level));
	}
}
