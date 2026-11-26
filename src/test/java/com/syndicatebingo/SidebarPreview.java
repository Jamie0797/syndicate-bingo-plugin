package com.syndicatebingo;

import com.google.gson.Gson;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileReader;
import java.io.Reader;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.UIManager;

/** Renders the sidebar board to build/sidebar-preview.png (run by hand, not a test). */
public class SidebarPreview
{
	public static void main(String[] args) throws Exception
	{
		UIManager.put("Panel.background", new Color(0x1E, 0x1E, 0x1E));
		DropSender.Progress p;
		try (Reader r = new FileReader("build/preview-team.json"))
		{
			p = new Gson().fromJson(r, DropSender.Progress.class);
		}
		BingoPanel panel = new BingoPanel(() -> { }, id ->
		{
			try
			{
				return ImageIO.read(new File("build/icons/" + id + ".png"));
			}
			catch (Exception e)
			{
				return null;
			}
		});
		panel.update(p);
		// Select a done tile so the detail section shows.
		dark(panel);
		int w = 225;
		panel.setSize(w, 2000);
		layout(panel);
		int h = panel.getPreferredSize().height;
		panel.setSize(w, h);
		layout(panel);

		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(new Color(0x1E, 0x1E, 0x1E));
		g.fillRect(0, 0, w, h);
		panel.printAll(g);
		g.dispose();
		ImageIO.write(out, "png", new File("build/sidebar-preview.png"));
		System.out.println(new File("build/sidebar-preview.png").getAbsolutePath());
	}

	private static void layout(Container c)
	{
		c.doLayout();
		for (Component child : c.getComponents())
		{
			if (child instanceof Container)
			{
				layout((Container) child);
			}
		}
	}

	private static void dark(Container c)
	{
		c.setBackground(new Color(0x1E, 0x1E, 0x1E));
		if (c instanceof JComponent)
		{
			((JComponent) c).setOpaque(true);
		}
		for (Component child : c.getComponents())
		{
			if (child instanceof Container && !(child.getClass().getSimpleName().equals("TileCard")))
			{
				dark((Container) child);
			}
		}
	}
}
