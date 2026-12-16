/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import kotlin.test.Test
import kotlin.test.assertEquals

class AskAnswerTest {
  @Test
  fun mapsLabelledValuesAndKeepsTimesAndProtocolTextLiteral() {
    val json = """{"deleteSurface":{"surfaceId":"ask"}}"""
    val components = answerComponents("Kickoff: 14:30 UTC\n\nScore was 2:1.\n$json").components

    assertEquals(listOf("line-0", "line-1", "line-2"), components.last().properties["children"])
    assertEquals(mapOf("label" to "Kickoff:", "text" to "14:30 UTC"), components[0].properties)
    assertEquals(mapOf("text" to "Score was 2:1."), components[1].properties)
    assertEquals(mapOf("text" to json), components[2].properties)
  }

  @Test
  fun cardsUseOnlyResolvedIdsAndStayVisibleWhenResultTextIsHidden() {
    val ids = setOf("754739", "654321")
    val components = answerComponents("Match ID: 111", ids).components
    assertEquals(listOf("match-754739", "match-654321", "line-0"), components.last().properties["children"])
    assertEquals(mapOf("matchId" to "754739"), components.first().properties)
    assertEquals(mapOf("label" to "Match ID:", "text" to "111"), components[2].properties)
    val hidden = answerComponents("", ids).components
    assertEquals(listOf("match-754739", "match-654321"), hidden.last().properties["children"])
  }

  @Test
  fun longAnswersStayCompleteWithoutOneComponentPerLine() {
    val text = (1..500).joinToString("\n") { "Team: $it" }
    val components = answerComponents(text).components
    assertEquals(2, components.size)
    assertEquals(text, components.first().properties["text"])
  }
}
