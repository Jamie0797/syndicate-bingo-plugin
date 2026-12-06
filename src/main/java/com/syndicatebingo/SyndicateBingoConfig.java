package com.syndicatebingo;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;

@ConfigGroup(SyndicateBingoConfig.GROUP)
public interface SyndicateBingoConfig extends Config
{
	String GROUP = "syndicatebingo";

	@ConfigItem(
		keyName = "connect",
		name = "Connect to Syndicate Bingo",
		description = "Turn on to take part: gets the bingo tiles and the event codeword from the Syndicate Bingo site",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers",
		position = 1
	)
	default boolean connect()
	{
		return false;
	}

	@ConfigItem(
		keyName = "showOverlay",
		name = "Show codeword overlay",
		description = "During the event, show the codeword, your name and the UTC date and time on screen so every screenshot carries them",
		position = 2
	)
	default boolean showOverlay()
	{
		return true;
	}

	@ConfigItem(
		keyName = "screenshots",
		name = "Screenshot tile drops",
		description = "Take a screenshot automatically when you get a drop that counts for a tile",
		position = 3
	)
	default boolean screenshots()
	{
		return true;
	}

	@ConfigItem(
		keyName = "popups",
		name = "Popups",
		description = "Show a popup (like the collection log one) when a drop completes or progresses a tile",
		position = 4
	)
	default boolean popups()
	{
		return true;
	}

	@ConfigItem(
		keyName = "chatLines",
		name = "Chat messages for drops",
		description = "Also post a chat line for each tile drop and when it is saved on the bingo site",
		position = 5
	)
	default boolean chatLines()
	{
		return false;
	}

	@ConfigSection(
		name = "Drop points",
		description = "Clan drop points: your own drops earn points on the clan leaderboard",
		position = 6
	)
	String pointsSection = "points";

	@ConfigItem(
		keyName = "points",
		name = "Track drop points",
		description = "Send your own valuable drops to the clan points server, which awards your points."
			+ " Each account is linked once with a code from the clan Discord",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers",
		position = 7,
		section = pointsSection
	)
	default boolean points()
	{
		return false;
	}

	@ConfigItem(
		keyName = "pointsCode",
		name = "Link code",
		description = "Paste the one-time code from the clan Discord while logged in, to link this account."
			+ " It clears itself once linked",
		position = 8,
		section = pointsSection
	)
	default String pointsCode()
	{
		return "";
	}

	@ConfigSection(
		name = "Advanced",
		description = "Settings most players never need",
		position = 10,
		closedByDefault = true
	)
	String advancedSection = "advanced";

	@ConfigItem(
		keyName = "codeword",
		name = "Codeword override",
		description = "Only needed if you are not connected. Normally the codeword appears by itself when the event starts",
		position = 11,
		section = advancedSection
	)
	default String codeword()
	{
		return "";
	}

	@ConfigItem(
		keyName = "onlyDuringEvent",
		name = "Only during the event",
		description = "Only flag drops between the event's start and end. Turn off to test outside the event",
		position = 12,
		section = advancedSection
	)
	default boolean onlyDuringEvent()
	{
		return true;
	}

	@ConfigItem(
		keyName = "testItem",
		name = "Test item",
		description = "Treat this item (for example Bones) as if it counted for a tile, to test the chat line and screenshot."
			+ " Works without connecting and outside the event. Leave empty normally",
		position = 13,
		section = advancedSection
	)
	default String testItem()
	{
		return "";
	}

	@ConfigItem(
		keyName = "practiceBoard",
		name = "Practice board",
		description = "Use the practice bingo (everyday items such as Bones and Feathers) instead of the real one. For testing only",
		position = 14,
		section = advancedSection
	)
	default boolean practiceBoard()
	{
		return false;
	}

	/**
	 * Random secret made on first connect. The site links your RSN to it, so only
	 * this install can send drops for your name. Never shown.
	 */
	@ConfigItem(
		keyName = "installKey",
		name = "",
		description = "",
		hidden = true,
		secret = true
	)
	default String installKey()
	{
		return "";
	}
}
