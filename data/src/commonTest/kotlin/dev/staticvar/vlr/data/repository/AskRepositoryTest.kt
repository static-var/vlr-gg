/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.remotesource.ask.AskResult
import dev.staticvar.vlr.remotesource.common.MatchStatus
import dev.staticvar.vlr.remotesource.match.EventDto
import dev.staticvar.vlr.remotesource.match.MatchDetailsDto
import dev.staticvar.vlr.remotesource.match.TeamDto
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AskRepositoryTest {
  @Test
  fun sendsOnlyValidQuestionsAndRejectsEmptyAnswers() = runTest {
    val questions = mutableListOf<String>()
    val repository = AskRepositoryImpl(
      source = { question ->
        questions += question
        AskResult.Answer(" ")
      },
      matchDetails = { error("Unexpected lookup") },
    )
    assertFailsWith<IllegalArgumentException> { repository.ask("  ") }
    assertFailsWith<IllegalArgumentException> { repository.ask("a".repeat(2001)) }
    val question = "a".repeat(2000)
    assertFailsWith<IllegalStateException> { repository.ask(" $question ") }
    assertEquals(listOf(question), questions)
  }

  @Test
  fun verifiesCitationsAndUsesTheMatchDetailsForBothTeams() = runTest {
    val requests = mutableListOf<String>()
    val text = "Paper Rex lost 1–2 to T1."
    val repository = AskRepositoryImpl(
      source = { query ->
        assertTrue(query.startsWith("Last result?\n"))
        assertTrue(query.length <= 2000)
        AskResult.Answer("$text\nMatch ID: 754739\nMatch ID: 754739\nMatch ID: 42\nMatch ID: 43\nMatch ID: 44")
      },
      matchDetails = { id ->
        requests += id
        when (id) {
          "42" -> Result.failure(IllegalStateException())
          "43" -> awaitCancellation()
          else -> Result.success(match)
        }
      },
    )

    val result = repository.ask("Last result?")
    assertEquals(listOf("754739", "42", "43"), requests)
    assertEquals(text, result.text)
    val card = result.matches.single()
    assertEquals("754739", card.id)
    assertEquals("Final", card.series)
    assertEquals("T1", card.team1.name)
    assertEquals(2, card.team1.score)
    assertEquals("rex.png", card.team2.img)
    assertEquals(1, card.team2.score)
  }

  @Test
  fun unrelatedMatchesAndInvalidIdsCannotCreateLinks() = runTest {
    val text = "Paper Rex played T10.\nT1 played LOUD.\nT1 beat Paper Rex 2–0.\nMatch ID: ../42"
    val requests = mutableListOf<String>()
    val repository = AskRepositoryImpl(
      source = { AskResult.Answer("$text\nMatch ID: 754739") },
      matchDetails = { id ->
        requests += id
        Result.success(match)
      },
    )

    val result = repository.ask("Who played?")
    assertEquals(listOf("754739"), requests)
    assertTrue(result.matches.isEmpty())
    assertEquals(text, result.text)
  }

  private val match = MatchDetailsDto(
    event = EventDto(
      id = "1",
      name = "Champions",
      series = "Champions",
      stage = "Final",
      status = MatchStatus.COMPLETED,
    ),
    teams = listOf(TeamDto(name = "T1", score = 2), TeamDto(name = "Paper Rex", img = "rex.png", score = 1)),
  )

  @Test
  fun exposesRateLimitsToTheCaller() = runTest {
    val repository = AskRepositoryImpl({ AskResult.RateLimited }, { error("Unexpected lookup") })
    assertFailsWith<AskRateLimitException> { repository.ask("Who won?") }
  }
}
