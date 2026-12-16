/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.MatchStatus
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.domain.repository.AskResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskLayoutTest {
  private val create =
    """{"version":"v0.9","createSurface":{"surfaceId":"ask","catalogId":"urn:dev.staticvar.vlr:ask"}}"""

  private fun answer(components: String) = AskResponse(
    text = "Team Vitality played LOUD.",
    kind = "generative",
    data = mapOf(
      "r1" to AskCard.Team(AskRef("2059", "Team Vitality")),
      "r2" to AskCard.Team(AskRef("6961", "LOUD"), worldRank = 1),
      "r3" to AskCard.Match(demoMatch),
    ),
    messages = listOf(
      create,
      """{"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[$components]}}""",
    ),
  )

  @Test
  fun hidesResultsAndQuestionsButKeepsSafeCardsAndSpoilerAwareMatch() {
    val response = answer(
      """
      {"id":"root","component":"Answer","children":["pair","match","prose","next"]},
      {"id":"pair","component":"Pair","children":["vit","loud"]},
      {"id":"vit","component":"Team","ref":"r1"},
      {"id":"loud","component":"Team","ref":"r2"},
      {"id":"match","component":"MatchPreview","ref":"r3"},
      {"id":"prose","component":"Prose"},
      {"id":"next","component":"FollowUp","question":"How did LOUD win?"}
      """.trimIndent(),
    )

    val shown = assertNotNull(response.validatedLayout(false)).components.associateBy { it.id }
    assertEquals(listOf("pair", "match", "prose", "next"), shown.getValue("root").properties["children"])
    assertEquals(listOf("vit", "loud"), shown.getValue("pair").properties["children"])
    assertEquals("How did LOUD win?", shown.getValue("next").properties["question"])

    val hidden = assertNotNull(response.validatedLayout(true)).components.associateBy { it.id }
    assertEquals(listOf("vit", "match", "prose"), hidden.getValue("root").properties["children"])
    assertEquals(setOf("vit", "match", "prose", "root"), hidden.keys)
  }

  @Test
  fun safeAnswerCanStillHaveASpoilerInItsFollowUp() {
    val response = answer(
      """
      {"id":"root","component":"Answer","children":["event","prose","next"]},
      {"id":"event","component":"Event","ref":"r1"},
      {"id":"prose","component":"Prose"},
      {"id":"next","component":"FollowUp","question":"How did LOUD win the final?"}
      """.trimIndent(),
    ).copy(
      text = "Champions took place in October.",
      data = mapOf("r1" to AskCard.Event(AskRef("2766", "Champions"))),
    )

    assertFalse(response.hasResults)
    assertTrue(response.needsSpoilerControl)
    val hidden = assertNotNull(response.validatedLayout(hideSpoilers = true))
    assertEquals(listOf("event", "prose", "root"), hidden.components.map { it.id })
  }

  @Test
  fun dropsUntrustedPropertiesCyclesAndInvalidReferencesIndependently() {
    val response = answer(
      """
      {"id":"root","component":"Answer","children":["bad","loop","a","foreign","b","prose","again"]},
      {"id":"bad","component":"Player","ref":"r1"},
      {"id":"loop","component":"Pair","children":["loop","root"]},
      {"id":"a","component":"Team","ref":"r1","action":{"event":{"name":"arbitrary"}}},
      {"id":"foreign","component":"OpenUrl","url":"https://example.org"},
      {"id":"b","component":"MatchPreview","ref":"r404"},
      {"id":"prose","component":"Prose","text":"Unverified score"},
      {"id":"again","component":"Prose"}
      """.trimIndent(),
    ).copy(kind = "structured")

    val safe = assertNotNull(response.validatedLayout(false)).components.associateBy { it.id }
    assertEquals(setOf("a", "prose", "root"), safe.keys)
    assertEquals(mapOf("ref" to "r1"), safe.getValue("a").properties)
    assertEquals(emptyMap(), safe.getValue("prose").properties)
  }

  @Test
  fun fallsBackToTextForMalformedMessagesAndOtherCatalogs() {
    val response = answer(
      """
      {"id":"root","component":"Answer","children":["prose"]},
      {"id":"prose","component":"Prose"}
      """.trimIndent(),
    )
    val foreign = create.replace("urn:dev.staticvar.vlr:ask", "urn:foreign")
    assertNull(response.copy(messages = listOf(foreign, response.messages.last())).validatedLayout(false))
    assertNull(response.copy(messages = listOf(create, "{")).validatedLayout(false))
    assertNull(response.copy(kind = "text").validatedLayout(false))
  }
}

private val demoMatch = MatchPreview(
  id = "754736",
  event = "Valorant Champions 2026",
  series = "Playoffs · Upper Final",
  status = MatchStatus.COMPLETED,
  team1 = TeamPreview("2059", "Team Vitality", "", "https://owcdn.net/img/6466d79e1ed40.png", 1, false),
  team2 = TeamPreview("6961", "LOUD", "", "https://owcdn.net/img/62bbec8dc1b9f.png", 2, true),
  time = "2026-10-16T06:00:00Z",
  eventId = "2766",
)
