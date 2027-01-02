package com.travellingsailsman;

import lombok.Value;

/** The cheapest thing to build that lets a boat into dangerous water. */
@Value
class Upgrade
{
	/** With an article, like "an adamant keel or better". */
	String name;
	int sailing;
	int construction;
	/** What else there is to know, or empty. */
	String note;

	String how()
	{
		return "Build it with Sailing " + sailing + " and Construction " + construction + note;
	}
}
