package com.syndicatebingo;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.time.Instant;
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
 * During the event: codeword + player + UTC clock, so every screenshot carries proof
 * of who and when. Otherwise a small status line (not connected, starts at...), or nothing.
 */
class BingoOverlay extends OverlayPanel
{
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd MMM yyyy  HH:mm:ss 'UTC'", Locale.ENGLISH);
	private static final Color CRIMSON = new Color(0xE0, 0x2A, 0x45);
	private static final Color RED = new Color(0xFF, 0x5A, 0x5A);
	private static final Color ORANGE = new Color(0xF0, 0xA0, 0x32);

	private final Client client;
	private final SyndicateBingoConfig config;
	private final SyndicateBingoPlugin plugin;

	@Inject
	BingoOverlay(Client client, SyndicateBingoConfig config, SyndicateBingoPlugin plugin)
	{
		this.client = client;
		this.config = config;
		this.plugin = plugin;
		setPosition(OverlayPosition.TOP_LEFT);
		// Wide enough for the date and time on one line.
		panelComponent.setPreferredSize(new Dimension(175, 0));
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.showOverlay())
		{
			return null;
		}

		BingoBoard board = plugin.getBoard();
		Instant now = Instant.now();
		boolean running = board != null && board.isRunning(now);
		String code = plugin.codeword();
		// A typed-in codeword means the player wants the proof panel regardless.
		boolean proofPanel = running || !config.codeword().trim().isEmpty();

		// A short status line: left label, optional right value.
		String statusText = null;
		String statusValue = null;
		Color statusColor = Color.GRAY;
		switch (plugin.getStatus())
		{
			case OFF:
				statusText = "Not connected";
				statusValue = "turn on Connect";
				statusColor = RED;
				break;
			case CONNECTING:
				statusText = "Connecting...";
				break;
			case FAILED:
				statusText = "Site unreachable";
				statusValue = "retrying";
				statusColor = ORANGE;
				break;
			case NO_EVENT:
				break;
			case READY:
				if (!running && !board.hasEnded(now) && board.startInstant() != null)
				{
					statusText = "Starts";
					statusValue = SyndicateBingoPlugin.START_TIME.format(board.startInstant());
					statusColor = Color.WHITE;
				}
				break;
		}

		if (!proofPanel && statusText == null)
		{
			return null; // connected, nothing on: stay out of the way
		}

		panelComponent.getChildren().add(TitleComponent.builder().text("Syndicate Bingo").color(CRIMSON).build());
		if (statusText != null)
		{
			panelComponent.getChildren().add(LineComponent.builder()
				.left(statusText).leftColor(statusColor)
				.right(statusValue == null ? "" : statusValue).rightColor(statusColor)
				.build());
		}
		if (proofPanel)
		{
			panelComponent.getChildren().add(LineComponent.builder()
				.left("Codeword")
				.right(code.isEmpty() ? "not set yet" : code)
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
		}
		return super.render(graphics);
	}
}
