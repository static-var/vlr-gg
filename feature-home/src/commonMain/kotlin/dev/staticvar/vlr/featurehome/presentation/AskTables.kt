/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.staticvar.designsystem.component.card.PrismCard
import dev.staticvar.designsystem.component.divider.PrismDivider
import dev.staticvar.designsystem.component.divider.PrismDividerStyle
import dev.staticvar.designsystem.component.icon.PrismIconSize
import dev.staticvar.designsystem.component.icon.PrismIconStyle
import dev.staticvar.designsystem.component.tag.PrismTag
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.model.AskStandingRow
import dev.staticvar.vlr.sharedui.component.common.SharedNetworkIcon
import dev.staticvar.vlr.sharedui.component.common.formatMatchPreviewDay
import dev.staticvar.vlr.sharedui.component.common.formatMatchPreviewTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_table_h2h
import vlr.feature_home.generated.resources.ask_table_losses
import vlr.feature_home.generated.resources.ask_table_map_diff
import vlr.feature_home.generated.resources.ask_table_played
import vlr.feature_home.generated.resources.ask_table_points
import vlr.feature_home.generated.resources.ask_table_prediction
import vlr.feature_home.generated.resources.ask_table_rank
import vlr.feature_home.generated.resources.ask_table_rankings
import vlr.feature_home.generated.resources.ask_table_rating_value
import vlr.feature_home.generated.resources.ask_table_standings
import vlr.feature_home.generated.resources.ask_table_unscored
import vlr.feature_home.generated.resources.ask_table_wins
import kotlin.math.round

@Composable
internal fun AskRankingsCard(
  card: AskCard.Rankings,
  navigate: (AskDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  AskTable(Res.string.ask_table_rankings, card.scope, modifier) {
    card.rows.forEach { StandingRow(it, navigate) }
  }
}

@Composable
internal fun AskStandingsCard(
  card: AskCard.Standings,
  navigate: (AskDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scope = card.scope.takeUnless { it == card.event?.name }
  AskTable(Res.string.ask_table_standings, scope, modifier) {
    card.event?.let { event ->
      AskTableEntity(event, event.id?.let { AskDestination.Event(it) }, navigate)
    }
    card.rows.forEach { StandingRow(it, navigate) }
  }
}

@Composable
private fun StandingRow(row: AskStandingRow, navigate: (AskDestination) -> Unit) {
  val record = listOfNotNull(
    row.wins?.let { stringResource(Res.string.ask_table_wins, it) },
    row.losses?.let { stringResource(Res.string.ask_table_losses, it) },
  ).joinToString("–")
  val detail = listOfNotNull(
    record.takeIf { it.isNotBlank() },
    row.mapDiff?.let { stringResource(Res.string.ask_table_map_diff, if (it > 0) "+$it" else it.toString()) },
    row.rating?.let { stringResource(Res.string.ask_table_rating_value, it.compactNumber()) },
  ).joinToString(" · ")
  AskTableEntity(
    ref = row.team,
    destination = row.team.id?.let { AskDestination.Team(it) },
    navigate = navigate,
    rank = row.rank,
    detail = detail,
    badge = row.points?.let { stringResource(Res.string.ask_table_points, it.compactNumber()) },
  )
}

@Composable
internal fun AskHeadToHeadCard(
  card: AskCard.HeadToHead,
  navigate: (AskDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  AskTable(Res.string.ask_table_h2h, card.scope, modifier) {
    val record = listOfNotNull(
      stringResource(Res.string.ask_table_played, card.played),
      card.unscored.takeIf { it > 0 }?.let { stringResource(Res.string.ask_table_unscored, it) },
    )
    Text(record.joinToString(" · "), style = Prism.typography.bodySmall, color = Prism.color.bodyColor)
    listOf(card.left to card.won, card.right to card.lost).forEach { (team, wins) ->
      AskTableEntity(
        ref = team,
        destination = team.id?.let { AskDestination.Team(it) },
        navigate = navigate,
        badge = stringResource(Res.string.ask_table_wins, wins),
      )
    }
    card.probability?.let {
      Text(
        stringResource(Res.string.ask_table_prediction, card.left.name, (it * 100).compactNumber()),
        style = Prism.typography.bodySmall,
        color = Prism.color.bodyColor,
      )
    }
    card.matches.forEach { Encounter(it, navigate) }
  }
}

@Composable
private fun Encounter(match: AskCard.Match, navigate: (AskDestination) -> Unit) {
  val preview = match.preview
  PrismDivider(style = PrismDividerStyle.Hairline)
  Row(
    modifier = Modifier.fillMaxWidth()
      .clickable(role = Role.Button) { navigate(AskDestination.Match(preview.id)) }
      .heightIn(min = Prism.dimens.touchTargetMin)
      .padding(vertical = Prism.dimens.spacingXs),
    horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      val date = match.date?.let { formatMatchPreviewDay(it) } ?: formatMatchPreviewTime(preview.time)
      Text(
        listOfNotNull(date, preview.event).joinToString(" · "),
        style = Prism.typography.label,
        color = Prism.color.labelColor,
      )
      Text(
        preview.team1.name + " – " + preview.team2.name,
        style = Prism.typography.bodySmall,
        color = Prism.color.titleColor,
      )
    }
    val scores = listOf(preview.team1.score, preview.team2.score)
    if (scores.any { it != null }) {
      PrismTag(scores.joinToString(" – ") { it?.toString() ?: "—" })
    }
  }
}

@Composable
internal fun AskTable(title: StringResource, scope: String?, modifier: Modifier, content: @Composable () -> Unit) {
  PrismCard(modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingXs)) {
      Text(
        stringResource(title),
        modifier = Modifier.semantics { heading() },
        style = Prism.typography.cardTitle,
        color = Prism.color.titleColor,
      )
      if (scope != null) Text(scope, style = Prism.typography.bodySmall, color = Prism.color.labelColor)
      content()
    }
  }
}

@Composable
internal fun AskTableEntity(
  ref: AskRef,
  destination: AskDestination?,
  navigate: (AskDestination) -> Unit,
  rank: Int? = null,
  detail: String = "",
  badge: String? = null,
) {
  PrismDivider(style = PrismDividerStyle.Hairline)
  val action = if (destination == null) Modifier else Modifier.clickable(role = Role.Button) { navigate(destination) }
  Row(
    modifier = action.fillMaxWidth()
      .heightIn(min = Prism.dimens.touchTargetMin)
      .padding(vertical = Prism.dimens.spacingXs),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS),
  ) {
    rank?.let {
      Text(stringResource(Res.string.ask_table_rank, it), style = Prism.typography.label, color = Prism.color.accent)
    }
    ref.img?.let {
      SharedNetworkIcon(it, contentDescription = null, size = PrismIconSize.Medium, style = PrismIconStyle.Plain)
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        ref.name,
        style = Prism.typography.cardTitle,
        color = Prism.color.titleColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (detail.isNotEmpty()) Text(detail, style = Prism.typography.bodySmall, color = Prism.color.labelColor)
    }
    badge?.let { PrismTag(it) }
  }
}

internal fun Double.compactNumber(): String = (round(this * 100) / 100).toString().removeSuffix(".0")
