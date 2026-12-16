/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.staticvar.designsystem.component.button.PrismButton
import dev.staticvar.designsystem.component.button.PrismButtonStyle
import dev.staticvar.designsystem.component.divider.PrismDivider
import dev.staticvar.designsystem.component.divider.PrismDividerStyle
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskStatLine
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_table_acs
import vlr.feature_home.generated.resources.ask_table_adr
import vlr.feature_home.generated.resources.ask_table_agent
import vlr.feature_home.generated.resources.ask_table_assists
import vlr.feature_home.generated.resources.ask_table_deaths
import vlr.feature_home.generated.resources.ask_table_fk
import vlr.feature_home.generated.resources.ask_table_kast
import vlr.feature_home.generated.resources.ask_table_kills
import vlr.feature_home.generated.resources.ask_table_map
import vlr.feature_home.generated.resources.ask_table_match
import vlr.feature_home.generated.resources.ask_table_player
import vlr.feature_home.generated.resources.ask_table_rating
import vlr.feature_home.generated.resources.ask_table_stats

private const val LabelColumnFraction = 0.34f

@Composable
internal fun AskPlayerStatsCard(
  card: AskCard.PlayerStats,
  navigate: (AskDestination) -> Unit,
  modifier: Modifier = Modifier,
) {
  AskTable(Res.string.ask_table_stats, card.scope, modifier) {
    card.player?.let { player ->
      AskTableEntity(player, player.id?.let { AskDestination.Player(it) }, navigate)
    }
    PrismDivider(style = PrismDividerStyle.Hairline)
    StatsGrid(card, navigate)
    card.matchId?.let { id ->
      PrismButton(onClick = { navigate(AskDestination.Match(id)) }, style = PrismButtonStyle.Tertiary) {
        Text(stringResource(Res.string.ask_table_match))
      }
    }
  }
}

@Composable
private fun StatsGrid(card: AskCard.PlayerStats, navigate: (AskDestination) -> Unit) {
  val rows = card.rows
  val byPlayer = card.player == null && rows.any { it.player != null }
  val byMap = !byPlayer && rows.any { it.map != null }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
    Column(Modifier.fillMaxWidth(LabelColumnFraction)) {
      val label = when {
        byPlayer -> Res.string.ask_table_player
        byMap -> Res.string.ask_table_map
        else -> Res.string.ask_table_agent
      }
      StatCell(stringResource(label), header = true)
      rows.forEach { row ->
        val value = when {
          byPlayer -> row.player?.name
          byMap -> row.map
          else -> row.agent
        }
        val id = row.player?.id
        val action = if (byPlayer && id != null) {
          Modifier.clickable(role = Role.Button) { navigate(AskDestination.Player(id)) }
        } else {
          Modifier
        }
        StatCell(value, modifier = action.fillMaxWidth())
      }
    }
    Row(
      modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingM),
    ) {
      if (byPlayer || byMap) StatColumn(Res.string.ask_table_agent, rows) { it.agent }
      StatColumn(Res.string.ask_table_acs, rows) { it.acs?.compactNumber() }
      StatColumn(Res.string.ask_table_kills, rows) { it.kills?.toString() }
      StatColumn(Res.string.ask_table_deaths, rows) { it.deaths?.toString() }
      StatColumn(Res.string.ask_table_assists, rows) { it.assists?.toString() }
      StatColumn(Res.string.ask_table_rating, rows) { it.rating?.compactNumber() }
      StatColumn(Res.string.ask_table_adr, rows) { it.adr?.compactNumber() }
      StatColumn(Res.string.ask_table_kast, rows) { it.kast?.let { value -> value.compactNumber() + "%" } }
      StatColumn(Res.string.ask_table_fk, rows) { it.firstKills?.toString() }
    }
  }
}

@Composable
private fun StatColumn(title: StringResource, rows: List<AskStatLine>, value: (AskStatLine) -> String?) {
  val values = rows.map(value)
  if (values.all { it == null }) return
  Column(horizontalAlignment = Alignment.End) {
    StatCell(stringResource(title), header = true)
    values.forEach { StatCell(it) }
  }
}

@Composable
private fun StatCell(value: String?, modifier: Modifier = Modifier, header: Boolean = false) {
  Box(
    modifier = modifier.heightIn(min = if (header) Prism.dimens.iconL else Prism.dimens.touchTargetMin),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(
      text = value ?: "—",
      style = if (header) Prism.typography.label else Prism.typography.bodySmall,
      color = if (header) Prism.color.labelColor else Prism.color.titleColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
