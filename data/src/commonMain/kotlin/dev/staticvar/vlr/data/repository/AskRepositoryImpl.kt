/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.data.mapper.toAskResponse
import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.domain.repository.AskRepository
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.remotesource.ask.AskDataSource
import dev.staticvar.vlr.remotesource.ask.AskResult

internal class AskRepositoryImpl(private val source: AskDataSource) : AskRepository {
  override suspend fun ask(query: String): AskResponse {
    val question = query.trim()
    require(question.length in 1..AskRepository.MaxQueryLength)
    return when (val result = source.ask(question)) {
      is AskResult.Answer -> result.toAskResponse()
      AskResult.RateLimited -> throw AskRateLimitException()
    }
  }
}
