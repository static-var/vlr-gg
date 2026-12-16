/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.data.mapper.decodeAskResponse
import dev.staticvar.vlr.data.readFixture
import dev.staticvar.vlr.domain.model.AskCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AskWireTest {
  @Test
  fun structuredResponseRetainsMatchAndEntityLinks() {
    val result = decodeAskResponse(readFixture("ask_structured.json"))
    assertEquals("structured", result.kind)
    assertEquals(2, result.messages.size)
    val match = assertIs<AskCard.Match>(result.data["r1"])
    assertEquals("2026-10-16T06:00:00Z", match.preview.time)
    assertEquals(13, match.maps.single().left)
    assertEquals(1, assertIs<AskCard.Team>(result.data["r2"]).regionRank)
    assertEquals("2059", assertIs<AskCard.Player>(result.data["r3"]).team?.id)
    assertEquals("2766", assertIs<AskCard.Event>(result.data["r4"]).event.id)
    assertEquals("33902", assertIs<AskCard.Roster>(result.data["r5"]).players.single().id)
  }

  @Test
  fun generativeResponsePreservesMetricScopeAndScores() {
    val result = decodeAskResponse(readFixture("ask_generative.json"))
    assertEquals("generative", result.kind)
    assertTrue(result.answerContainsSpoilers)
    assertEquals(1523.2, assertIs<AskCard.Rankings>(result.data["r1"]).rows.single().rating)
    assertEquals(-2, assertIs<AskCard.Standings>(result.data["r2"]).rows.single().mapDiff)
    val history = assertIs<AskCard.HeadToHead>(result.data["r3"])
    assertEquals(0.32, history.probability)
    assertEquals(2, history.matches.single().preview.team2.score)
    assertEquals(2, assertIs<AskCard.PlayerStats>(result.data["r4"]).rows.single().firstKills)
    val comparison = assertIs<AskCard.Comparison>(result.data["r5"])
    assertEquals("Summit", comparison.groups.single().name)
    assertEquals(26.0, comparison.groups.single().metrics.single().right)
    assertTrue(result.data.values.all { it.spoiler })
  }
}
