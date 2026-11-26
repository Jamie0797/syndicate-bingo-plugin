package com.syndicatebingo;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * Sidebar: the player's own team board. Never shows other teams.
 * Click a tile to see what counts for it and who on the team got what.
 */
class BingoPanel extends PluginPanel
{
	private static final Color DONE = new Color(0x1F, 0x4D, 0x33);
	private static final Color PARTIAL = new Color(0x4D, 0x3B, 0x1F);
	private static final Color SELECTED = new Color(0xE7, 0xB4, 0x4C);
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH).withZone(ZoneOffset.UTC);

	private final JLabel title = new JLabel();
	private final JLabel score = new JLabel();
	private final JLabel members = new JLabel();
	private final JPanel grid = new JPanel(new GridLayout(0, 3, 4, 4));
	private final JLabel detail = new JLabel();
	private final Runnable onRefresh;

	private DropSender.Progress progress;
	private int selectedTile = -1;

	BingoPanel(Runnable onRefresh)
	{
		this.onRefresh = onRefresh;
		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(10, 10, 10, 10));

		JPanel top = new JPanel();
		top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(new Color(0xE0, 0x2A, 0x45));
		score.setFont(FontManager.getRunescapeBoldFont());
		score.setForeground(SELECTED);
		members.setForeground(Color.LIGHT_GRAY);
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
		detail.setBorder(new EmptyBorder(10, 0, 0, 0));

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
		title.setText("Syndicate Bingo");
		score.setText("");
		members.setText(html(text));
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
		score.setText(p.getScore() + " / " + p.getMaxScore() + " pts   " + done + "/" + p.getTiles().size() + " tiles");
		members.setText(html("Team: " + String.join(", ", p.getMembers())));
		grid.removeAll();
		for (DropSender.TeamTile t : p.getTiles())
		{
			grid.add(tileCell(t));
		}
		showDetail();
		revalidate();
		repaint();
	}

	private JPanel tileCell(DropSender.TeamTile t)
	{
		JPanel cell = new JPanel(new BorderLayout());
		cell.setPreferredSize(new Dimension(0, 58));
		cell.setBackground(t.isDone() ? DONE : t.getProgress() > 0 ? PARTIAL : ColorScheme.DARKER_GRAY_COLOR);
		cell.setBorder(t.getId() == selectedTile
			? BorderFactory.createLineBorder(SELECTED, 2)
			: BorderFactory.createEmptyBorder(2, 2, 2, 2));
		String prog = t.isDone() ? "Done" : t.getNeeded() > 1 ? t.getProgress() + "/" + t.getNeeded() : "";
		JLabel label = new JLabel("<html><div style='text-align:center;width:58px'><span style='color:#a8999b'>" + t.getId() + " &middot; "
			+ t.getPoints() + "pt</span><br>" + esc(t.getName()) + (prog.isEmpty() ? "" : "<br><b>" + prog + "</b>") + "</div></html>");
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(Color.WHITE);
		label.setHorizontalAlignment(SwingConstants.CENTER);
		cell.add(label, BorderLayout.CENTER);
		cell.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		cell.setToolTipText(t.getName());
		cell.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				selectedTile = selectedTile == t.getId() ? -1 : t.getId();
				update(progress);
			}
		});
		return cell;
	}

	private void showDetail()
	{
		DropSender.TeamTile t = progress.getTiles().stream().filter(x -> x.getId() == selectedTile).findFirst().orElse(null);
		if (t == null)
		{
			detail.setText(html("<span style='color:#a8999b'>Click a tile to see what counts and who got it.</span>"));
			return;
		}
		StringBuilder sb = new StringBuilder();
		sb.append("<b>").append(esc(t.getName())).append("</b> (").append(t.getPoints()).append(" pts)<br>");
		sb.append(t.isDone() ? "<span style='color:#3fbf7f'>Complete</span>" : t.getNeeded() > 1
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
		detail.setText(html(sb.toString()));
	}

	private static String html(String body)
	{
		return "<html><body style='width:190px'>" + body + "</body></html>";
	}

	private static String esc(String s)
	{
		return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
