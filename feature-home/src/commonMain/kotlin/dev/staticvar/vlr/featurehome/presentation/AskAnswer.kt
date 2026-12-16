/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.a2ui.compose.runtime.A2uiComponentProperties
import androidx.a2ui.compose.runtime.A2uiComponentScope
import androidx.a2ui.compose.runtime.A2uiComponentState
import androidx.a2ui.compose.runtime.A2uiMessageProcessor
import androidx.a2ui.compose.runtime.A2uiProperty
import androidx.a2ui.compose.runtime.observeA2uiComponentState
import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.compose.ui.A2uiComponent
import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiUpdateComponentsMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.staticvar.designsystem.prism.Prism

private const val SurfaceId = "ask"
private const val MaxAnswerLines = 64
private const val MaxLabelLength = 40

private val AskCatalog = A2uiCatalog(
  catalogId = "urn:dev.staticvar.vlr:ask",
  components = listOf(AnswerColumn, AnswerText),
)

@Composable
internal fun AskAnswer(answer: String, modifier: Modifier = Modifier) {
  val processor = remember(answer) {
    A2uiMessageProcessor(catalogs = listOf(AskCatalog)).apply {
      processMessage(A2uiCreateSurfaceMessage(SurfaceId, AskCatalog.id))
      processMessage(answerComponents(answer))
    }
  }
  LaunchedEffect(processor) { processor.collectMessages() }
  val surfaces by processor.activeSurfaces.collectAsState()
  SelectionContainer(modifier) {
    val state = surfaces.singleOrNull()?.let { observeA2uiComponentState(it) }
    if (state is A2uiComponentState.Success) {
      A2uiComponent(state.component)
    } else {
      AnswerBody(answer)
    }
  }
}

// Ask supplies plain text. Only the app selects component types, IDs and properties.
internal fun answerComponents(answer: String): A2uiUpdateComponentsMessage {
  val lines = answer.lineSequence().filter(String::isNotBlank).take(MaxAnswerLines + 1).toList()
  val content = if (lines.size > MaxAnswerLines) listOf(answer) else lines
  val children = content.mapIndexed { index, line ->
    val split = line.indexOf(": ")
    val fields = if (split in 1..MaxLabelLength && !line.contains('\n') && line.substring(split + 2).isNotBlank()) {
      mapOf("label" to line.take(split + 1), "text" to line.substring(split + 2))
    } else {
      mapOf("text" to line)
    }
    A2uiComponentPayload("line-$index", AnswerText.name, fields)
  }
  val root = A2uiComponentPayload(
    id = "root",
    type = AnswerColumn.name,
    properties = mapOf("children" to children.map { it.id }, "fallback" to answer),
  )
  return A2uiUpdateComponentsMessage(SurfaceId, children + root)
}

private object AnswerColumn : A2uiComponent {
  private val children = A2uiProperty.childList("children", required = true)
  private val fallback = A2uiProperty.string("fallback", required = true)
  override val name = "Answer"
  override val description = "An ordered list of answer lines."
  override val properties = listOf(children, fallback)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val states = properties.bindChildReferences(children).orEmpty().map { child ->
      key(child.id) { observeA2uiComponentState(child) }
    }
    if (states.isEmpty() || states.any { it !is A2uiComponentState.Success }) {
      AnswerBody(properties[fallback].orEmpty(), modifier)
      return
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingM)) {
      states.filterIsInstance<A2uiComponentState.Success>().forEach { A2uiComponent(it.component) }
    }
  }
}

private object AnswerText : A2uiComponent {
  private val label = A2uiProperty.string("label")
  private val text = A2uiProperty.string("text", required = true)
  override val name = "AnswerText"
  override val description = "A paragraph or a labelled value."
  override val properties = listOf(label, text)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingXs)) {
      properties[label]?.let {
        Text(it, style = Prism.typography.label, color = Prism.color.labelColor)
      }
      AnswerBody(properties[text].orEmpty())
    }
  }
}

@Composable
private fun AnswerBody(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier, style = Prism.typography.bodyLarge, color = Prism.color.bodyColor)
}
