package com.travellingsailsman;

import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public enum DrinkPolicy
{
	SHORTCUT("Use as shortcuts"),
	LAST("Save for the end"),
	SKIP("Leave out");

	private final String label;

	@Override
	public String toString()
	{
		return label;
	}
}
