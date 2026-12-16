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
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.staticvar.designsystem.component.button.PrismButton
import dev.staticvar.designsystem.component.button.PrismButtonStyle
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.sharedui.component.common.LocalAllowImageRedirects
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_hidden

internal sealed interface AskDestination {
  data class Match(val id: String) : AskDestination
  data class Player(val id: String) : AskDestination
  data class Team(val id: String) : AskDestination
  data class Event(val id: String) : AskDestination
}

internal val AskResponse.hasResults: Boolean
  get() = answerContainsSpoilers || data.values.any { it.spoiler }

internal val AskResponse.needsSpoilerControl: Boolean
  get() = hasResults || validatedLayout(false)?.components?.any { it.type == "FollowUp" } == true

private val announceAnswer = Modifier.semantics { liveRegion = LiveRegionMode.Polite }

@Composable
internal fun AskAnswer(
  response: AskResponse,
  navigate: (AskDestination) -> Unit,
  onFollowUp: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val select by rememberUpdatedState(navigate)
  val follow by rememberUpdatedState(onFollowUp)
  val hideSpoilers = LocalSpoilerMode.current.enabled
  val prose = if (hideSpoilers && response.hasResults) stringResource(Res.string.ask_hidden) else response.text
  val layout = remember(response, hideSpoilers) { response.validatedLayout(hideSpoilers) }
  if (layout == null) {
    AnswerBody(prose, modifier.then(announceAnswer))
    return
  }
  val processor = remember(response, prose, layout) {
    val cards = response.data.values.map { it.componentName }.distinct().map { type ->
      NativeCard(type, response.data) { select(it) }
    }
    val catalog = A2uiCatalog(
      catalogId = AskCatalogId,
      components = cards + listOf(AnswerGroup("Answer"), AnswerGroup("Pair"), AnswerText(prose), FollowUp { follow(it) }),
    )
    A2uiMessageProcessor(catalogs = listOf(catalog)).apply {
      processMessage(A2uiCreateSurfaceMessage(AskSurfaceId, catalog.id))
      processMessage(layout)
    }
  }
  key(processor) {
    LaunchedEffect(processor) { processor.collectMessages() }
    val surfaces by processor.activeSurfaces.collectAsState()
    val state = surfaces.singleOrNull()?.let { observeA2uiComponentState(it) }
    if (state is A2uiComponentState.Success) {
      CompositionLocalProvider(LocalAllowImageRedirects provides false) {
        A2uiComponent(state.component, modifier)
      }
    } else {
      AnswerBody(prose, modifier)
    }
  }
}

private class AnswerGroup(override val name: String) : A2uiComponent {
  private val children = A2uiProperty.childList("children", required = true)
  override val description = "Ordered answer content or a pair of profiles."
  override val properties = listOf(children)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val items = properties.bindChildReferences(children).orEmpty().mapNotNull { child ->
      key(child.id) { (observeA2uiComponentState(child) as? A2uiComponentState.Success)?.component }
    }
    if (name == "Pair") {
      Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
        items.forEach { A2uiComponent(it, Modifier.weight(1f)) }
      }
    } else {
      Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingM)) {
        items.forEach { A2uiComponent(it) }
      }
    }
  }
}

private class NativeCard(
  override val name: String,
  private val data: Map<String, AskCard>,
  private val navigate: (AskDestination) -> Unit,
) : A2uiComponent {
  private val ref = A2uiProperty.string("ref", required = true)
  override val description = "A native view of one record in this answer."
  override val properties = listOf(ref)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    when (val card = data[properties[ref]] ?: return) {
      is AskCard.Match -> AskMatchCard(card, navigate, modifier)
      is AskCard.Player -> AskPlayerCard(card, navigate, modifier)
      is AskCard.Team -> AskTeamCard(card, navigate, modifier)
      is AskCard.Event -> AskEventCard(card, navigate, modifier)
      is AskCard.Roster -> AskRosterCard(card, navigate, modifier)
      is AskCard.Rankings -> AskRankingsCard(card, navigate, modifier)
      is AskCard.Standings -> AskStandingsCard(card, navigate, modifier)
      is AskCard.HeadToHead -> AskHeadToHeadCard(card, navigate, modifier)
      is AskCard.PlayerStats -> AskPlayerStatsCard(card, navigate, modifier)
      is AskCard.Comparison -> AskComparisonCard(card, navigate, modifier)
    }
  }
}

private class FollowUp(private val submit: (String) -> Unit) : A2uiComponent {
  private val question = A2uiProperty.string("question", required = true)
  override val name = "FollowUp"
  override val description = "A related question that can be sent to Ask."
  override val properties = listOf(question)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val text = properties[question] ?: return
    PrismButton(onClick = { submit(text) }, modifier = modifier.fillMaxWidth(), style = PrismButtonStyle.Alternate) {
      Text(text)
    }
  }
}

private class AnswerText(private val answer: String) : A2uiComponent {
  override val name = "Prose"
  override val description = "The answer, with spoiler settings applied."
  override val properties = emptyList<A2uiProperty<*>>()

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    AnswerBody(answer, modifier.then(announceAnswer))
  }
}

internal fun answerLines(answer: String): List<Pair<String?, String>> {
  val lines = answer.lineSequence().filter(String::isNotBlank).take(65).toList()
  if (lines.size > 64) return listOf(null to answer)
  return lines.map { line ->
    val split = line.indexOf(": ")
    if (split in 1..40 && " · " !in line.take(split) && line.substring(split + 2).isNotBlank()) {
      line.take(split + 1) to line.substring(split + 2)
    } else {
      null to line
    }
  }
}

@Composable
private fun AnswerBody(text: String, modifier: Modifier = Modifier) {
  SelectionContainer(modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingXs)) {
      remember(text) { answerLines(text) }.forEach { (label, body) ->
        label?.let { Text(it, style = Prism.typography.label, color = Prism.color.labelColor) }
        Text(body, style = Prism.typography.bodyLarge, color = Prism.color.bodyColor)
      }
    }
  }
}
