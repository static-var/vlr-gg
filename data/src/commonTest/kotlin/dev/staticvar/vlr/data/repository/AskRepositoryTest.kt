/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.remotesource.ask.AskResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskRepositoryTest {
  @Test
  fun sendsOnlyValidQuestionsAndRejectsEmptyAnswers() = runTest {
    val questions = mutableListOf<String>()
    val repository = AskRepositoryImpl { question ->
      questions += question
      AskResult.Answer(" ")
    }
    assertFailsWith<IllegalArgumentException> { repository.ask("  ") }
    assertFailsWith<IllegalArgumentException> { repository.ask("a".repeat(2001)) }
    val question = "a".repeat(2000)
    assertFailsWith<IllegalStateException> { repository.ask(" $question ") }
    assertEquals(listOf(question), questions)
  }

  @Test
  fun decodesValidCardsIndependentlyAndNeverTurnsAnswerTextIntoLinks() = runTest {
    val text = "T1 beat Paper Rex 2–1.\nMatch ID: 42"
    val cards = """
      {
        "r1":{"type":"unknown"},
        "r2":{"type":"team","team":{"name":"T1","id":"../42"}},
        "r3":{"type":"player","player":{"id":"123"}},
        "r4":{"type":"match","id":"754739","event":{"name":"Champions"},"series":"Final",
          "date":"2026-10-17","status":"completed","team1":{"name":"T1","score":2},
          "team2":{"name":"Paper Rex","img":"https://owcdn.net/img/rex.png","score":1}},
        "r5":{"type":"player","player":{"name":"something","id":"ply_1","img":"file:///private"},
          "team":{"name":"Paper Rex","id":"../team"}},
        "r6":{"type":"comparison","groups":[]}
      }
    """.trimIndent()
    val messages = """
      [
        {"version":"v0.9","createSurface":{"surfaceId":"ask","catalogId":"urn:dev.staticvar.vlr:ask"}},
        {"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[
          {"id":"root","component":"Answer","children":["a","b","prose"]},
          {"component":"Player","ref":"r5"},
          {"component":"MatchPreview","ref":"r4","id":"a"},
          {"id":"prose","component":"Prose"}
        ]}}
      ]
    """.trimIndent()
    val questions = mutableListOf<String>()
    val repository = AskRepositoryImpl { query ->
      questions += query
      AskResult.Answer(
        text = text,
        kind = "generative",
        answerContainsSpoilers = true,
        data = Json.parseToJsonElement(cards),
        messages = Json.parseToJsonElement(messages),
      )
    }

    val result = repository.ask("  Last result? ")
    assertEquals(listOf("Last result?"), questions)
    assertEquals(text, result.text)
    assertTrue(result.answerContainsSpoilers)
    assertEquals(setOf("r4", "r5"), result.data.keys)
    val match = assertIs<AskCard.Match>(result.data["r4"])
    assertTrue(match.spoiler)
    assertEquals("2026-10-17", match.date)
    assertNull(match.preview.time)
    assertEquals("754739", match.preview.id)
    assertEquals("Final", match.preview.series)
    assertEquals("T1", match.preview.team1.name)
    assertEquals(2, match.preview.team1.score)
    assertEquals("https://owcdn.net/img/rex.png", match.preview.team2.img)
    assertEquals(1, match.preview.team2.score)
    val player = assertIs<AskCard.Player>(result.data["r5"])
    assertEquals("ply_1", player.player.id)
    assertNull(player.player.img)
    assertNull(player.team?.id)
    assertEquals(2, result.messages.size)
    assertTrue(result.messages.last().contains("MatchPreview"))
    assertFalse(result.messages.last().contains("Player"))
  }

  @Test
  fun textResponsesDoNotInterpretCitationsOrUiMessages() = runTest {
    val text = "Match ID: 123"
    val repository = AskRepositoryImpl {
      AskResult.Answer(
        text = text,
        answerContainsSpoilers = true,
        messages = Json.parseToJsonElement("[{},{}]"),
        data = Json.parseToJsonElement("""{"r1":{"type":"team","team":{"id":"1","name":"T1"}}}"""),
      )
    }
    val response = repository.ask("Who won?")
    assertEquals(text, response.text)
    assertTrue(response.answerContainsSpoilers)
    assertTrue(response.data.isEmpty())
    assertTrue(response.messages.isEmpty())
  }

  @Test
  fun exposesRateLimitsToTheCaller() = runTest {
    val repository = AskRepositoryImpl { AskResult.RateLimited }
    assertFailsWith<AskRateLimitException> { repository.ask("Who won?") }
  }
}
