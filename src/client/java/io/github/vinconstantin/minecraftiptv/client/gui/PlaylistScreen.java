package io.github.vinconstantin.minecraftiptv.client.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.layouts.CommonLayouts;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.Style;

import io.github.vinconstantin.minecraftiptv.client.ClientConfig;
import io.github.vinconstantin.minecraftiptv.client.MinecraftIptvClient;
import io.github.vinconstantin.minecraftiptv.net.Payloads;
import io.github.vinconstantin.minecraftiptv.playlist.CatalogLoader;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistException;
import io.github.vinconstantin.minecraftiptv.playlist.PlaylistSource;

/** The playlist that {@code /iptv} uses when it is typed alone. */
public class PlaylistScreen extends Screen {
	private static final String PREFIX = "minecraftiptv.playlist.";
	private static final int WIDTH = 300;
	private static final int HALF = (WIDTH - 8) / 2;

	private final Screen parent;
	private final Runnable onSaved;
	private final ClientConfig config = MinecraftIptvClient.config();
	private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
	private EditBox address;
	private EditBox username;
	private EditBox password;
	private Button testButton;
	private MultiLineTextWidget status;
	private boolean passwordVisible;
	private int addressLength;
	private int test;

	/** @param onSaved what to do next, or null to go back to the previous screen */
	public PlaylistScreen(Screen parent, Runnable onSaved) {
		super(Component.translatable(PREFIX + "title"));
		this.parent = parent;
		this.onSaved = onSaved;
	}

	@Override
	protected void init() {
		layout.addTitleHeader(title, font);
		address = field("address", WIDTH, config.playlistUrl);
		address.setHint(Component.literal("http://example.com:8080").withStyle(ChatFormatting.DARK_GRAY));
		addressLength = config.playlistUrl.length();
		address.setResponder(text -> {
			boolean pasted = text.length() > addressLength + 1;
			addressLength = text.length();

			// While typing, the password is not complete yet.
			if (pasted) {
				splitAddress();
			}
		});
		username = field("username", HALF, config.playlistUsername);
		password = field("password", HALF - 48, config.playlistPassword);
		password.addFormatter((text, start) -> FormattedCharSequence.forward(passwordVisible ? text : "*".repeat(text.length()), Style.EMPTY));

		LinearLayout content = layout.addToContents(LinearLayout.vertical().spacing(8));
		content.defaultCellSetting().alignHorizontallyCenter();
		content.addChild(new MultiLineTextWidget(Component.translatable(PREFIX + "help").withStyle(ChatFormatting.GRAY), font).setMaxWidth(WIDTH).setCentered(true));
		content.addChild(CommonLayouts.labeledElement(font, address, Component.translatable(PREFIX + "address")));

		LinearLayout secret = LinearLayout.horizontal().spacing(4);
		secret.addChild(password);
		secret.addChild(Button.builder(visibilityLabel(), button -> {
			passwordVisible = !passwordVisible;
			button.setMessage(visibilityLabel());
			// Draws the text again.
			password.setValue(password.getValue());
		}).width(44).build());
		LinearLayout account = LinearLayout.horizontal().spacing(8);
		account.addChild(CommonLayouts.labeledElement(font, username, Component.translatable(PREFIX + "username")));
		account.addChild(CommonLayouts.labeledElement(font, secret, Component.translatable(PREFIX + "password")));
		content.addChild(account);

		LinearLayout actions = LinearLayout.horizontal().spacing(8);
		testButton = actions.addChild(Button.builder(Component.translatable(PREFIX + "test"), button -> test()).width(HALF).build());
		actions.addChild(Button.builder(Component.translatable(PREFIX + "clear"), button -> {
			address.setValue("");
			username.setValue("");
			password.setValue("");
			show(Component.empty());
		}).width(HALF).build());
		content.addChild(actions);
		status = content.addChild(new MultiLineTextWidget(Component.empty(), font).setMaxWidth(WIDTH).setCentered(true));

		LinearLayout footer = layout.addToFooter(LinearLayout.horizontal().spacing(8));
		footer.addChild(Button.builder(Component.translatable(PREFIX + (onSaved == null ? "save" : "save_and_use")), button -> save()).width(HALF).build());
		footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).width(HALF).build());
		layout.visitWidgets(this::addRenderableWidget);
		repositionElements();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		int left = (width - WIDTH) / 2 - 10;
		graphics.fill(left, layout.getHeaderHeight() - 6, left + WIDTH + 20, height - layout.getFooterHeight() + 2, IptvOptionsScreen.PANEL);
		super.extractRenderState(graphics);
	}

	@Override
	protected void repositionElements() {
		layout.arrangeElements();
	}

	@Override
	protected void setInitialFocus() {
		setInitialFocus(address);
	}

	private EditBox field(String name, int width, String value) {
		EditBox box = new EditBox(font, 0, 0, width, 20, Component.translatable(PREFIX + name));
		box.setMaxLength(Payloads.MAX_ADDRESS);
		box.setValue(value);
		return box;
	}

	private Component visibilityLabel() {
		return Component.translatable(PREFIX + (passwordVisible ? "hide" : "show"));
	}

	/** Providers often give one long address that contains everything. */
	private void splitAddress() {
		String text = address.getValue();

		if (!text.contains("username=") || !text.contains("password=")) {
			return;
		}

		try {
			PlaylistSource source = PlaylistSource.of(text, "", "");

			if (source.isXtream()) {
				username.setValue(source.username());
				password.setValue(source.password());
				address.setValue(source.url());
				address.moveCursorToStart(false);
			}
		} catch (PlaylistException e) {
			// Reported when testing or saving.
		}
	}

	private PlaylistSource source() throws PlaylistException {
		splitAddress();
		return PlaylistSource.of(address.getValue(), username.getValue(), password.getValue());
	}

	private void show(Component message) {
		status.setMessage(message);
		repositionElements();
	}

	private void test() {
		int current = ++test;

		try {
			PlaylistSource source = source();
			testButton.active = false;
			show(Component.translatable(PREFIX + "testing").withStyle(ChatFormatting.GRAY));
			new CatalogLoader().load(source).whenCompleteAsync((catalog, error) -> {
				if (current == test) {
					testButton.active = true;
					show(error == null ? Component.translatable(PREFIX + "works").withStyle(ChatFormatting.GREEN)
							: Component.literal(CatalogLoader.describe(error)).withStyle(ChatFormatting.RED));
				}
			}, minecraft);
		} catch (PlaylistException e) {
			show(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
		}
	}

	private void save() {
		boolean empty = address.getValue().isBlank() && username.getValue().isBlank() && password.getValue().isBlank();

		if (empty && onSaved == null) {
			config.setPlaylist(null);
			onClose();
			return;
		}

		try {
			config.setPlaylist(source());
			onClose();

			if (onSaved != null) {
				onSaved.run();
			}
		} catch (PlaylistException e) {
			show(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
		}
	}

	@Override
	public void onClose() {
		test++;
		minecraft.gui.setScreen(parent);
	}
}
