/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.sharedui.component.common

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SharedNetworkIconTest {
  @Test
  fun restrictedImageRequestsNeverFollowRedirects() = runTest {
    val engine = MockEngine { request ->
      assertEquals("owcdn.net", request.url.host)
      respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example/logo.png"))
    }
    HttpClient(engine, directImageConfig).use { client ->
      assertEquals(HttpStatusCode.Found, client.get("https://owcdn.net/img/logo.png").status)
    }
    assertEquals(1, engine.requestHistory.size)
  }

  @Test
  fun fallbackInitialsUseTeamNameWords() {
    assertEquals("TH", sharedNetworkIconFallbackText("Team Heretics"))
    assertEquals("KB", sharedNetworkIconFallbackText("KRÜ BLAZE"))
    assertEquals("T", sharedNetworkIconFallbackText("TBD"))
    assertEquals("?", sharedNetworkIconFallbackText(null))
  }
}
