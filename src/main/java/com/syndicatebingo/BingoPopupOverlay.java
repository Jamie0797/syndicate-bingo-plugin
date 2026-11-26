package com.syndicatebingo;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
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
 * Bingo popups drawn like an OSRS achievement banner: bevelled gold frame on dark
 * stone, a medallion holding the item, and a shine sweep when a tile completes.
 * One at a time, queued, a few seconds each.
 */
class BingoPopupOverlay extends Overlay
{
	static final int WIDTH = 360;
	static final int HEIGHT = 84;
	private static final long SHOW_MS = 5000;
	private static final long IN_MS = 320;
	private static final long OUT_MS = 380;
	private static final int MAX_QUEUED = 10;

	private static final Color STONE_TOP = new Color(0x3D, 0x32, 0x24);
	private static final Color STONE_BOTTOM = new Color(0x1C, 0x16, 0x10);
	private static final Color GOLD_LIGHT = new Color(0xF2, 0xD2, 0x7A);
	private static final Color GOLD = new Color(0xC8, 0x9B, 0x3C);
	private static final Color GOLD_DARK = new Color(0x5E, 0x45, 0x1A);
	private static final Color INK = new Color(0x0B, 0x09, 0x07);
	private static final Color ORANGE = new Color(0xFF, 0x98, 0x1F);
	private static final Color CRIMSON = new Color(0xD8, 0x2A, 0x43);
	private static final Color GREEN = new Color(0x4C, 0xD6, 0x7A);
	private static final Color GREEN_DARK = new Color(0x1E, 0x6B, 0x3A);
	private static final Color TEAL = new Color(0x6F, 0xC8, 0xE6);
	private static final Color MUTED = new Color(0xB5, 0xA6, 0x8A);

	enum Kind
	{
		/** This player's drop completed a tile. */
		COMPLETE,
		/** A set tile moved forward. */
		PROGRESS,
		/** A teammate completed a tile. */
		TEAMMATE,
		/** The Test item setting matched. */
		TEST
	}

	@Value
	static class Popup
	{
		Kind kind;
		/** Big line, e.g. "Tile complete!" */
		String headline;
		/** Second line, e.g. the tile name. */
		String text;
		int tileId;
		/** Item icon, or null (the tile number is shown instead). */
		BufferedImage icon;
		/** Set tiles: progress so far and how many are needed; needed 0 = no bar. */
		int count;
		int needed;
		/** Tile points, shown as a "+N PTS" plaque on completions; 0 = none. */
		int points;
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
		paint(g, current, now - shownAt);
		return new Dimension(WIDTH, HEIGHT);
	}

