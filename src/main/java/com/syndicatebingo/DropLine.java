package com.syndicatebingo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.Value;

/** The chat line for one drop: what it was, and the bingo and clan points it is worth. */
@Value
class DropLine
{
	String rsn;
	/** Item with its quantity, e.g. "12 x Mind rune". */
	String item;
	/** Points of the tiles this drop completed; 0 = none. */
	int bingoPoints;
	/** Set tiles it moved forward, e.g. "3/10 towards 10 bones"; may be empty. */
	List<String> progress;

	/** The whole line. clanPoints is what the points server awarded; 0 leaves that part out. */
	String text(int clanPoints)
	{
		List<String> worth = new ArrayList<>();
		if (bingoPoints > 0)
		{
			worth.add(count(bingoPoints, "bingo"));
		}
		if (clanPoints > 0)
		{
			worth.add(count(clanPoints, "clan"));
		}
		return rsn + " got " + item
			+ (worth.isEmpty() ? "" : " worth " + String.join(" and ", worth))
			+ (progress.isEmpty() ? "" : " (" + String.join(", ", progress) + ")")
			+ ".";
	}

	/** Whether there is anything to say before the points server answers. */
	boolean isBingo()
	{
		return bingoPoints > 0 || !progress.isEmpty();
	}

	static String item(String name, int quantity)
	{
		return quantity > 1 ? String.format(Locale.ENGLISH, "%,d x %s", quantity, name) : name;
	}

	private static String count(int n, String kind)
	{
		return String.format(Locale.ENGLISH, "%,d %s point%s", n, kind, n == 1 ? "" : "s");
	}
}
