package com.syndicatebingo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.inject.Inject;
import lombok.Value;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayPriority;

/**
 * Bingo popups in the style of the game's collection log banner: one at a time,
 * a few seconds each, queued so several drops from one kill show in turn.
 */
class BingoPopupOverlay extends Overlay
{
	private static final int WIDTH = 330;
	private static final int HEIGHT = 66;
	private static final long SHOW_MS = 4500;
	private static final long FADE_MS = 250;
	private static final int MAX_QUEUED = 10;

	private static final Color BG = new Color(0x2E, 0x27, 0x1C);
	private static final Color OUTER = new Color(0x0E, 0x0E, 0x0C);
	private static final Color INNER = new Color(0x8F, 0x74, 0x40);
	private static final Color TITLE = new Color(0xFF, 0x98, 0x1F);
	private static final Color BAR_BG = new Color(0x1A, 0x15, 0x10);
	private static final Color BAR = new Color(0x3F, 0xBF, 0x7F);

	@Value
	static class Popup
	{
		String title;
		String text;
		/** Item icon, or null. */
		BufferedImage icon;
		/** 0..1 for a progress bar, or negative for none. */
		float progress;
	}

	private final Queue<Popup> queue = new ConcurrentLinkedQueue<>();
	private Popup current;
	private long shownAt;

	@Inject
	BingoPopupOverlay()
	{
		setPosition(OverlayPosition.TOP_CENTER);
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPriority(OverlayPriority.HIGH);
		setMovable(true);
	}

	void show(Popup p)
	{
		if (queue.size() < MAX_QUEUED)
		{
			queue.add(p);
		}
	}

	void clear()
	{
		queue.clear();
		current = null;
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		long now = System.currentTimeMillis();
		if (current == null || now - shownAt > SHOW_MS)
		{
			current = queue.poll();
			shownAt = now;
			if (current == null)
			{
				return null;
			}
		}
		long age = now - shownAt;
		float alpha = Math.min(1f, Math.min(age, SHOW_MS - age) / (float) FADE_MS);
		alpha = Math.max(0f, alpha);

		Composite old = g.getComposite();
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		g.setColor(BG);
		g.fillRect(0, 0, WIDTH, HEIGHT);
		g.setStroke(new BasicStroke(2));
		g.setColor(OUTER);
		g.drawRect(1, 1, WIDTH - 2, HEIGHT - 2);
		g.setStroke(new BasicStroke(1));
		g.setColor(INNER);
		g.drawRect(4, 4, WIDTH - 9, HEIGHT - 9);

		int textLeft = 12;
		if (current.icon != null)
		{
			g.drawImage(current.icon, 12, (HEIGHT - 32) / 2, 36, 32, null);
			textLeft = 54;
		}
		int textWidth = WIDTH - textLeft - 12;
		int centre = textLeft + textWidth / 2;

		g.setFont(FontManager.getRunescapeBoldFont());
		drawCentred(g, current.title, centre, 24, textWidth, TITLE);
		g.setFont(FontManager.getRunescapeFont());
		drawCentred(g, current.text, centre, current.progress >= 0 ? 40 : 44, textWidth, Color.WHITE);

		if (current.progress >= 0)
		{
			int barW = textWidth - 20;
			int barX = centre - barW / 2;
			g.setColor(BAR_BG);
			g.fillRect(barX, 47, barW, 7);
			g.setColor(BAR);
			g.fillRect(barX, 47, Math.round(barW * Math.min(1f, current.progress)), 7);
		}

		g.setComposite(old);
		return new Dimension(WIDTH, HEIGHT);
	}

	private static void drawCentred(Graphics2D g, String text, int centre, int y, int maxWidth, Color color)
	{
		FontMetrics fm = g.getFontMetrics();
		String t = text;
		while (fm.stringWidth(t) > maxWidth && t.length() > 4)
		{
			t = t.substring(0, t.length() - 4) + "...";
		}
		int x = centre - fm.stringWidth(t) / 2;
		g.setColor(Color.BLACK);
		g.drawString(t, x + 1, y + 1);
		g.setColor(color);
		g.drawString(t, x, y);
	}
}
