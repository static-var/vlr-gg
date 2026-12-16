/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.domain.repository

fun interface AskRepository {
  suspend fun ask(query: String): String

  companion object {
    const val MaxQueryLength = 2000
  }
}

class AskRateLimitException : Exception("Ask rate limit reached")
