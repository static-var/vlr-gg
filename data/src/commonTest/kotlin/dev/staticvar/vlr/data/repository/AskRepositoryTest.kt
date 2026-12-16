/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.remotesource.ask.AskResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
  fun exposesRateLimitsToTheCaller() = runTest {
    val repository = AskRepositoryImpl { AskResult.RateLimited }
    assertFailsWith<AskRateLimitException> { repository.ask("Who won?") }
  }
}
