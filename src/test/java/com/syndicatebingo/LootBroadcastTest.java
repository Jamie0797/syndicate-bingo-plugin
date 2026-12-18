package com.syndicatebingo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LootBroadcastTest
{
	private static SyndicateBingoPlugin.BroadcastLoot loot(String msg)
	{
		return SyndicateBingoPlugin.lootFromBroadcast(msg, "Retro Ja7");
	}

	@Test
	public void raidLoot()
	{
		SyndicateBingoPlugin.BroadcastLoot l = loot("Retro Ja7 received special loot from a raid: Horn of Bran (204,404,763 coins).");
		assertEquals("Horn of Bran", l.item);
		assertEquals(1, l.quantity);
	}

	@Test
	public void itemNameWithBrackets()
	{
		assertEquals("Zorya's tome (uncharged)",
			loot("Retro Ja7 received special loot from a raid: Zorya's tome (uncharged) (19,260,214 coins).").item);
	}

	@Test
	public void dropAndClueItem()
	{
		assertEquals("Bludgeon spine", loot("Retro Ja7 received a drop: Bludgeon spine (1,010,200 coins).").item);
		assertEquals("Fremennik kilt", loot("Retro Ja7 received a clue item: Fremennik kilt (1,807,234 coins).").item);
	}

	@Test
	public void stack()
	{
		SyndicateBingoPlugin.BroadcastLoot l = loot("Retro Ja7 received a drop: 1,500 x Onyx bolts (e) (14,000,000 coins).");
		assertEquals("Onyx bolts (e)", l.item);
		assertEquals(1500, l.quantity);
	}

	@Test
	public void noValue()
	{
		assertEquals("Rondache", loot("Retro Ja7 received special loot from a raid: Rondache.").item);
	}

	@Test
	public void nonBreakingSpaceInName()
	{
		assertEquals("Rondache", loot("Retro Ja7 received special loot from a raid: Rondache (11,279,932 coins).").item);
	}

	@Test
	public void otherPlayersAndOtherMessagesAreIgnored()
	{
		assertNull(loot("BillyLife received special loot from a raid: Rondache (10,447,545 coins)."));
		assertNull(loot("Retro Ja7 has reached combat level 121."));
		assertNull(loot("Retro Ja7 has a funny feeling like he's being followed: Pet smoke devil at 1,000 KC."));
	}
}
