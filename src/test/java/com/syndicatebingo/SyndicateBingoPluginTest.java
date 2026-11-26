package com.syndicatebingo;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class SyndicateBingoPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(SyndicateBingoPlugin.class);
		RuneLite.main(args);
	}
}
