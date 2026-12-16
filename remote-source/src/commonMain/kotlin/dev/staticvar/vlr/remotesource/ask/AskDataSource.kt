/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.remotesource.ask

import dev.staticvar.vlr.remotesource.common.ApiPaths
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readTo
import kotlinx.io.Buffer
import kotlinx.io.readString
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
private const val MaxAskResponseBytes = 256L * 1024

internal class AskDataSourceImpl(private val client: HttpClient, private val json: Json) : AskDataSource {
  override suspend fun ask(query: String): AskResult {
    return client.preparePost(ApiPaths.ASK) {
      // Validation errors can echo the question. Keep error bodies out of exceptions.
      expectSuccess = false
      timeout {
        requestTimeoutMillis = AskTimeoutMillis
        socketTimeoutMillis = AskTimeoutMillis
      }
      contentType(ContentType.Application.Json)
      setBody(AskRequest(query))
    }.execute { response ->
      if (response.status == HttpStatusCode.TooManyRequests) return@execute AskResult.RateLimited
      check(response.status.isSuccess()) { "Ask failed with HTTP ${response.status.value}" }

      // Limit decoded bytes even when Content-Length is absent or describes compressed data.
      val body = Buffer()
      response.bodyAsChannel().readTo(body, limit = MaxAskResponseBytes + 1)
      check(body.size <= MaxAskResponseBytes) { "Ask response exceeds the size limit" }
      json.decodeFromString<AskResult.Answer>(body.readString())
    }
  }
}

@Serializable
private data class AskRequest(val query: String)
