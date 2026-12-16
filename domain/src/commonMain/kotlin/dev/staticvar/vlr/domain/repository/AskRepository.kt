/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.domain.repository

import dev.staticvar.vlr.domain.model.MatchPreview

data class AskResponse(val text: String, val matches: List<MatchPreview> = emptyList())

fun interface AskRepository {
  suspend fun ask(query: String): AskResponse

  companion object {
    const val MaxQueryLength = 2000
  }
}

class AskRateLimitException : Exception("Ask rate limit reached")
