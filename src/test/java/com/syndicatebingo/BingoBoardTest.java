package com.syndicatebingo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import com.google.gson.Gson;
import java.time.Instant;
import org.junit.Test;

public class BingoBoardTest
{
	// Shape of the real /api/board response (trimmed).
	private static final String JSON = "{\"slug\":\"december-2026\",\"name\":\"Test\","
		+ "\"start\":\"2026-11-29T18:00:00.000Z\",\"end\":\"2026-12-06T18:00:00.000Z\",\"tiles\":["
		+ "{\"id\":15,\"name\":\"Vorkath unique\",\"points\":5,\"needed\":1,\"items\":[\"Draconic visage\",\"Vorki\"],\"anyPet\":false,\"petExclude\":[]},"
		+ "{\"id\":23,\"name\":\"Nex unique\",\"points\":9,\"needed\":1,\"items\":[\"Torva full helm (damaged)\",\"Nihil horn\"],\"anyPet\":false,\"petExclude\":[]},"
		+ "{\"id\":26,\"name\":\"Any pet\",\"points\":8,\"needed\":1,\"items\":[],\"anyPet\":true,\"petExclude\":[\"Chompy chick\",\"TzRek-Jad\"]},"
		+ "{\"id\":12,\"name\":\"Armadyl unique\",\"points\":6,\"needed\":1,\"items\":[\"Pet kree'arra\"],\"anyPet\":false,\"petExclude\":[]}"
		+ "]}";

	private final BingoBoard board = new Gson().fromJson(JSON, BingoBoard.class);

	@Test
	public void parsesServerJson()
	{
		assertEquals(4, board.getTiles().size());
		assertEquals("december-2026", board.getSlug());
	}

	@Test
	public void matchesItemsIgnoringCaseAndSuffix()
	{
		assertEquals(15, board.matches("DRACONIC VISAGE", false).get(0).getId());
		assertEquals(23, board.matches("Torva full helm", false).get(0).getId());
		assertEquals(12, board.matches("Pet kree’arra", false).get(0).getId());
		assertTrue(board.matches("Abyssal whip", false).isEmpty());
	}

	@Test
	public void bossPetCountsTwiceExcludedPetDoesNot()
	{
		assertEquals(2, board.matches("Vorki", true).size());
		assertTrue(board.matches("Chompy chick", true).isEmpty());
		// A pet-named item seen as normal loot is not a pet drop.
		assertEquals(1, board.matches("Vorki", false).size());
	}

	@Test
	public void eventWindow()
	{
		assertFalse(board.isRunning(Instant.parse("2026-11-29T17:59:59Z")));
		assertTrue(board.isRunning(Instant.parse("2026-11-29T18:00:00Z")));
		assertFalse(board.isRunning(Instant.parse("2026-12-06T18:00:00Z")));
	}

	@Test
	public void connectedMessageDependsOnTime()
	{
		assertEquals("Connected to Test (4 tiles). Starts 29 Nov 18:00 UTC. The codeword appears on screen when it starts.",
			SyndicateBingoPlugin.connectedMessage(board, Instant.parse("2026-11-26T12:00:00Z")));
		assertTrue(SyndicateBingoPlugin.connectedMessage(board, Instant.parse("2026-11-30T12:00:00Z")).endsWith("The event is live."));
		assertTrue(SyndicateBingoPlugin.connectedMessage(board, Instant.parse("2026-12-07T12:00:00Z")).endsWith("has finished."));
		assertEquals("Connected. No bingo is scheduled right now.", SyndicateBingoPlugin.connectedMessage(null, Instant.now()));
	}

	@Test
	public void codewordComesFromServer()
	{
		BingoBoard live = new Gson().fromJson(JSON.replace("\"tiles\":[", "\"codeword\":\"Dragonfire\",\"tiles\":["), BingoBoard.class);
		assertEquals("Dragonfire", live.getCodeword());
		assertEquals(null, board.getCodeword());
	}

	@Test
	public void petMessages()
	{
		assertTrue(SyndicateBingoPlugin.isPetMessage("You have a funny feeling like you're being followed."));
		assertTrue(SyndicateBingoPlugin.isPetMessage("You feel something weird sneaking into your backpack."));
		assertFalse(SyndicateBingoPlugin.isPetMessage("You have a funny feeling like you would have been followed..."));
	}

	private static DropSender.Progress progress(String team, boolean done)
	{
		return new Gson().fromJson("{\"slug\":\"e\",\"team\":\"" + team + "\",\"done\":[" + (done ? "1" : "") + "],\"tiles\":[{\"id\":1,"
			+ "\"name\":\"Bones\",\"done\":" + done + ",\"drops\":[" + (done ? "{\"rsn\":\"Mate\"}" : "") + "]}]}", DropSender.Progress.class);
	}

	@Test
	public void teammatePopupsOnlyForNewTiles()
	{
		java.util.Set<Integer> none = java.util.Collections.emptySet();
		DropSender.Progress open = progress("Blue", false);
		DropSender.Progress done = progress("Blue", true);
		// A teammate finishes a tile while the player is online.
		assertEquals(1, SyndicateBingoPlugin.newTeamTiles(open, done, none).size());
		// First update after logging in, nothing new, own drop, and moving to another team.
		assertEquals(0, SyndicateBingoPlugin.newTeamTiles(null, done, none).size());
		assertEquals(0, SyndicateBingoPlugin.newTeamTiles(done, done, none).size());
		assertEquals(0, SyndicateBingoPlugin.newTeamTiles(open, done, java.util.Collections.singleton(1)).size());
		assertEquals(0, SyndicateBingoPlugin.newTeamTiles(progress("Red", false), done, none).size());
		// Put on a team after connecting.
		DropSender.Progress noTeam = new Gson().fromJson("{\"slug\":\"e\",\"team\":null,\"done\":[]}", DropSender.Progress.class);
		assertEquals(0, SyndicateBingoPlugin.newTeamTiles(noTeam, done, none).size());
	}
}
