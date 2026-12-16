/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.remotesource.ask

import dev.staticvar.vlr.remotesource.common.ApiPaths
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

fun interface AskDataSource {
  suspend fun ask(query: String): AskResult
}

sealed interface AskResult {
  @Serializable
  data class Answer(
    @SerialName("answer") val text: String,
    val kind: String = "text",
    @SerialName("answer_contains_spoilers") val answerContainsSpoilers: Boolean = false,
    @SerialName("as_of") val asOf: String? = null,
    val data: JsonElement? = null,
    val messages: JsonElement? = null,
  ) : AskResult

  data object RateLimited : AskResult
}

private const val AskTimeoutMillis = 90_000L

internal class AskDataSourceImpl(private val client: HttpClient) : AskDataSource {
  override suspend fun ask(query: String): AskResult {
    val response = client.post(ApiPaths.ASK) {
      // Validation errors can echo the question. Keep error bodies out of exceptions.
      expectSuccess = false
      timeout {
        requestTimeoutMillis = AskTimeoutMillis
        socketTimeoutMillis = AskTimeoutMillis
      }
      contentType(ContentType.Application.Json)
      setBody(AskRequest(query))
    }
    if (response.status == HttpStatusCode.TooManyRequests) return AskResult.RateLimited
    check(response.status.isSuccess()) { "Ask failed with HTTP ${response.status.value}" }
    return response.body<AskResult.Answer>()
  }
}

@Serializable
private data class AskRequest(val query: String)
