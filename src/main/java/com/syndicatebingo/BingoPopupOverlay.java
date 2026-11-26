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
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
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
 * Bingo popups in the style of the clan's board image: a card tinted by the
 * tile's tier (blue 3-4 pts, gold 5-6, purple 7-8, red 9-10), a glowing tier
 * border, the points badge in the corner, a glow behind the item and drifting
 * gold sparkles. One at a time, queued, a few seconds each.
 */
class BingoPopupOverlay extends Overlay
{
	static final int WIDTH = 360;
	static final int HEIGHT = 84;
	private static final int ARC = 14;
	private static final long SHOW_MS = 5000;
	private static final long IN_MS = 320;
	private static final long OUT_MS = 380;
	private static final int MAX_QUEUED = 10;

	private static final Color INK = new Color(0x0B, 0x08, 0x0A);
	private static final Color BASE = new Color(0x10, 0x0C, 0x0E);
	private static final Color GOLD = new Color(0xF0, 0xC8, 0x6A);
	private static final Color GOLD_DIM = new Color(0x8A, 0x6A, 0x2E);
	private static final Color TEAL = new Color(0x7F, 0xD8, 0xF0);
	private static final Color MUTED = new Color(0x9A, 0x8C, 0x90);

	/** Tier colours taken from the board image: bright border, card fill, light text. */
	enum Tier
	{
		BLUE(new Color(0x4A, 0x8B, 0xF0), new Color(0x1E, 0x34, 0x60), new Color(0xA8, 0xC8, 0xFF)),
		GOLD(new Color(0xE8, 0xB1, 0x3F), new Color(0x50, 0x39, 0x12), new Color(0xFF, 0xDB, 0x8C)),
		PURPLE(new Color(0xA7, 0x65, 0xE8), new Color(0x3A, 0x22, 0x57), new Color(0xD6, 0xB4, 0xFF)),
		RED(new Color(0xE5, 0x41, 0x4D), new Color(0x58, 0x17, 0x1F), new Color(0xFF, 0xA0, 0xA8)),
		GREY(new Color(0x8A, 0x84, 0x86), new Color(0x2A, 0x27, 0x28), new Color(0xD0, 0xCA, 0xCC));

		final Color bright;
		final Color fill;
		final Color light;

		Tier(Color bright, Color fill, Color light)
		{
			this.bright = bright;
			this.fill = fill;
			this.light = light;
		}

		static Tier forPoints(int points)
		{
			if (points <= 0)
			{
				return GREY;
			}
			return points <= 4 ? BLUE : points <= 6 ? GOLD : points <= 8 ? PURPLE : RED;
		}
	}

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
		/** Tile points: picks the tier colour and fills the badge; 0 = grey, no badge. */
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

		Tier tier = p.kind == Kind.TEST ? Tier.GREY : Tier.forPoints(p.points);
		boolean complete = p.kind == Kind.COMPLETE || p.kind == Kind.TEAMMATE;
		boolean badge = p.kind != Kind.TEST && p.points > 0;

		card(g, tier, complete, age);
		sparkles(g, age);
		item(g, p, tier);

		int textLeft = 82;
		int textRight = badge ? WIDTH - 68 : WIDTH - 16;
		int centre = (textLeft + textRight) / 2;
		int textWidth = textRight - textLeft;

		// Kicker between two short rules.
		g.setFont(FontManager.getRunescapeSmallFont());
		String kicker = p.kind == Kind.TEAMMATE ? "TEAM UPDATE" : p.kind == Kind.TEST ? "TEST" : "SYNDICATE BINGO";
		Color kickerColor = p.kind == Kind.TEAMMATE ? TEAL : p.kind == Kind.TEST ? MUTED : GOLD;
		int kw = g.getFontMetrics().stringWidth(kicker);
		g.setColor(new Color(kickerColor.getRed(), kickerColor.getGreen(), kickerColor.getBlue(), 110));
		g.fillRect(centre - kw / 2 - 26, 18, 18, 1);
		g.fillRect(centre + kw / 2 + 8, 18, 18, 1);
		text(g, kicker, centre, 22, textWidth, kickerColor);

		// Headline in the tier's light colour, tile name in white.
		g.setFont(FontManager.getRunescapeBoldFont());
		text(g, p.headline, centre, 41, textWidth, p.kind == Kind.TEAMMATE ? TEAL : tier.light);
		g.setFont(FontManager.getRunescapeBoldFont());
		if (p.needed > 1 && p.kind == Kind.PROGRESS)
		{
			text(g, p.text, centre, 57, textWidth, Color.WHITE);
			bar(g, textLeft + 8, 63, textWidth - 16, p.count, p.needed, tier);
		}
		else
		{
			text(g, p.text, centre, 61, textWidth, Color.WHITE);
		}

