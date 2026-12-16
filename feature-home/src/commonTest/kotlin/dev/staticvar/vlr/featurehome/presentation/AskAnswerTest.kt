/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import dev.staticvar.vlr.domain.repository.AskResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AskAnswerTest {
  @Test
  fun mapsLabelledValuesAndKeepsTimesAndProtocolTextLiteral() {
    val json = """{"deleteSurface":{"surfaceId":"ask"}}"""
    val lines = answerLines("Kickoff: 14:30 UTC\n\nScore was 2:1.\n$json")
    assertEquals(listOf("Kickoff:" to "14:30 UTC", null to "Score was 2:1.", null to json), lines)
  }

  @Test
  fun keepsEventAndStageNamesInResultLines() {
    val kickoff = "FNATIC 2–0 Team Liquid · VCT 2026: EMEA Kickoff · Jan 30, 2026"
    val final = "LOUD 2–1 VIT · Champions · Playoffs: Upper Final"
    assertEquals(listOf(null to kickoff, null to final), answerLines("$kickoff\n$final"))
  }

  @Test
  fun textOnlySpoilersAreProtectedAndCitationsStayLiteral() {
    val response = AskResponse("Match ID: 123", answerContainsSpoilers = true)
    assertTrue(response.hasResults)
    assertFalse(response.copy(answerContainsSpoilers = false).hasResults)
    assertEquals(emptyMap(), response.data)
    assertEquals(listOf("Match ID:" to "123"), answerLines(response.text))
  }

  @Test
  fun longAnswersStayCompleteWithoutOneComponentPerLine() {
    val text = (1..500).joinToString("\n") { "Team: $it" }
    assertEquals(listOf(null to text), answerLines(text))
  }
}
