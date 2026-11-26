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
		keyName = "syncBoard",
		name = "Download bingo board",
		description = "Download the current Syndicate bingo tile list so drops that count can be flagged",
		warning = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers",
		position = 1
	)
	default boolean syncBoard()
	{
		return false;
	}

	@ConfigItem(
		keyName = "codeword",
		name = "Event codeword",
		description = "The codeword announced for the event. It is shown on screen so it appears in every screenshot",
		position = 2
	)
	default String codeword()
	{
		return "";
	}

	@ConfigItem(
		keyName = "showOverlay",
		name = "Show codeword overlay",
		description = "Show the codeword, your name and the UTC date and time on screen",
		position = 3
	)
	default boolean showOverlay()
	{
		return true;
	}

	@ConfigItem(
		keyName = "screenshots",
		name = "Screenshot tile drops",
		description = "Take a screenshot automatically when you get a drop that counts for a tile",
		position = 4
	)
	default boolean screenshots()
	{
		return true;
	}

	@ConfigItem(
		keyName = "onlyDuringEvent",
		name = "Only during the event",
		description = "Only flag drops between the event's start and end. Turn off to test outside the event",
		position = 5
	)
	default boolean onlyDuringEvent()
	{
		return true;
	}

	@ConfigSection(
		name = "Testing",
		description = "Try the plugin with an everyday item instead of waiting for a real tile drop",
		position = 10,
		closedByDefault = true
	)
	String testingSection = "testing";

	@ConfigItem(
		keyName = "testItem",
		name = "Test item",
		description = "Treat this item (for example Bones) as if it counted for a tile, to test the chat line and screenshot."
			+ " Works without the board download and outside the event. Leave empty normally",
		position = 11,
		section = testingSection
	)
	default String testItem()
	{
		return "";
	}
}
