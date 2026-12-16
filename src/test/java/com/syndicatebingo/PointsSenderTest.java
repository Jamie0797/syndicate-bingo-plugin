package com.syndicatebingo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PointsSenderTest
{
	private static final String BODY = "{\"item\":\"Abyssal whip\",\"qty\":1}";

	/** Must match the server's check: HMAC-SHA256 of "timestamp.body" (reference value from Node's crypto). */
	@Test
	public void signatureMatchesServer() throws Exception
	{
		assertEquals("939e0c984f465dd3aa6424172661765d57066c6858fec9667741b40fe7725ae7",
			PointsSender.sign("abc123", "1700000000000", BODY));
	}

	@Test
	public void signatureChangesWithKeyTimeAndBody() throws Exception
	{
		String base = PointsSender.sign("abc123", "1700000000000", BODY);
		assertNotEquals(base, PointsSender.sign("abc124", "1700000000000", BODY));
		assertNotEquals(base, PointsSender.sign("abc123", "1700000000001", BODY));
		assertNotEquals(base, PointsSender.sign("abc123", "1700000000000", BODY.replace("1", "2")));
	}

	@Test
	public void untradeablesWithSetPointsAreSent()
	{
		assertTrue(PointsSender.isFixedItem("Metamorphic dust"));
		assertTrue(PointsSender.isFixedItem("Tanzanite mutagen"));
		assertTrue(PointsSender.isFixedItem("Goblin champion scroll"));
		assertFalse(PointsSender.isFixedItem("Bones"));
		assertFalse(PointsSender.isFixedItem("Occult ornament kit"));
	}

	@Test
	public void unnamedPetReadsWellInChat()
	{
		assertEquals("Your pet", pet("").label());
		assertEquals("Ikkle hydra", pet("Ikkle hydra").label());
	}

	private static PointsSender.Drop pet(String name)
	{
		return new PointsSender.Drop(1L, "RetroJa7", -1, name, 1, 0, "", PointsSender.PET, null);
	}
}
