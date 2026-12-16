/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.domain.repository.AskRepository
import dev.staticvar.vlr.remotesource.ask.AskDataSource
import dev.staticvar.vlr.remotesource.ask.AskResult

internal class AskRepositoryImpl(private val source: AskDataSource) : AskRepository {
  override suspend fun ask(query: String): String {
    val question = query.trim()
    require(question.length in 1..AskRepository.MaxQueryLength)
    return when (val result = source.ask(question)) {
      is AskResult.Answer -> result.text.trim().also { check(it.isNotEmpty()) { "Empty Ask answer" } }
      AskResult.RateLimited -> throw AskRateLimitException()
    }
  }
}
