package com.syndicatebingo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class DropLineTest
{
	@Test
	public void oneLineForBingoAndClanPoints()
	{
		DropLine tile = new DropLine("RetroJa7", "Cowhide", 6, Collections.emptyList());
		assertEquals("RetroJa7 got Cowhide worth 6 bingo points.", tile.text(0));
		assertEquals("RetroJa7 got Cowhide worth 6 bingo points and 1,310 clan points.", tile.text(1310));

		DropLine set = new DropLine("RetroJa7", DropLine.item("Feather", 12), 0, List.of("23/50 towards 50 feathers"));
		assertEquals("RetroJa7 got 12 x Feather (23/50 towards 50 feathers).", set.text(0));
		assertEquals("RetroJa7 got 12 x Feather worth 1 clan point (23/50 towards 50 feathers).", set.text(1));

		DropLine plain = new DropLine("RetroJa7", "Abyssal whip", 0, Collections.emptyList());
		assertFalse(plain.isBingo());
		assertEquals("RetroJa7 got Abyssal whip worth 2 clan points.", plain.text(2));
	}
}
