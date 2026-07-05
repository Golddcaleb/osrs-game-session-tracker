/*
 * Copyright (c) 2026, Golddcaleb
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES ARE DISCLAIMED. IN NO EVENT SHALL THE
 * COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, ETC.
 */
package com.osgst;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.util.Map;
import java.util.regex.Matcher;
import org.junit.Test;

public class OsgsParsingTest
{
	private final Map<String, String> tracked = OsgsPlugin.buildTrackedBosses("Barrows, thermonuclear smoke devil");

	@Test
	public void killCountPatternParsesPresetBosses()
	{
		assertKill("Your Kree'arra kill count is: 47.", "Kree'arra", 47);
		assertKill("Your Vet'ion kill count is: 12.", "Vet'ion", 12);
		assertKill("Your Corporeal Beast kill count is: 3.", "Corporeal Beast", 3);
		assertKill("Your TzTok-Jad kill count is: 1.", "TzTok-Jad", 1);
		assertKill("Your General Graardor kill count is: 500.", "General Graardor", 500);
	}

	@Test
	public void killCountPatternIgnoresUnrelatedMessages()
	{
		assertTrue("no kill line should not match",
			!OsgsPlugin.KILL_COUNT_PATTERN.matcher("Welcome to RuneScape.").find());
	}

	@Test
	public void normalizeBossIsCaseInsensitiveAndScoped()
	{
		assertEquals("Kree'arra", OsgsPlugin.normalizeBoss(tracked, "kree'arra"));
		assertEquals("Zulrah", OsgsPlugin.normalizeBoss(tracked, "ZULRAH"));
		// The "Custom" placeholder from the preset list is never a real match.
		assertNull(OsgsPlugin.normalizeBoss(tracked, "Custom"));
		// Untracked NPCs (skilling, random drops) are ignored.
		assertNull(OsgsPlugin.normalizeBoss(tracked, "Goblin"));
	}

	@Test
	public void customBossesAreTracked()
	{
		assertEquals("Barrows", OsgsPlugin.normalizeBoss(tracked, "barrows"));
		assertEquals("thermonuclear smoke devil",
			OsgsPlugin.normalizeBoss(tracked, "Thermonuclear Smoke Devil"));
	}

	private void assertKill(String message, String expectedBoss, int expectedKc)
	{
		final Matcher m = OsgsPlugin.KILL_COUNT_PATTERN.matcher(message);
		assertTrue("expected a match for: " + message, m.find());
		assertEquals(expectedBoss, m.group(1));
		assertEquals(expectedKc, Integer.parseInt(m.group(2)));
		assertEquals(expectedBoss, OsgsPlugin.normalizeBoss(tracked, m.group(1)));
	}
}
