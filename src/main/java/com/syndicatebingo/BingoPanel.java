package com.syndicatebingo;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToolTip;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.AsyncBufferedImage;
import org.apache.commons.text.StringEscapeUtils;

/**
 * Sidebar: the player's own team board, drawn like the clan's board image.
 * Never shows other teams. Click a tile to see what counts and who got it.
 */
class BingoPanel extends PluginPanel
{
	private static final Color GOLD = new Color(0xF0, 0xC8, 0x6A);
	private static final Color MUTED = new Color(0xA8, 0x99, 0x9B);
	private static final Color DONE = new Color(0x4C, 0xD6, 0x7A);
	private static final Color BASE = new Color(0x10, 0x0C, 0x0E);
	private static final Color INK = new Color(0x0B, 0x08, 0x0A);
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH).withZone(ZoneOffset.UTC);

	private final JLabel title = new JLabel();
	private final JLabel score = new JLabel();
	private final JLabel members = new JLabel();
	private final JPanel grid = new JPanel(new GridLayout(0, 3, 5, 5));
	private final JLabel detail = new JLabel();
	private final IntFunction<BufferedImage> icons;
	/** Item icons by id; loaded once, repainted when they arrive. */
	private final Map<Integer, BufferedImage> iconCache = new HashMap<>();

	private DropSender.Progress progress;
	private int selectedTile = -1;

	BingoPanel(Runnable onRefresh, IntFunction<BufferedImage> icons)
	{
		this.icons = icons;
		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(10, 8, 10, 8));

		JPanel top = new JPanel();
		top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
		JLabel kicker = new JLabel("SYNDICATE BINGO");
		kicker.setFont(FontManager.getRunescapeSmallFont());
		kicker.setForeground(new Color(0xE0, 0x2A, 0x45));
		title.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 20f));
		title.setForeground(GOLD);
		// Team name and score come from the server: plain text only, never HTML.
		title.putClientProperty("html.disable", Boolean.TRUE);
		score.putClientProperty("html.disable", Boolean.TRUE);
		score.setFont(FontManager.getRunescapeBoldFont());
		score.setForeground(Color.WHITE);
		members.setForeground(MUTED);
		members.setFont(FontManager.getRunescapeSmallFont());
		top.add(kicker);
		top.add(title);
		top.add(score);
		top.add(members);

		JButton refresh = new JButton("Refresh");
		refresh.setFocusable(false);
		refresh.addActionListener(e -> onRefresh.run());
		JPanel refreshRow = new JPanel(new BorderLayout());
		refreshRow.setBorder(new EmptyBorder(6, 0, 8, 0));
		refreshRow.add(refresh, BorderLayout.CENTER);
		top.add(refreshRow);

		detail.setVerticalAlignment(SwingConstants.TOP);
		detail.setBorder(new EmptyBorder(10, 2, 0, 2));

		JPanel body = new JPanel(new BorderLayout());
		body.add(grid, BorderLayout.NORTH);
		body.add(detail, BorderLayout.CENTER);

		add(top, BorderLayout.NORTH);
		add(body, BorderLayout.CENTER);
		showMessage("Turn on 'Connect to Syndicate Bingo' in the plugin settings to see your team's board.");
	}

	/** Call on the Swing thread. */
	void showMessage(String text)
	{
		progress = null;
		title.setText("The Board");
		score.setText("");
		members.setText(html(esc(text), MUTED));
		grid.removeAll();
		detail.setText("");
		revalidate();
		repaint();
	}

	/** Call on the Swing thread. */
	void update(DropSender.Progress p)
	{
		if (p == null || p.getTeam() == null)
		{
			showMessage("You are not on a team in this bingo. Ask an admin if you should be.");
			return;
		}
		if (p.getTiles() == null)
		{
			return;
		}
		progress = p;
		title.setText(p.getTeam());
		long done = p.getTiles().stream().filter(DropSender.TeamTile::isDone).count();
		score.setText(p.getScore() + " / " + p.getMaxScore() + " pts    " + done + "/" + p.getTiles().size() + " tiles");
		members.setText(html(esc(String.join(", ", p.getMembers())), MUTED));
		grid.removeAll();
		for (DropSender.TeamTile t : p.getTiles())
		{
			grid.add(new TileCard(t));
		}
		showDetail();
		revalidate();
		repaint();
	}

	private BufferedImage icon(int itemId)
	{
		if (itemId <= 0)
		{
			return null;
		}
		return iconCache.computeIfAbsent(itemId, id ->
		{
			BufferedImage img = icons.apply(id);
			if (img instanceof AsyncBufferedImage)
			{
				((AsyncBufferedImage) img).onLoaded(grid::repaint);
			}
			return img;
		});
	}

	/** One board tile, painted like the clan's board image. */
	private class TileCard extends JComponent
	{
		private final DropSender.TeamTile t;

		TileCard(DropSender.TeamTile t)
		{
			this.t = t;
			setPreferredSize(new Dimension(64, 84));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			setToolTipText(t.getName() + " (" + t.getPoints() + " pts)");
			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mouseClicked(MouseEvent e)
				{
					selectedTile = selectedTile == t.getId() ? -1 : t.getId();
					BingoPanel.this.update(progress);
				}
			});
		}

		/** Tile names come from the server: show the tooltip as plain text. */
		@Override
		public JToolTip createToolTip()
		{
			JToolTip tip = super.createToolTip();
			tip.putClientProperty("html.disable", Boolean.TRUE);
			return tip;
		}

		@Override
		protected void paintComponent(Graphics graphics)
		{
			Graphics2D g = (Graphics2D) graphics.create();
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			int w = getWidth();
			int h = getHeight();
			BingoPopupOverlay.Tier tier = BingoPopupOverlay.Tier.forPoints(t.getPoints());
			boolean selected = t.getId() == selectedTile;
			Shape card = new RoundRectangle2D.Float(1, 1, w - 3, h - 3, 10, 10);

			// Body: tier tint fading to near black; light from the top.
			g.setPaint(new GradientPaint(0, 0, tier.fill, 0, h, BASE));
			g.fill(card);
			g.setClip(card);
			g.setPaint(new RadialGradientPaint(w / 2f, -6f, w * 0.9f, new float[]{0f, 1f},
				new Color[]{alpha(tier.bright, t.isDone() ? 90 : 45), alpha(tier.bright, 0)}));
			g.fillRect(0, 0, w, h);
			g.setClip(null);

			// Glow behind the item.
			int cx = w / 2;
			int cy = 33;
			g.setPaint(new RadialGradientPaint(cx, cy, 24f, new float[]{0f, 1f},
				new Color[]{alpha(tier.bright, t.isDone() ? 110 : 60), alpha(tier.bright, 0)}));
			g.fill(new Ellipse2D.Float(cx - 24, cy - 24, 48, 48));

			BufferedImage img = icon(t.getIcon());
			if (img != null)
			{
				g.drawImage(img, cx - 18, cy - 16, 36, 32, null);
			}

			// Not-yet tiles are dimmed so done tiles stand out.
			if (!t.isDone())
			{
				g.setColor(alpha(BASE, 95));
				g.fill(card);
			}

			// Tile number top-left, points badge top-right.
			g.setFont(FontManager.getRunescapeSmallFont());
			g.setColor(alpha(Color.WHITE, 140));
			g.drawString(String.format("%02d", t.getId()), 6, 13);
			String pts = String.valueOf(t.getPoints());
			FontMetrics fm = g.getFontMetrics();
			int bw = Math.max(14, fm.stringWidth(pts) + 6);
			g.setPaint(new GradientPaint(0, 4, brighter(tier.bright), 0, 18, tier.bright.darker()));
			g.fillRoundRect(w - bw - 5, 4, bw, 14, 4, 4);
			g.setColor(Color.WHITE);
			g.drawString(pts, w - bw - 5 + (bw - fm.stringWidth(pts)) / 2, 15);

			// Name, up to two lines.
			lines(g, t.getName(), w, 60, t.isDone() ? Color.WHITE : new Color(0xD8, 0xD0, 0xD2));

			// Progress bar for set tiles; tick for done tiles.
			if (!t.isDone() && t.getNeeded() > 1)
			{
				int bx = 6;
				int by = h - 9;
				int bwid = w - 12;
				g.setColor(INK);
				g.fillRoundRect(bx, by, bwid, 4, 3, 3);
				int fill = Math.round(bwid * Math.min(1f, t.getProgress() / (float) t.getNeeded()));
				g.setColor(tier.bright);
				g.fillRoundRect(bx, by, fill, 4, 3, 3);
			}
			if (t.isDone())
			{
				// Tick beside the tile number.
				int tx = 21;
				int ty = 4;
				g.setColor(INK);
				g.fill(new Ellipse2D.Float(tx - 1, ty - 1, 14, 14));
				g.setColor(DONE);
				g.fill(new Ellipse2D.Float(tx, ty, 12, 12));
				g.setColor(INK);
				g.setStroke(new BasicStroke(1.8f));
				g.drawLine(tx + 3, ty + 6, tx + 5, ty + 9);
				g.drawLine(tx + 5, ty + 9, tx + 9, ty + 3);
			}

			// Border: tier colour; gold and thicker when selected.
			g.setStroke(new BasicStroke(selected ? 2.2f : t.isDone() ? 1.6f : 1f));
			g.setColor(selected ? GOLD : t.isDone() ? tier.bright : alpha(tier.bright, 150));
			g.draw(card);
			g.dispose();
		}
	}

	private static void lines(Graphics2D g, String name, int w, int y, Color color)
	{
		g.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g.getFontMetrics();
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : name.split(" "))
		{
			String next = line.length() == 0 ? word : line + " " + word;
			if (fm.stringWidth(next) > w - 8 && line.length() > 0)
			{
				out.add(line.toString());
				line = new StringBuilder(word);
			}
			else
			{
				line = new StringBuilder(next);
			}
		}
		out.add(line.toString());
		for (int i = 0; i < Math.min(2, out.size()); i++)
		{
			String s = out.get(i);
			if (i == 1 && out.size() > 2)
			{
				s = s + "...";
			}
			int x = (w - fm.stringWidth(s)) / 2;
			g.setColor(INK);
			g.drawString(s, x + 1, y + i * 11 + 1);
			g.setColor(color);
			g.drawString(s, x, y + i * 11);
		}
	}

	private void showDetail()
	{
		DropSender.TeamTile t = progress.getTiles().stream().filter(x -> x.getId() == selectedTile).findFirst().orElse(null);
		if (t == null)
		{
			detail.setText(html("Click a tile to see what counts and who got it.", MUTED));
			return;
		}
		StringBuilder sb = new StringBuilder();
		sb.append("<b style='color:#f0c86a'>").append(esc(t.getName())).append("</b> &nbsp;").append(t.getPoints()).append(" pts<br>");
		sb.append(t.isDone() ? "<span style='color:#4cd67a'>Complete</span>" : t.getNeeded() > 1
			? "Progress " + t.getProgress() + "/" + t.getNeeded() : "Not yet").append("<br><br>");
		sb.append("<span style='color:#a8999b'>Counts:</span><br>");
		int shown = 0;
		for (String item : t.getCounts())
		{
			if (shown++ == 12)
			{
				sb.append("... and ").append(t.getCounts().size() - 12).append(" more<br>");
				break;
			}
			sb.append(esc(item)).append("<br>");
		}
		sb.append("<br><span style='color:#a8999b'>Team drops:</span><br>");
		if (t.getDrops().isEmpty())
		{
			sb.append("None yet");
		}
		for (DropSender.TeamDrop d : t.getDrops())
		{
			sb.append(esc(d.getRsn())).append(": ").append(d.getQty() > 1 ? d.getQty() + " x " : "").append(esc(d.getItem()));
			try
			{
				sb.append(" <span style='color:#a8999b'>").append(WHEN.format(Instant.parse(d.getAt()))).append("</span>");
			}
			catch (Exception ignored)
			{
				// time shown only when valid
			}
			sb.append("<br>");
		}
		detail.setText(html(sb.toString(), Color.WHITE));
	}

	private static String html(String body, Color color)
	{
		return String.format("<html><body style='width:168px;color:#%06x'>%s</body></html>", color.getRGB() & 0xFFFFFF, body);
	}

	private static String esc(String s)
	{
		return s == null ? "" : StringEscapeUtils.escapeHtml4(s);
	}

	private static Color alpha(Color c, int a)
	{
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, a)));
	}

	private static Color brighter(Color c)
	{
		return new Color(Math.min(255, c.getRed() + 40), Math.min(255, c.getGreen() + 40), Math.min(255, c.getBlue() + 40));
	}
}
