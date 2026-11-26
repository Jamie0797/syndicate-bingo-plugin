package com.syndicatebingo;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.Player;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

/**
 * Codeword + UTC clock, so every screenshot carries proof of when it was taken.
 */
class BingoOverlay extends OverlayPanel
{
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd MMM yyyy  HH:mm:ss 'UTC'", Locale.ENGLISH);
	private static final Color CRIMSON = new Color(0xE0, 0x2A, 0x45);

	private final Client client;
	private final SyndicateBingoConfig config;

	@Inject
	BingoOverlay(Client client, SyndicateBingoConfig config)
	{
		this.client = client;
		this.config = config;
		setPosition(OverlayPosition.TOP_LEFT);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.showOverlay())
		{
			return null;
		}

		String code = config.codeword().trim();
		panelComponent.getChildren().add(TitleComponent.builder().text("Syndicate Bingo").color(CRIMSON).build());
		panelComponent.getChildren().add(LineComponent.builder()
			.left("Codeword")
			.right(code.isEmpty() ? "not set" : code)
			.rightColor(code.isEmpty() ? Color.GRAY : Color.YELLOW)
			.build());
		Player me = client.getLocalPlayer();
		if (me != null && me.getName() != null)
		{
			panelComponent.getChildren().add(LineComponent.builder().left("Player").right(me.getName()).build());
		}
		panelComponent.getChildren().add(LineComponent.builder()
			.left(TIME.format(ZonedDateTime.now(ZoneOffset.UTC)))
			.build());
		return super.render(graphics);
	}
}
