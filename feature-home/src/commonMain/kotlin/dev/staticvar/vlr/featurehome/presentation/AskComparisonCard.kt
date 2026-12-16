/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.staticvar.designsystem.component.button.PrismButton
import dev.staticvar.designsystem.component.button.PrismButtonStyle
import dev.staticvar.designsystem.component.chip.PrismChip
import dev.staticvar.designsystem.component.chip.PrismChipGroup
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskMetric
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_compare_acs
import vlr.feature_home.generated.resources.ask_compare_adr
import vlr.feature_home.generated.resources.ask_compare_assists
import vlr.feature_home.generated.resources.ask_compare_deaths
import vlr.feature_home.generated.resources.ask_compare_description
import vlr.feature_home.generated.resources.ask_compare_kills
import vlr.feature_home.generated.resources.ask_compare_losses
import vlr.feature_home.generated.resources.ask_compare_points
import vlr.feature_home.generated.resources.ask_compare_score
import vlr.feature_home.generated.resources.ask_compare_win_rate
import vlr.feature_home.generated.resources.ask_compare_wins
import vlr.feature_home.generated.resources.ask_table_fk
import vlr.feature_home.generated.resources.ask_table_kast
import vlr.feature_home.generated.resources.ask_table_match
import vlr.feature_home.generated.resources.ask_table_rating

private val metricLabels = mapOf(
  "kills" to Res.string.ask_compare_kills,
  "deaths" to Res.string.ask_compare_deaths,
  "assists" to Res.string.ask_compare_assists,
  "acs" to Res.string.ask_compare_acs,
  "adr" to Res.string.ask_compare_adr,
  "kast" to Res.string.ask_table_kast,
  "rating" to Res.string.ask_table_rating,
  "first_kills" to Res.string.ask_table_fk,
  "wins" to Res.string.ask_compare_wins,
  "losses" to Res.string.ask_compare_losses,
  "points" to Res.string.ask_compare_points,
  "win_rate" to Res.string.ask_compare_win_rate,
  "score" to Res.string.ask_compare_score,
)

@Composable
internal fun AskComparisonCard(
  card: AskCard.Comparison,
  navigate: (AskDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (card.groups.isEmpty()) return
  var selected by remember(card) { mutableIntStateOf(0) }
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingM)) {
    Text(
      card.scope,
      modifier = Modifier.semantics { heading() },
      style = Prism.typography.cardTitle,
      color = Prism.color.titleColor,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
      listOf(card.left to card.leftTeam, card.right to card.rightTeam).forEach { (subject, team) ->
        when (card.subject) {
          "team" -> AskTeamCard(AskCard.Team(subject), navigate, Modifier.weight(1f))
          "player" -> AskPlayerCard(AskCard.Player(subject, team = team), navigate, Modifier.weight(1f))
        }
      }
    }
    if (card.groups.size > 1) {
      PrismChipGroup(
        chips = card.groups.mapIndexed { index, group -> PrismChip(index.toString(), group.name) },
        selectedChipId = selected.toString(),
        onChipSelected = { selected = it.id.toInt() },
      )
    } else if (card.groups.single().name != card.scope) {
      Text(card.groups.single().name, style = Prism.typography.label, color = Prism.color.labelColor)
    }
    Crossfade(
      targetState = card.groups[selected],
      animationSpec = Prism.anim.selection.floatSpec(),
      label = "ask_comparison_group",
    ) { group ->
      Column(verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
        group.metrics.forEach { metric ->
          val label = metricLabels[metric.key] ?: return@forEach
          ComparisonRow(stringResource(label), metric, card.left.name, card.right.name)
        }
      }
    }
    card.matchId?.let { id ->
      PrismButton(
        onClick = { navigate(AskDestination.Match(id)) },
        style = PrismButtonStyle.Secondary,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(stringResource(Res.string.ask_table_match))
      }
    }
  }
}

@Composable
internal fun AskSplitStat(
  label: String,
  left: Int,
  right: Int,
  leftName: String,
  rightName: String,
  modifier: Modifier = Modifier,
) {
  ComparisonRow(label, AskMetric("score", left.toDouble(), right.toDouble()), leftName, rightName, modifier)
}

@Composable
private fun ComparisonRow(
  label: String,
  metric: AskMetric,
  leftName: String,
  rightName: String,
  modifier: Modifier = Modifier,
) {
  val left = metric.left.displayValue(metric.key)
  val right = metric.right.displayValue(metric.key)
  val description = stringResource(Res.string.ask_compare_description, label, leftName, left, rightName, right)
  Column(
    modifier.clearAndSetSemantics { contentDescription = description },
    verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingXs),
  ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(left, style = Prism.typography.numericSecondary, color = Prism.color.titleColor)
      Text(
        label,
        modifier = Modifier.weight(1f),
        textAlign = TextAlign.Center,
        style = Prism.typography.label,
        color = Prism.color.labelColor,
      )
      Text(right, style = Prism.typography.numericSecondary, color = Prism.color.titleColor)
    }
    MetricBar(metric)
  }
}

@Composable
private fun MetricBar(metric: AskMetric) {
  val left = metric.left.toFloat()
  val right = metric.right.toFloat()
  if (left < 0 || right < 0 || !(left + right).isFinite()) return
  val bar = Modifier.height(Prism.dimens.spacingXs)
  val lowerWins = metric.key == "deaths" || metric.key == "losses"
  val lead = if (lowerWins) right.compareTo(left) else left.compareTo(right)
  val first = if (lead > 0) Prism.color.accent else Prism.color.strokeVariant
  val second = if (lead < 0) Prism.color.accent else Prism.color.strokeVariant
  Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Prism.dimens.strokeThick)) {
    if (left > 0) Spacer(bar.weight(left).background(first, Prism.shapes.small))
    if (right > 0) Spacer(bar.weight(right).background(second, Prism.shapes.small))
    if (left == 0f && right == 0f) {
      Spacer(bar.fillMaxWidth().background(Prism.color.strokeVariant, Prism.shapes.small))
    }
  }
}

private fun Double.displayValue(key: String): String {
  val value = if (key == "win_rate") this * 100 else this
  val digits = value.compactNumber()
  return if (key == "kast" || key == "win_rate") "$digits%" else digits
}
