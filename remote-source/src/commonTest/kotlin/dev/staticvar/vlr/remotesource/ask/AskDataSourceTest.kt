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
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class AskDataSourceTest {
  @Test
  fun postsTheQuestionAsJsonAndReadsOnlyTheAnswer() = runTest {
    val client = client { request ->
      assertEquals(HttpMethod.Post, request.method)
      assertEquals("https://api.example/api/v1/ask/", request.url.toString())
      assertEquals("test-token", request.headers[HttpHeaders.Authorization])
      assertEquals("""{"query":"Who won?"}""", request.body.toByteArray().decodeToString())
      respond("""{"answer":"Team A","tools_used":[],"model":"debug"}""", headers = jsonHeaders())
    }
    client.use {
      assertEquals(AskResult.Answer("Team A"), AskDataSourceImpl(it).ask("Who won?"))
    }
  }

  @Test
  fun returnsRateLimitWithoutRepeatingTheQuestion() = runTest {
    var requests = 0
    val client = client {
      requests++
      respond("", HttpStatusCode.TooManyRequests)
    }
    client.use {
      assertEquals(AskResult.RateLimited, AskDataSourceImpl(it).ask("Who won?"))
      assertEquals(1, requests)
    }
  }

  @Test
  fun rejectsErrorResponsesWithoutExposingTheQuestion() = runTest {
    val client = client {
      respond("""{"detail":"private question"}""", HttpStatusCode.UnprocessableEntity, jsonHeaders())
    }
    client.use {
      val failure = assertFailsWith<IllegalStateException> { AskDataSourceImpl(it).ask("private question") }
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
