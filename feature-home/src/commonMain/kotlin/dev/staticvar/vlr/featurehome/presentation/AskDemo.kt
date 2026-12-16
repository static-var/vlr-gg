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
import androidx.a2ui.model.protocol.A2uiClientEventMessage
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.staticvar.designsystem.component.button.PrismButton
import dev.staticvar.designsystem.component.card.PrismCard
import dev.staticvar.designsystem.component.chip.PrismChip
import dev.staticvar.designsystem.component.chip.PrismChipGroup
import dev.staticvar.designsystem.component.icon.PrismIconStyle
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.sharedui.component.common.SharedNetworkIcon

@Composable
internal expect fun isAskDemoEnabled(): Boolean

@Composable
internal fun AskDemo(onMatch: (String) -> Unit, onPlayer: (String) -> Unit) {
  val selectMatch by rememberUpdatedState(onMatch)
  val selectPlayer by rememberUpdatedState(onPlayer)
  val processor = remember {
    val catalog = A2uiCatalog(
      catalogId = "urn:dev.staticvar.vlr:ask-demo",
      components = listOf(
        AnswerColumn,
        AnswerMatch(mapOf(demoMatch.id to demoMatch)) { selectMatch(it) },
        DemoText("Question"),
        DemoText("Insight"),
        PlayerPair,
        PlayerTile { selectPlayer(it) },
        MapPicker,
        Sides,
        SplitStat,
        FollowUp,
      ),
    )
    A2uiMessageProcessor(catalogs = listOf(catalog)).apply {
      processMessage(A2uiCreateSurfaceMessage(DemoSurface, catalog.id))
      processMessage(requireNotNull(demoMapUpdate("Summit")))
      processMessage(recapMessage)
    }
  }
  LaunchedEffect(processor) { processor.collectMessages() }
  LaunchedEffect(processor) {
    processor.outboundEvents.collect { event ->
      if (event is A2uiClientEventMessage) {
        when (event.type) {
          "compare" -> processor.processMessage(compareMessage)
          "recap" -> processor.processMessage(recapMessage)
          "map" -> demoMapUpdate(event.context["name"] as? String ?: return@collect)?.let(processor::processMessage)
        }
      }
    }
  }
  val surfaces by processor.activeSurfaces.collectAsState()
  val state = surfaces.singleOrNull()?.let { observeA2uiComponentState(it) }
  if (state is A2uiComponentState.Success) A2uiComponent(state.component)
}

private class DemoText(override val name: String) : A2uiComponent {
  private val text = A2uiProperty.dynamicString("text", required = true)
  override val description = "Question or observation about the selected map."
  override val properties = listOf(text)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val value = properties.bind(text) ?: return
    if (name == "Question") {
      Text(value, modifier, style = Prism.typography.sectionTitle, color = Prism.color.titleColor)
    } else {
      Text(value, modifier, style = Prism.typography.bodyLarge, color = Prism.color.bodyColor)
    }
  }
}

private object PlayerPair : A2uiComponent {
  private val children = A2uiProperty.childList("children", required = true)
  override val name = "Pair"
  override val description = "Two items side by side."
  override val properties = listOf(children)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
      properties.bindChildReferences(children).orEmpty().forEach { child ->
        key(child.id) {
          val state = observeA2uiComponentState(child)
          if (state is A2uiComponentState.Success) A2uiComponent(state.component, Modifier.weight(1f))
        }
      }
    }
  }
}

private class PlayerTile(private val select: (String) -> Unit) : A2uiComponent {
  private val playerId = A2uiProperty.string("playerId", required = true)
  override val name = "Player"
  override val description = "Player and team at the time of the match."
  override val properties = listOf(playerId)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val id = properties[playerId] ?: return
    val (alias, team) = when (id) {
      "33902" -> "Sayonara" to demoMatch.team1
      "28716" -> "lukxo" to demoMatch.team2
      else -> return
    }
    PrismCard(modifier, onClick = { select(id) }) {
      SharedNetworkIcon(team.img, contentDescription = null, style = PrismIconStyle.Plain)
      Spacer(Modifier.height(Prism.dimens.spacingS))
      Text(alias, style = Prism.typography.cardTitle, color = Prism.color.titleColor)
      Text(team.name, style = Prism.typography.label, color = Prism.color.labelColor)
    }
  }
}

private object MapPicker : A2uiComponent {
  private val selected = A2uiProperty.dynamicString("selected", required = true)
  override val name = "MapPicker"
  override val description = "Choose one of the maps from the series."
  override val properties = listOf(selected)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    PrismChipGroup(
      chips = demoStats.keys.map { PrismChip(it, it) },
      selectedChipId = properties.bind(selected),
      onChipSelected = { chip ->
        dispatchAction(mapOf("event" to mapOf("name" to "map", "context" to mapOf("name" to chip.id))))
      },
      modifier = modifier,
    )
  }
}

private object Sides : A2uiComponent {
  private val label = A2uiProperty.string("label", required = true)
  private val left = A2uiProperty.string("left", required = true)
  private val right = A2uiProperty.string("right", required = true)
  override val name = "Sides"
  override val description = "Names and unit for a group of comparisons."
  override val properties = listOf(label, left, right)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(properties[left].orEmpty(), Modifier.weight(1f), style = Prism.typography.label)
      Text(properties[label].orEmpty(), style = Prism.typography.caption, color = Prism.color.labelColor)
      Text(properties[right].orEmpty(), Modifier.weight(1f), style = Prism.typography.label, textAlign = TextAlign.End)
    }
  }
}

private object SplitStat : A2uiComponent {
  private val label = A2uiProperty.string("label", required = true)
  private val left = A2uiProperty.dynamicNumber("left", required = true)
  private val right = A2uiProperty.dynamicNumber("right", required = true)
  override val name = "SplitStat"
  override val description = "Compare two positive counts or scores, higher is better."
  override val properties = listOf(label, left, right)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val a = properties.bind(left)?.toInt() ?: return
    val b = properties.bind(right)?.toInt() ?: return
    val first = if (a >= b) Prism.color.accent else Prism.color.strokeVariant
    val second = if (b >= a) Prism.color.accent else Prism.color.strokeVariant
    Column(
      modifier.semantics(mergeDescendants = true) {},
      verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingXs),
    ) {
      Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(a.toString(), style = Prism.typography.numericSecondary, color = Prism.color.titleColor)
        Text(properties[label].orEmpty(), style = Prism.typography.label, color = Prism.color.labelColor)
        Text(b.toString(), style = Prism.typography.numericSecondary, color = Prism.color.titleColor)
      }
      Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Prism.dimens.strokeThick)) {
        val bar = Modifier.height(Prism.dimens.spacingXs)
        if (a > 0) Spacer(bar.weight(a.toFloat()).background(first, Prism.shapes.small))
        if (b > 0) Spacer(bar.weight(b.toFloat()).background(second, Prism.shapes.small))
      }
    }
  }
}

private object FollowUp : A2uiComponent {
  private val label = A2uiProperty.string("label", required = true)
  private val action = A2uiProperty.action("action", required = true)
  override val name = "FollowUp"
  override val description = "Ask a follow-up about this match."
  override val properties = listOf(label, action)

  @Composable
  override fun A2uiComponentScope.Content(properties: A2uiComponentProperties, modifier: Modifier) {
    val event = properties[action] ?: return
    PrismButton(onClick = { dispatchAction(event) }, modifier = modifier.fillMaxWidth()) {
      Text(properties[label].orEmpty())
    }
  }
}
