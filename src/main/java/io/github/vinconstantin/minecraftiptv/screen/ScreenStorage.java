package io.github.vinconstantin.minecraftiptv.screen;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mojang.serialization.Codec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import io.github.vinconstantin.minecraftiptv.MinecraftIptv;

/** The screens of one dimension. */
public final class ScreenStorage extends SavedData {
	private static final Codec<ScreenStorage> CODEC = TvScreen.CODEC.listOf()
			.fieldOf("screens")
			.xmap(ScreenStorage::new, storage -> List.copyOf(storage.screens.values()))
			.codec();
	// Fabric API allows mods to have no data fixer.
	private static final SavedDataType<ScreenStorage> TYPE =
			new SavedDataType<>(MinecraftIptv.id("screens"), ScreenStorage::new, CODEC, null);

	private final Map<UUID, TvScreen> screens = new LinkedHashMap<>();

	private ScreenStorage() {
	}

	private ScreenStorage(List<TvScreen> saved) {
		saved.forEach(screen -> screens.put(screen.id(), screen));
	}

	public static ScreenStorage of(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}

	public Collection<TvScreen> all() {
		return screens.values();
	}

	public TvScreen get(UUID id) {
		return screens.get(id);
	}

	public void put(TvScreen screen) {
		screens.put(screen.id(), screen);
		setDirty();
	}

	public void remove(UUID id) {
		if (screens.remove(id) != null) {
			setDirty();
		}
	}
}
