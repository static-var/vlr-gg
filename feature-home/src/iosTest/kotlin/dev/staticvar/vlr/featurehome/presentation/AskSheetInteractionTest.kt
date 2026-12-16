/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import dev.staticvar.designsystem.prism.PrismTheme
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import dev.staticvar.vlr.sharedui.spoilers.SpoilerMode
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AskSheetInteractionTest {
  @Test
  fun submittedSuggestionStaysHiddenThroughRetryAndEventNavigation() = runComposeUiTest {
    val example = "Who is on the Paper Rex roster?"
    val followUp = "How did LOUD win?"
    val edited = "How did LOUD win the final?"
    val create = """{"version":"v0.9","createSurface":{"surfaceId":"ask","catalogId":"urn:dev.staticvar.vlr:ask"}}"""
    val suggestion = AskResponse(
      text = "Paper Rex played in the final.",
      kind = "structured",
      messages = listOf(
        create,
        """
        {"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[
          {"id":"root","component":"Answer","children":["prose","next"]},
          {"id":"prose","component":"Prose"},
          {"id":"next","component":"FollowUp","question":"$followUp"}
        ]}}
        """.trimIndent(),
      ),
    )
    val event = AskResponse(
      text = "The final was in October.",
      kind = "structured",
      data = mapOf("r1" to AskCard.Event(AskRef("2766", "Champions"))),
      messages = listOf(
        create,
        """
        {"version":"v0.9","updateComponents":{"surfaceId":"ask","components":[
          {"id":"root","component":"Answer","children":["event","prose"]},
          {"id":"event","component":"Event","ref":"r1"},
          {"id":"prose","component":"Prose"}
        ]}}
        """.trimIndent(),
      ),
    )
    val hidden = mutableStateOf(false)
    val questions = mutableListOf<String>()
    var destination: AskDestination? = null
    setContent {
      PrismTheme {
        val mode = SpoilerMode(hidden.value) { hidden.value = !hidden.value }
        CompositionLocalProvider(LocalSpoilerMode provides mode) {
          AskButton(
            onAsk = { question ->
              questions += question
              when (questions.size) {
                1 -> suggestion
                2, 3 -> error("Network unavailable")
                else -> event
              }
            },
            decodeSample = null,
            navigate = { destination = it },
          )
        }
      }
    }

    fun tap(text: String) {
      onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
      waitForIdle()
    }

    fun toggleSpoilers() {
      onNodeWithTag("no_spoilers_toggle").performSemanticsAction(SemanticsActions.OnClick)
      waitForIdle()
    }

    tap("Ask")
    tap(example)
    tap("Send")
    toggleSpoilers()
    onNodeWithText(example).assertExists()
    onNodeWithText(followUp).assertDoesNotExist()
    toggleSpoilers()
    tap(followUp)
    onNodeWithText(followUp).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("")) }
    waitForIdle()
    onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(edited)) }
    toggleSpoilers()
    onNodeWithText(edited).assertDoesNotExist()
    onNodeWithText("New question").assertExists()
    toggleSpoilers()
    onNodeWithText(edited).assertExists()
    tap("Send")
    toggleSpoilers()
    onNodeWithText(edited).assertDoesNotExist()
    onNodeWithText("New question").assertExists()
    tap("Try again")
    assertEquals(listOf(example, followUp, edited, edited), questions)
    onNodeWithText(edited).assertDoesNotExist()
    toggleSpoilers()
    onNodeWithText(edited).assertExists()
    toggleSpoilers()
    onNodeWithText(edited).assertDoesNotExist()
    tap("Champions")
    onNodeWithText("Close").assertDoesNotExist()
    assertEquals(AskDestination.Event("2766"), destination)
  }
}