	/** Draws one popup frame at the given age (ms). Static so it can be previewed outside the client. */
	static void paint(Graphics2D g, Popup p, long age)
	{
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

		// Slide down + fade in, fade out at the end.
		float in = Math.min(1f, age / (float) IN_MS);
		float out = Math.min(1f, Math.max(0f, (SHOW_MS - age) / (float) OUT_MS));
		float alpha = Math.min(easeOut(in), out);
		int slide = Math.round((1f - easeOut(in)) * -14);

		Composite oldComposite = g.getComposite();
		AffineTransform oldTransform = g.getTransform();
		g.translate(0, slide);
		g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));

		boolean complete = p.kind == Kind.COMPLETE || p.kind == Kind.TEAMMATE;
		Color accent = p.kind == Kind.TEAMMATE ? TEAL : p.kind == Kind.TEST ? MUTED : complete ? GOLD_LIGHT : GREEN;

		frame(g, complete, age, accent);
		medallion(g, p, accent);

		boolean plaque = complete && p.points > 0;
		int textLeft = 84;
		int textRight = plaque ? WIDTH - 72 : WIDTH - 16;
		int centre = (textLeft + textRight) / 2;
		int textWidth = textRight - textLeft;

		// Kicker: "SYNDICATE BINGO" between two short gold rules.
		g.setFont(FontManager.getRunescapeSmallFont());
		String kicker = p.kind == Kind.TEAMMATE ? "TEAM UPDATE" : p.kind == Kind.TEST ? "TEST" : "SYNDICATE BINGO";
		FontMetrics km = g.getFontMetrics();
		int kw = km.stringWidth(kicker);
		g.setColor(GOLD_DARK);
		g.fillRect(centre - kw / 2 - 30, 19, 22, 1);
		g.fillRect(centre + kw / 2 + 8, 19, 22, 1);
		g.setColor(GOLD);
		g.fillRect(centre - kw / 2 - 18, 19, 10, 1);
		g.fillRect(centre + kw / 2 + 8, 19, 10, 1);
		text(g, kicker, centre, 23, textWidth, p.kind == Kind.TEST ? MUTED : CRIMSON);

		// Headline in the game's achievement orange.
		g.setFont(FontManager.getRunescapeBoldFont());
		text(g, p.headline, centre, 42, textWidth, p.kind == Kind.TEAMMATE ? TEAL : ORANGE);

		// Tile name, or a progress bar with the count.
		g.setFont(FontManager.getRunescapeFont());
		if (p.needed > 1 && p.kind == Kind.PROGRESS)
		{
			text(g, p.text, centre, 58, textWidth, Color.WHITE);
			bar(g, textLeft + 10, 64, textWidth - 20, p.count, p.needed);
		}
		else
		{
			text(g, p.text, centre, 62, textWidth, Color.WHITE);
		}

		if (plaque)
		{
			plaque(g, p.points, accent);
		}
		if (complete)
		{
			shine(g, age);
		}

		g.setTransform(oldTransform);
		g.setComposite(oldComposite);
	}

	private static void frame(Graphics2D g, boolean complete, long age, Color accent)
	{
		int w = WIDTH;
		int h = HEIGHT;

		// Soft drop shadow.
		g.setColor(new Color(0, 0, 0, 90));
		g.fillRoundRect(3, 4, w - 3, h - 3, 10, 10);

		// Stone body.
		g.setPaint(new GradientPaint(0, 0, STONE_TOP, 0, h, STONE_BOTTOM));
		g.fillRoundRect(0, 0, w - 1, h - 1, 10, 10);

		// Faint diagonal grain.
		Shape oldClip = g.getClip();
		g.clipRect(3, 3, w - 7, h - 7);
		g.setColor(new Color(255, 255, 255, 9));
		for (int x = -h; x < w; x += 6)
		{
			g.drawLine(x, h, x + h, 0);
		}
		g.setClip(oldClip);

		// Bevelled gold frame: dark outline, light top-left, dark bottom-right.
		g.setStroke(new BasicStroke(2f));
		g.setColor(INK);
		g.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);
		g.setStroke(new BasicStroke(1f));
		g.setPaint(new GradientPaint(0, 2, GOLD_LIGHT, 0, h - 2, GOLD_DARK));
		g.drawRoundRect(2, 2, w - 5, h - 5, 8, 8);
		g.setColor(new Color(0, 0, 0, 120));
		g.drawRoundRect(4, 4, w - 9, h - 9, 6, 6);

		// Completion glow pulses on the frame.
		if (complete)
		{
			float pulse = (float) (0.5 + 0.5 * Math.sin(age / 260.0));
			g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), (int) (40 + 70 * pulse)));
			g.setStroke(new BasicStroke(2f));
			g.drawRoundRect(1, 1, w - 3, h - 3, 10, 10);
			g.setStroke(new BasicStroke(1f));
		}

		// Corner studs.
		stud(g, 9, 9);
		stud(g, w - 10, 9);
		stud(g, 9, h - 10);
		stud(g, w - 10, h - 10);
	}

	private static void stud(Graphics2D g, int cx, int cy)
	{
		Polygon d = new Polygon(new int[]{cx, cx + 3, cx, cx - 3}, new int[]{cy - 3, cy, cy + 3, cy}, 4);
		g.setColor(INK);
		g.fillPolygon(new Polygon(new int[]{cx, cx + 4, cx, cx - 4}, new int[]{cy - 4, cy, cy + 4, cy}, 4));
		g.setColor(GOLD);
		g.fillPolygon(d);
		g.setColor(GOLD_LIGHT);
		g.fillRect(cx - 1, cy - 2, 1, 1);
	}

	private static void medallion(Graphics2D g, Popup p, Color accent)
	{
		int cx = 44;
		int cy = HEIGHT / 2;
		int r = 27;

		g.setColor(INK);
		g.fill(new Ellipse2D.Float(cx - r - 2, cy - r - 2, (r + 2) * 2, (r + 2) * 2));
		g.setPaint(new GradientPaint(cx - r, cy - r, GOLD_LIGHT, cx + r, cy + r, GOLD_DARK));
		g.fill(new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
		int ir = r - 4;
		g.setPaint(new GradientPaint(0, cy - ir, new Color(0x14, 0x10, 0x0B), 0, cy + ir, new Color(0x2C, 0x23, 0x18)));
		g.fill(new Ellipse2D.Float(cx - ir, cy - ir, ir * 2, ir * 2));
		g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 70));
		g.draw(new Ellipse2D.Float(cx - ir + 1, cy - ir + 1, ir * 2 - 2, ir * 2 - 2));

		if (p.icon != null)
		{
			// Item sprites are 36x32; draw at 1x so they stay crisp.
			g.drawImage(p.icon, cx - 18, cy - 16, 36, 32, null);
		}
		else
		{
			g.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 20f));
			String n = p.kind == Kind.TEST ? "?" : String.valueOf(p.tileId);
			FontMetrics fm = g.getFontMetrics();
			int x = cx - fm.stringWidth(n) / 2;
			int y = cy + fm.getAscent() / 2 - 2;
			g.setColor(INK);
			g.drawString(n, x + 1, y + 1);
			g.setColor(accent);
			g.drawString(n, x, y);
		}

		// Tile number tab under the medallion when an icon is showing.
		if (p.icon != null && p.kind != Kind.TEST)
		{
			g.setFont(FontManager.getRunescapeSmallFont());
			String n = "#" + p.tileId;
			FontMetrics fm = g.getFontMetrics();
			int tw = fm.stringWidth(n) + 8;
			int tx = cx - tw / 2;
			int ty = cy + r - 7;
			g.setColor(INK);
			g.fillRoundRect(tx - 1, ty - 1, tw + 2, 13, 6, 6);
			g.setColor(GOLD_DARK);
			g.fillRoundRect(tx, ty, tw, 11, 5, 5);
			g.setColor(GOLD_LIGHT);
			g.drawString(n, tx + 4, ty + 9);
		}
	}

	/** "+N PTS" on a small gold plaque at the right. */
	private static void plaque(Graphics2D g, int points, Color accent)
	{
		int w = 50;
		int h = 46;
		int x = WIDTH - 16 - w;
		int y = (HEIGHT - h) / 2;
		// divider
		g.setColor(GOLD_DARK);
		g.fillRect(x - 8, 16, 1, HEIGHT - 32);
		g.setColor(new Color(0, 0, 0, 120));
		g.fillRect(x - 7, 16, 1, HEIGHT - 32);

		g.setColor(INK);
		g.fillRoundRect(x - 1, y - 1, w + 2, h + 2, 8, 8);
		g.setPaint(new GradientPaint(0, y, new Color(0x2A, 0x21, 0x15), 0, y + h, new Color(0x16, 0x11, 0x0B)));
		g.fillRoundRect(x, y, w, h, 7, 7);
		g.setPaint(new GradientPaint(0, y, GOLD_LIGHT, 0, y + h, GOLD_DARK));
		g.drawRoundRect(x, y, w - 1, h - 1, 7, 7);

		g.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 22f));
		String n = "+" + points;
		FontMetrics fm = g.getFontMetrics();
		int nx = x + w / 2 - fm.stringWidth(n) / 2;
		g.setColor(INK);
		g.drawString(n, nx + 1, y + 26);
		g.setColor(accent);
		g.drawString(n, nx, y + 25);

		g.setFont(FontManager.getRunescapeSmallFont());
		String l = points == 1 ? "PT" : "PTS";
		fm = g.getFontMetrics();
		int lx = x + w / 2 - fm.stringWidth(l) / 2;
		g.setColor(INK);
		g.drawString(l, lx + 1, y + 39);
		g.setColor(MUTED);
		g.drawString(l, lx, y + 38);
	}

	private static void bar(Graphics2D g, int x, int y, int w, int count, int needed)
	{
		int h = 9;
		g.setColor(INK);
		g.fillRoundRect(x - 1, y - 1, w + 2, h + 2, 5, 5);
		g.setColor(new Color(0x15, 0x11, 0x0C));
		g.fillRoundRect(x, y, w, h, 4, 4);
		int fill = Math.round(w * Math.min(1f, count / (float) needed));
		if (fill > 0)
		{
			g.setPaint(new GradientPaint(0, y, GREEN, 0, y + h, GREEN_DARK));
			g.fillRoundRect(x, y, fill, h, 4, 4);
			g.setColor(new Color(255, 255, 255, 60));
			g.fillRect(x + 2, y + 1, Math.max(0, fill - 4), 2);
		}
		// Tick marks every 10%.
		g.setColor(new Color(0, 0, 0, 90));
		for (int i = 1; i < 10; i++)
		{
			int tx = x + w * i / 10;
			g.fillRect(tx, y + 1, 1, h - 2);
		}
		g.setFont(FontManager.getRunescapeSmallFont());
		String label = count + " / " + needed;
		FontMetrics fm = g.getFontMetrics();
		int lx = x + w / 2 - fm.stringWidth(label) / 2;
		g.setColor(INK);
		g.drawString(label, lx + 1, y + h);
		g.setColor(Color.WHITE);
		g.drawString(label, lx, y + h - 1);
	}

	/** A bright band sweeping across once, just after the popup appears. */
	private static void shine(Graphics2D g, long age)
	{
		long start = 250;
		long dur = 900;
		if (age < start || age > start + dur)
		{
			return;
		}
		float t = (age - start) / (float) dur;
		int x = Math.round(-80 + (WIDTH + 160) * t);
		Shape oldClip = g.getClip();
		g.clipRect(3, 3, WIDTH - 7, HEIGHT - 7);
		g.setPaint(new GradientPaint(x - 40, 0, new Color(255, 240, 200, 0), x, 0, new Color(255, 240, 200, 70), true));
		g.fillPolygon(new int[]{x - 40, x + 10, x + 40, x - 10}, new int[]{0, 0, HEIGHT, HEIGHT}, 4);
		g.setClip(oldClip);
	}

	private static void text(Graphics2D g, String s, int centre, int y, int maxWidth, Color color)
	{
		FontMetrics fm = g.getFontMetrics();
		String t = s == null ? "" : s;
		while (fm.stringWidth(t) > maxWidth && t.length() > 4)
		{
			t = t.substring(0, t.length() - 4) + "...";
		}
		int x = centre - fm.stringWidth(t) / 2;
		g.setColor(INK);
		g.drawString(t, x + 1, y + 1);
		g.setColor(color);
		g.drawString(t, x, y);
	}

	private static float easeOut(float t)
	{
		return 1f - (1f - t) * (1f - t) * (1f - t);
	}
}
