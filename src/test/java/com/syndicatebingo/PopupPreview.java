package com.syndicatebingo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * Renders popup designs (run by hand, not a test):
 *  build/popup-preview.png - every popup kind, settled and mid-shine
 *  build/popup-guide.png   - two popups on a transparent background, for the install guide
 * Uses real item sprites from build/icons/ when present.
 */
public class PopupPreview
{
	public static void main(String[] args) throws Exception
	{
		BingoPopupOverlay.Popup[] popups = {
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", "CoX purple", 27, icon(20997), 0, 0, 10),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.PROGRESS, "Tile progress", "5 Barrows pieces", 5, icon(4716), 3, 5, 5),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.TEAMMATE, "Teammate1 completed a tile", "Vorkath unique", 15, icon(11286), 0, 0, 5),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", "Glacial temotli", 1, icon(29889), 0, 0, 3),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.TEST, "Test item matched", "Bones counts for the TEST tile", 0, icon(526), 0, 0, 0),
		};
		int pad = 24;
		int w = BingoPopupOverlay.WIDTH, h = BingoPopupOverlay.HEIGHT;

		BufferedImage out = new BufferedImage(w * 2 + pad * 3, (h + pad) * popups.length + pad, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(new Color(0x4A, 0x5A, 0x3A));
		g.fillRect(0, 0, out.getWidth(), out.getHeight());
		for (int i = 0; i < popups.length; i++)
		{
			for (int col = 0; col < 2; col++)
			{
				Graphics2D c = (Graphics2D) g.create();
				c.translate(pad + col * (w + pad), pad + i * (h + pad));
				BingoPopupOverlay.paint(c, popups[i], col == 0 ? 2500 : 700);
				c.dispose();
			}
		}
		g.dispose();
		ImageIO.write(out, "png", new File("build/popup-preview.png"));

		// Guide image: two popups, transparent, 2x scale for sharpness.
		int scale = 2;
		BufferedImage guide = new BufferedImage((w + 16) * scale, (h * 2 + 40) * scale, BufferedImage.TYPE_INT_ARGB);
		Graphics2D gg = guide.createGraphics();
		gg.scale(scale, scale);
		Graphics2D a = (Graphics2D) gg.create();
		a.translate(8, 8);
		BingoPopupOverlay.paint(a, popups[0], 2500);
		a.dispose();
		Graphics2D b = (Graphics2D) gg.create();
		b.translate(8, h + 28);
		BingoPopupOverlay.paint(b, popups[1], 2500);
		b.dispose();
		gg.dispose();
		ImageIO.write(guide, "png", new File("build/popup-guide.png"));
		System.out.println(new File("build/popup-guide.png").getAbsolutePath());
	}

	private static BufferedImage icon(int id)
	{
		try
		{
			File f = new File("build/icons/" + id + ".png");
			if (f.exists())
			{
				return ImageIO.read(f);
			}
		}
		catch (Exception ignored)
		{
			// fall through to a placeholder
		}
		BufferedImage img = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setColor(new Color(0xE8, 0xE2, 0xCF));
		g.fillOval(8, 10, 20, 12);
		g.dispose();
		return img;
	}
}
