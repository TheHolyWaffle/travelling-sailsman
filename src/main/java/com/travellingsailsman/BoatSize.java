package com.travellingsailsman;

/** Ordinals match the game's boat type varbit. */
enum BoatSize
{
	RAFT, SKIFF, SLOOP;

	static BoatSize of(int type)
	{
		return type < 0 || type >= values().length ? null : values()[type];
	}

	@Override
	public String toString()
	{
		return name().charAt(0) + name().substring(1).toLowerCase();
	}
}
