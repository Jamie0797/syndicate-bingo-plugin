package com.syndicatebingo;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import lombok.Data;

/**
 * The tile list for one event, as served by the Syndicate Bingo site (/api/board).
 * Matching mirrors the site's engine (src/engine.js): case-insensitive, apostrophe
 * style ignored, underscores treated as spaces and a trailing "(...)" suffix ignored.
 */
@Data
class BingoBoard
{
	private String slug;
	private String name;
	private String start;
	private String end;
	/** Sent by the site only while the event is running; empty otherwise. */
	private String codeword;
	private List<Tile> tiles = new ArrayList<>();

	@Data
	static class Tile
	{
		private int id;
		/** Item id drawn for the tile; 0 = none. */
		private int icon;
		private String name;
		private int points;
		private int needed = 1;
		private List<String> items = new ArrayList<>();
		private boolean anyPet;
		private List<String> petExclude = new ArrayList<>();

		boolean matches(String itemName, boolean isPet)
		{
			String n = norm(itemName);
			if (anyPet)
			{
				return isPet && petExclude.stream().map(BingoBoard::norm).noneMatch(n::equals);
			}
			return items.stream().map(BingoBoard::norm).anyMatch(n::equals);
		}
	}

	static String norm(String s)
	{
		if (s == null)
		{
			return "";
		}
		return s.toLowerCase(Locale.ROOT)
			.replace('‘', '\'').replace('’', '\'').replace('`', '\'')
			.replace('_', ' ')
			.replaceAll("\\s*\\([^)]*\\)\\s*$", "")
			.replaceAll("\\s+", " ")
			.trim();
	}

	/**
	 * Tiles this item counts towards. A pet can count for its boss tile and the "Any pet" tile.
	 */
	List<Tile> matches(String itemName, boolean isPet)
	{
		if (tiles == null || itemName == null || itemName.isEmpty())
		{
			return Collections.emptyList();
		}
		List<Tile> out = new ArrayList<>();
		for (Tile t : tiles)
		{
			if (t.matches(itemName, isPet))
			{
				out.add(t);
			}
		}
		return out;
	}

	/**
	 * True while the event is running. Unparseable dates count as "not running".
	 */
	boolean isRunning(Instant now)
	{
		Instant s = startInstant();
		Instant e = endInstant();
		return s != null && e != null && !now.isBefore(s) && now.isBefore(e);
	}

	boolean hasEnded(Instant now)
	{
		Instant e = endInstant();
		return e != null && !now.isBefore(e);
	}

	Instant startInstant()
	{
		return parse(start);
	}

	Instant endInstant()
	{
		return parse(end);
	}

	private static Instant parse(String iso)
	{
		try
		{
			return iso == null ? null : Instant.parse(iso);
		}
		catch (DateTimeParseException e)
		{
			return null;
		}
	}
}
