/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.staticvar.designsystem.prism.PrismTheme
import dev.staticvar.vlr.data.mapper.decodeAskResponse
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.model.AskStatLine
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import dev.staticvar.vlr.sharedui.spoilers.SpoilerMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AskSurfaceTest {
  @Test
  fun spoilerModeKeepsTheEventButHidesAQuestionNamingTheWinner() = runComposeUiTest {
    val response = AskResponse(
      kind = "structured",
      text = "The final was in October.",
      answerContainsSpoilers = false,
      data = mapOf("r1" to AskCard.Event(AskRef("2766", "Champions"))),
      messages = listOf(
        """{"version":"v0.9","createSurface":{"surfaceId":"ask","catalogId":"urn:dev.staticvar.vlr:ask"}}""",
        """
        {"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[
          {"id":"root","component":"Answer","children":["event","prose","next"]},
          {"id":"event","component":"Event","ref":"r1"},
          {"id":"prose","component":"Prose"},
          {"id":"next","component":"FollowUp","question":"How did LOUD win?"}
        ]}}
        """.trimIndent(),
      ),
    )
    assertFalse(response.hasResults)
    assertTrue(response.needsSpoilerControl)
    val hidden = mutableStateOf(false)
    setContent {
      PrismTheme {
        CompositionLocalProvider(LocalSpoilerMode provides SpoilerMode(hidden.value) {}) {
          AskAnswer(response, {}, {})
        }
      }
    }

    onNodeWithText("How did LOUD win?").assertExists()
    hidden.value = true
    waitForIdle()
    onNodeWithText("Champions").assertExists()
    onNodeWithText(response.text).assertExists()
    onNodeWithText("How did LOUD win?").assertDoesNotExist()
  }

  @Test
  fun individualStatsLinkToThePlayerAndTheirTeamForThatMatch() = runComposeUiTest {
    val response = decodeAskResponse(
      """
        {"answer":"Sayonara had 10 kills.","kind":"structured","data":{
          "r1":{"type":"player_stats","scope":"Upper Final","match_id":"754736",
            "player":{"id":"33902","name":"Sayonara"},"team":{"id":"2059","name":"Team Vitality"},
            "rows":[{"map":"Summit","agent":"Fade","kills":10}]}
        }}
      """.trimIndent(),
    )
    val stats = response.data.getValue("r1") as AskCard.PlayerStats
    var destination: AskDestination? = null
    setContent {
      PrismTheme {
        AskPlayerStatsCard(stats, { destination = it })
      }
    }

    onNodeWithText("Team Vitality").performSemanticsAction(SemanticsActions.OnClick)
    assertEquals(AskDestination.Team("2059"), destination)
    onNodeWithText("Sayonara").performSemanticsAction(SemanticsActions.OnClick)
    assertEquals(AskDestination.Player("33902"), destination)
  }

  @Test
  fun scoreboardDistinguishesTheSamePlayerAcrossMaps() = runComposeUiTest {
    val player = AskRef("2114", "Kinguyen")
    val stats = AskCard.PlayerStats(
      scope = "Upper Final",
      rows = listOf(
        AskStatLine(player = player, map = "Lotus", kills = 29),
        AskStatLine(player = player, map = "Haven", kills = 15),
      ),
    )
    setContent {
      PrismTheme {
        AskPlayerStatsCard(stats, {})
      }
    }

    onNodeWithContentDescription("Kinguyen, Map, Lotus").assertExists()
    onNodeWithContentDescription("Kinguyen, Map, Haven").assertExists()
  }

  @Test
  fun playerStatsLinkToThePlayerAndHideWithTheFollowUp() = runComposeUiTest {
    val response = decodeAskResponse(scoreboard)
    val hidden = mutableStateOf(false)
    var destination: AskDestination? = null
    var question: String? = null
    setContent {
      PrismTheme {
        CompositionLocalProvider(LocalSpoilerMode provides SpoilerMode(hidden.value) {}) {
          AskAnswer(response, { destination = it }, { question = it })
        }
      }
    }

    val followUp = "Who won match 12345?"
    onNodeWithText("Lotus").assertExists()
    onNodeWithContentDescription("Map").assertDoesNotExist()
    onNodeWithContentDescription("Kinguyen, Lotus, Kills, 29").assertExists()
    onNodeWithText("Kinguyen").performSemanticsAction(SemanticsActions.OnClick)
    assertEquals(AskDestination.Player("2114"), destination)
    onNodeWithText(followUp).performSemanticsAction(SemanticsActions.OnClick)
    assertEquals(followUp, question)

    hidden.value = true
    waitForIdle()
    onNodeWithText("Kinguyen").assertDoesNotExist()
    onNodeWithText(response.text).assertDoesNotExist()
    onNodeWithText(followUp).assertDoesNotExist()
  }
}

// POST /api/v1/ask/ using the backend's match_12345.html fixture.
private val scoreboard = """
  {
    "answer":"Kinguyen had 29 kills on Lotus.","kind":"structured","answer_contains_spoilers":true,
    "as_of":"2026-12-16T09:39:39.410931Z",
    "data":{"r1":{"spoiler":true,"scope":"Lotus","type":"player_stats","match_id":"12345","player":null,"team":null,
      "rows":[{"player":{"id":"2114","name":"Kinguyen","img":null,"tag":null},"agent":"Raze","map":"Lotus",
        "kills":29,"deaths":13,"assists":3,"acs":346.0,"adr":188.0,"kast":74.0,"rating":1.42,"first_kills":5}]}},
    "messages":[
      {"version":"v0.9","createSurface":{"surfaceId":"ask","catalogId":"urn:dev.staticvar.vlr:ask"}},
      {"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[
        {"id":"card1","component":"PlayerStats","ref":"r1"},
        {"id":"prose","component":"Prose"},
        {"id":"follow2","component":"FollowUp","question":"Who won match 12345?"},
        {"id":"root","component":"Answer","children":["card1","prose","follow2"]}]}}
    ],"tools_used":null,"model":null
  }
""".trimIndent()
