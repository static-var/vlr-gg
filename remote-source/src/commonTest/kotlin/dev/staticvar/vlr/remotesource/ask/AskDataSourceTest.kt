/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.remotesource.ask

import dev.staticvar.vlr.remotesource.jsonHeaders
import dev.staticvar.vlr.remotesource.network.AcceptLanguageProvider
import dev.staticvar.vlr.remotesource.network.NetworkConfiguration
import dev.staticvar.vlr.remotesource.network.TestNetworkMonitor
import dev.staticvar.vlr.remotesource.network.configureHttpClient
import dev.staticvar.vlr.remotesource.testJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headers
import io.ktor.util.GZipEncoder
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AskDataSourceTest {
  @Test
  fun postsOnlyTheQuestionAndKeepsTheCardAndLayoutPayloads() = runTest {
    val cards = """{"r1":{"type":"team","team":{"name":"Team A","id":"2"}}}"""
    val messages = """[{"version":"v0.9","createSurface":{"surfaceId":"ask"}}]"""
    val client = client { request ->
      assertEquals(HttpMethod.Post, request.method)
      assertEquals("https://api.example/api/v1/ask/", request.url.toString())
      assertEquals("test-token", request.headers[HttpHeaders.Authorization])
      assertEquals("""{"query":"Who won?"}""", request.body.toByteArray().decodeToString())
      respond(
        """
          {"answer":"Team A","kind":"structured","answer_contains_spoilers":true,
           "as_of":"2026-10-16T11:00:00Z","data":$cards,"messages":$messages,"tools_used":[],"model":"debug"}
        """.trimIndent(),
        headers = jsonHeaders(),
      )
    }
    client.use {
      assertEquals(
        AskResult.Answer(
          text = "Team A",
          kind = "structured",
          answerContainsSpoilers = true,
          asOf = "2026-10-16T11:00:00Z",
          data = Json.parseToJsonElement(cards),
          messages = Json.parseToJsonElement(messages),
        ),
        AskDataSourceImpl(it, testJson()).ask("Who won?"),
      )
    }
  }

  @Test
  fun limitsDecodedBytesBeforeParsingCardsEvenForGzipResponses() = runTest {
    val payload = """{"answer":"ok","data":{"r1":"${"é".repeat(128 * 1024)}"}}"""
    val client = client {
      respond(
        GZipEncoder.encode(ByteReadChannel(payload.encodeToByteArray())),
        headers = headers {
          appendAll(jsonHeaders())
          append(HttpHeaders.ContentEncoding, "gzip")
        },
      )
    }
    client.use {
      val failure = assertFailsWith<IllegalStateException> { AskDataSourceImpl(it, testJson()).ask("Who won?") }
      assertEquals("Ask response exceeds the size limit", failure.message)
    }
  }

  @Test
  fun returnsRateLimitWithoutReadingTheBodyOrRepeatingTheQuestion() = runTest {
    var requests = 0
    val body = ByteChannel()
    val client = client {
      requests++
      respond(body, HttpStatusCode.TooManyRequests)
    }
    client.use {
      assertEquals(AskResult.RateLimited, AskDataSourceImpl(it, testJson()).ask("Who won?"))
      assertTrue(body.isClosedForRead)
      assertEquals(1, requests)
    }
  }

  @Test
  fun rejectsErrorResponsesWithoutExposingTheQuestion() = runTest {
    val client = client {
      respond("""{"detail":"private question"}""", HttpStatusCode.UnprocessableEntity, jsonHeaders())
    }
    client.use {
      val failure = assertFailsWith<IllegalStateException> { AskDataSourceImpl(it, testJson()).ask("private question") }
      assertFalse(failure.toString().contains("private question"))
    }
  }

  private fun client(handler: MockRequestHandler) = HttpClient(MockEngine) {
    configureHttpClient(
      testJson(),
      NetworkConfiguration(host = "api.example", defaultHeaders = mapOf(HttpHeaders.Authorization to "test-token")),
      object : AcceptLanguageProvider {
        override fun preferredLanguageTags(): List<String> = listOf("en-US")
      },
      TestNetworkMonitor(),
    )
    engine { addHandler(handler) }
  }
}
