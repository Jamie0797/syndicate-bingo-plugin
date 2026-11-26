package com.syndicatebingo;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Renders the popup designs to build/popup-preview.png (run by hand, not a test). */
public class PopupPreview
{
	public static void main(String[] args) throws Exception
	{
		BufferedImage bones = sprite(new Color(0xE8, 0xE2, 0xCF));
		BufferedImage feather = sprite(new Color(0xF4, 0xF4, 0xF4));
		BingoPopupOverlay.Popup[] popups = {
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", "Bones", 1, bones, 0, 0, 1),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.PROGRESS, "Tile progress", "50 feathers", 2, feather, 23, 50, 2),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.TEAMMATE, "RedTester1 completed a tile", "Cowhide", 3, null, 0, 0, 1),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.COMPLETE, "Tile complete!", "Nex unique (Torva, Nihil horn, Zaryte vambraces...)", 23, null, 0, 0, 9),
			new BingoPopupOverlay.Popup(BingoPopupOverlay.Kind.TEST, "Test item matched", "Bones counts for the TEST tile", 0, bones, 0, 0, 0),
		};
		int pad = 16;
		BufferedImage out = new BufferedImage(BingoPopupOverlay.WIDTH * 2 + pad * 3, (BingoPopupOverlay.HEIGHT + pad) * popups.length + pad, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = out.createGraphics();
		g.setColor(new Color(0x4A, 0x5A, 0x3A)); // grass-ish game background
		g.fillRect(0, 0, out.getWidth(), out.getHeight());
		for (int i = 0; i < popups.length; i++)
		{
			for (int col = 0; col < 2; col++)
			{
				Graphics2D c = (Graphics2D) g.create(pad + col * (BingoPopupOverlay.WIDTH + pad), pad + i * (BingoPopupOverlay.HEIGHT + pad),
					BingoPopupOverlay.WIDTH + 4, BingoPopupOverlay.HEIGHT + 4);
				// left: settled; right: mid-shine
				BingoPopupOverlay.paint(c, popups[i], col == 0 ? 2500 : 700);
				c.dispose();
			}
		}
		g.dispose();
		File f = new File("build/popup-preview.png");
		ImageIO.write(out, "png", f);
		System.out.println(f.getAbsolutePath());
	}

	private static BufferedImage sprite(Color c)
	{
		BufferedImage img = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setColor(Color.BLACK);
		g.fillOval(7, 9, 22, 14);
		g.setColor(c);
		g.fillOval(8, 10, 20, 12);
		g.dispose();
		return img;
	}
}
