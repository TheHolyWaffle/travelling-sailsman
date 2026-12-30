package com.travellingsailsman;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class DevLauncher
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(TravellingSailsmanPlugin.class);
		RuneLite.main(args);
	}
}