		if (badge)
		{
			badge(g, p, tier);
		}
		if (complete)
		{
			shine(g, age);
		}

		g.setTransform(oldTransform);
		g.setComposite(oldComposite);
	}

	private static Shape cardShape()
	{
		return new RoundRectangle2D.Float(0, 0, WIDTH - 1, HEIGHT - 1, ARC, ARC);
	}

	private static void card(Graphics2D g, Tier tier, boolean complete, long age)
	{
		Shape card = cardShape();

		// Tier glow around the card; pulses on completions.
		float pulse = complete ? (float) (0.55 + 0.45 * Math.sin(age / 240.0)) : 0.45f;
		for (int i = 6; i >= 1; i--)
		{
			int a = Math.round((30 - i * 4) * pulse * 2);
			g.setColor(alpha(tier.bright, Math.max(0, Math.min(255, a))));
			g.setStroke(new BasicStroke(i * 2f));
			g.draw(card);
		}
		g.setStroke(new BasicStroke(1f));

		// Card body: tier tint at the top fading into near black.
		g.setPaint(new GradientPaint(0, 0, tier.fill, 0, HEIGHT, BASE));
		g.fill(card);

		// Light pooling in from the top, like the board's lit cards.
		Shape oldClip = g.getClip();
		g.clip(card);
		g.setPaint(new RadialGradientPaint(WIDTH * 0.45f, -10f, WIDTH * 0.6f,
			new float[]{0f, 1f}, new Color[]{alpha(tier.bright, 70), alpha(tier.bright, 0)}));
		g.fillRect(0, 0, WIDTH, HEIGHT);
		// Top edge highlight.
		g.setPaint(new GradientPaint(0, 0, alpha(Color.WHITE, 40), 0, 10, alpha(Color.WHITE, 0)));
		g.fillRect(0, 0, WIDTH, 10);
		g.setClip(oldClip);

		// Crisp tier border with a dark inner line.
		g.setStroke(new BasicStroke(1.5f));
		g.setColor(tier.bright);
		g.draw(card);
		g.setStroke(new BasicStroke(1f));
		g.setColor(alpha(INK, 160));
		g.draw(new RoundRectangle2D.Float(2, 2, WIDTH - 5, HEIGHT - 5, ARC - 3, ARC - 3));
	}

	/** Gold motes drifting upwards, like the board image's background. */
	private static void sparkles(Graphics2D g, long age)
	{
		Shape oldClip = g.getClip();
		g.clip(cardShape());
		for (int i = 0; i < 16; i++)
		{
			int seed = i * 7919 + 13;
			float speed = 0.010f + (seed % 7) * 0.0025f;
			int x = (seed * 31) % (WIDTH - 10) + 5;
			int y = HEIGHT - Math.floorMod((int) (age * speed) + seed % HEIGHT, HEIGHT + 10) + 5;
			float twinkle = (float) (0.5 + 0.5 * Math.sin(age / 180.0 + i));
			int size = 1 + (seed % 3 == 0 ? 1 : 0);
			g.setColor(alpha(GOLD, Math.round(40 + 120 * twinkle)));
			g.fill(new Ellipse2D.Float(x, y, size + 1, size + 1));
			if (size > 1)
			{
				g.setColor(alpha(GOLD, Math.round(25 * twinkle)));
				g.fill(new Ellipse2D.Float(x - 2, y - 2, size + 5, size + 5));
			}
		}
		g.setClip(oldClip);
	}

	/** Tile number top-left, then the item over a soft tier glow (or the tile number, big). */
	private static void item(Graphics2D g, Popup p, Tier tier)
	{
		int cx = 44;
		int cy = 46;

		if (p.kind != Kind.TEST)
		{
			g.setFont(FontManager.getRunescapeSmallFont());
			String n = String.format("%02d", p.tileId);
			g.setColor(alpha(Color.WHITE, 130));
			g.drawString(n, 12, 17);
		}

		g.setPaint(new RadialGradientPaint(cx, cy, 34f, new float[]{0f, 0.55f, 1f},
			new Color[]{alpha(tier.bright, 120), alpha(tier.bright, 35), alpha(tier.bright, 0)}));
		g.fill(new Ellipse2D.Float(cx - 34, cy - 34, 68, 68));

		if (p.icon != null)
		{
			// Item sprites are 36x32; scale x1.25 for presence, nearest-neighbour keeps them crisp.
			g.drawImage(p.icon, cx - 22, cy - 20, 45, 40, null);
		}
		else
		{
			g.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 24f));
			String n = p.kind == Kind.TEST ? "?" : String.valueOf(p.tileId);
			FontMetrics fm = g.getFontMetrics();
			int x = cx - fm.stringWidth(n) / 2;
			int y = cy + fm.getAscent() / 2 - 3;
			g.setColor(INK);
			g.drawString(n, x + 1, y + 1);
			g.setColor(tier.light);
			g.drawString(n, x, y);
		}
	}

	/** The board's square points badge, bigger, with "+" on completions. */
	private static void badge(Graphics2D g, Popup p, Tier tier)
	{
		int s = 40;
		int x = WIDTH - 14 - s;
		int y = 14;
		boolean complete = p.kind == Kind.COMPLETE || p.kind == Kind.TEAMMATE;

		g.setColor(alpha(INK, 200));
		g.fillRoundRect(x - 1, y, s + 2, s + 2, 9, 9);
		g.setPaint(new GradientPaint(0, y, brighter(tier.bright), 0, y + s, tier.bright.darker()));
		g.fillRoundRect(x, y - 1, s, s, 8, 8);
		g.setColor(alpha(Color.WHITE, 70));
		g.drawRoundRect(x, y - 1, s - 1, s - 1, 8, 8);

		g.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, complete ? 22f : 20f));
		String n = (complete ? "+" : "") + p.points;
		FontMetrics fm = g.getFontMetrics();
		int nx = x + s / 2 - fm.stringWidth(n) / 2;
		int ny = y + s / 2 + fm.getAscent() / 2 - 4;
		g.setColor(alpha(INK, 180));
		g.drawString(n, nx + 1, ny + 1);
		g.setColor(Color.WHITE);
		g.drawString(n, nx, ny);

		g.setFont(FontManager.getRunescapeSmallFont());
		String l = p.points == 1 ? "PT" : "PTS";
		int lx = x + s / 2 - g.getFontMetrics().stringWidth(l) / 2;
		g.setColor(INK);
		g.drawString(l, lx + 1, y + s + 13);
		g.setColor(tier.light);
		g.drawString(l, lx, y + s + 12);
	}

	/** Progress bar with the count written beside it (readable on every tier colour). */
	private static void bar(Graphics2D g, int x, int y, int w, int count, int needed, Tier tier)
	{
		g.setFont(FontManager.getRunescapeBoldFont());
		String label = count + "/" + needed;
		int labelW = g.getFontMetrics().stringWidth(label);
		int bw = w - labelW - 8;
		int h = 8;
		g.setColor(INK);
		g.fillRoundRect(x - 1, y - 1, bw + 2, h + 2, 6, 6);
		g.setColor(new Color(0x15, 0x11, 0x13));
		g.fillRoundRect(x, y, bw, h, 5, 5);
		int fill = Math.round(bw * Math.min(1f, count / (float) needed));
		if (fill > 0)
		{
			g.setPaint(new GradientPaint(0, y, brighter(tier.bright), 0, y + h, tier.bright.darker()));
			g.fillRoundRect(x, y, fill, h, 5, 5);
			g.setColor(alpha(Color.WHITE, 70));
			g.fillRect(x + 2, y + 1, Math.max(0, fill - 4), 2);
		}
		g.setColor(alpha(INK, 90));
		for (int i = 1; i < 10; i++)
		{
			g.fillRect(x + bw * i / 10, y + 1, 1, h - 2);
		}
		int lx = x + bw + 8;
		int ly = y + h + 1;
		g.setColor(INK);
		g.drawString(label, lx + 1, ly + 1);
		g.setColor(tier.light);
		g.drawString(label, lx, ly);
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
		g.clip(cardShape());
		g.setPaint(new GradientPaint(x - 40, 0, new Color(255, 245, 220, 0), x, 0, new Color(255, 245, 220, 80), true));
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

	private static Color alpha(Color c, int a)
	{
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
	}

	private static Color brighter(Color c)
	{
		return new Color(Math.min(255, c.getRed() + 40), Math.min(255, c.getGreen() + 40), Math.min(255, c.getBlue() + 40));
	}

	private static float easeOut(float t)
	{
		return 1f - (1f - t) * (1f - t) * (1f - t);
	}
}
