/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.staticvar.designsystem.prism.PrismTheme
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskMapScore
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.MatchStatus
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import dev.staticvar.vlr.sharedui.spoilers.SpoilerMode
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AskMatchCardTest {
  @Test
  fun mapScoresFollowThePreviewOrderAndHideWithSpoilers() = runComposeUiTest {
    val match = MatchPreview(
      id = "123",
      event = "Champions",
      series = "Final",
      status = MatchStatus.LIVE,
      team1 = TeamPreview("1", "Vitality", "", "", 1, null),
      team2 = TeamPreview("2", "LOUD", "", "", 2, null),
      time = null,
      eventId = "3",
    )
    val maps = listOf(AskMapScore("Lotus", 13, 8), AskMapScore("Haven", null, 13))
    val status = mutableStateOf(MatchStatus.LIVE)
    val hidden = mutableStateOf(false)
    setContent {
      PrismTheme {
        CompositionLocalProvider(LocalSpoilerMode provides SpoilerMode(hidden.value) {}) {
          AskMatchCard(AskCard.Match(match.copy(status = status.value), maps = maps), navigate = {})
        }
      }
    }

    onNodeWithContentDescription("Lotus. Vitality 13. LOUD 8.").assertExists()
    status.value = MatchStatus.COMPLETED
    waitForIdle()
    onNodeWithContentDescription("Lotus. LOUD 8. Vitality 13.").assertExists()
    onNodeWithContentDescription("Haven. LOUD 13. Vitality Not available.").assertExists()
    hidden.value = true
    waitForIdle()
    onNodeWithContentDescription("Lotus", substring = true).assertDoesNotExist()
    onNodeWithContentDescription("Haven", substring = true).assertDoesNotExist()
  }
}
