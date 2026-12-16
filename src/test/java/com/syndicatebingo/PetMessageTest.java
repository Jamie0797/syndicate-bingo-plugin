package com.syndicatebingo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PetMessageTest
{
	private static String pet(String msg)
	{
		return SyndicateBingoPlugin.petFromBroadcast(msg, "Retro Ja7");
	}

	@Test
	public void broadcastNamesThePet()
	{
		assertEquals("Ikkle hydra", pet("Retro Ja7 has a funny feeling like he's being followed: Ikkle hydra at 500 kills."));
		assertEquals("Pet smoke devil", pet("Retro\u00a0Ja7 has a funny feeling like she's being followed: Pet smoke devil at 1,204 kills."));
		assertEquals("Abyssal protector", pet("Retro Ja7 feels something weird sneaking into his backpack: Abyssal protector at 543 rift searches."));
		assertEquals("Vet'ion jr", pet("Retro Ja7 has a funny feeling like he's being followed: Vet'ion jr. at 90 kills.").replace(".", ""));
		// The count can be missing once the game's value tags are removed.
		assertEquals("Baby mole", pet("Retro Ja7 has a funny feeling like they're being followed: Baby mole at  kills."));
	}

	@Test
	public void ignoresOtherPlayersAndOtherMessages()
	{
		assertNull(pet("Someone has a funny feeling like he's being followed: Ikkle hydra at 500 kills."));
		assertNull(pet("Retro Ja7 has a funny feeling like he would have been followed: Ikkle hydra at 500 kills."));
		assertNull(pet("Retro Ja7 received a drop: Abyssal whip (1,500,000 coins)."));
	}

	@Test
	public void samePetHoweverItIsWritten()
	{
		assertTrue(SyndicateBingoPlugin.samePet("Pet smoke devil", "Smoke devil"));
		assertTrue(SyndicateBingoPlugin.samePet("Lil' zik", "Lil zik"));
		assertFalse(SyndicateBingoPlugin.samePet("Ikkle hydra", "Hydra leather"));
	}
}
