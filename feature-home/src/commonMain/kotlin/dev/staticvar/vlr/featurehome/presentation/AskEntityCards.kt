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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import dev.staticvar.designsystem.component.card.PrismCard
import dev.staticvar.designsystem.component.icon.PrismIconSize
import dev.staticvar.designsystem.component.icon.PrismIconStyle
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.model.EventPreview
import dev.staticvar.vlr.domain.model.EventStatus
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.sharedui.component.common.SharedNetworkIcon
import dev.staticvar.vlr.sharedui.component.event.WithoutEventTransitions
import dev.staticvar.vlr.sharedui.component.event.overview.EventPreviewItem
import dev.staticvar.vlr.sharedui.component.match.overview.MatchPreviewSheetItem
import dev.staticvar.vlr.sharedui.component.match.overview.visibleWinner
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_compare_description
import vlr.feature_home.generated.resources.ask_current_roster
import vlr.feature_home.generated.resources.ask_event
import vlr.feature_home.generated.resources.ask_lineup
import vlr.feature_home.generated.resources.ask_record
import vlr.feature_home.generated.resources.ask_region_rank
import vlr.feature_home.generated.resources.ask_rounds
import vlr.feature_home.generated.resources.ask_stat_unavailable
import vlr.feature_home.generated.resources.ask_world_rank

@Composable
internal fun AskMatchCard(card: AskCard.Match, navigate: (AskDestination) -> Unit, modifier: Modifier = Modifier) {
  val match = card.preview
  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS)) {
    MatchPreviewSheetItem(match, onClick = { navigate(AskDestination.Match(match.id)) }, date = card.date)
    if (card.maps.isNotEmpty() && !LocalSpoilerMode.current.enabled) {
      val reversed = match.visibleWinner(spoilersHidden = false) == match.team2
      val leftTeam = if (reversed) match.team2 else match.team1
      val rightTeam = if (reversed) match.team1 else match.team2
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        MapTeam(leftTeam, navigate, TextAlign.Start, Modifier.weight(1f))
        Text(stringResource(Res.string.ask_rounds), style = Prism.typography.caption, color = Prism.color.labelColor)
        MapTeam(rightTeam, navigate, TextAlign.End, Modifier.weight(1f))
      }
      card.maps.forEach { map ->
        val left = if (reversed) map.right else map.left
        val right = if (reversed) map.left else map.right
        if (left != null && right != null) {
          AskSplitStat(map.name, left, right, leftTeam.name, rightTeam.name)
        } else {
          val unavailable = stringResource(Res.string.ask_stat_unavailable)
          val description = stringResource(
            Res.string.ask_compare_description,
            map.name,
            leftTeam.name,
            left?.toString() ?: unavailable,
            rightTeam.name,
            right?.toString() ?: unavailable,
          )
          Row(
            Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(left?.toString() ?: "–", style = Prism.typography.numericSecondary)
            Text(map.name, style = Prism.typography.label, color = Prism.color.labelColor)
            Text(right?.toString() ?: "–", style = Prism.typography.numericSecondary)
          }
        }
      }
    }
  }
}

@Composable
private fun MapTeam(team: TeamPreview, navigate: (AskDestination) -> Unit, align: TextAlign, modifier: Modifier) {
  val target = team.id?.let { AskDestination.Team(it) }
  Text(
    team.name,
    modifier.link(target, navigate).padding(vertical = Prism.dimens.spacingS),
    style = Prism.typography.label,
    textAlign = align,
    color = if (target == null) Prism.color.titleColor else Prism.color.accent,
  )
}

@Composable
internal fun AskEventCard(card: AskCard.Event, navigate: (AskDestination) -> Unit, modifier: Modifier = Modifier) {
  val id = card.event.id ?: return
  if (card.status == null && card.dates == null && card.prize == null) {
    PrismCard(modifier.fillMaxWidth(), onClick = { navigate(AskDestination.Event(id)) }) {
      Profile(card.event, card.subtitle ?: card.location ?: stringResource(Res.string.ask_event), portrait = false)
    }
    return
  }
  val event = EventPreview(
    id = id,
    title = listOfNotNull(card.event.name, card.subtitle).distinct().joinToString(" · "),
    status = EventStatus.entries.firstOrNull { it.name.equals(card.status, ignoreCase = true) } ?: EventStatus.UNKNOWN,
    dates = card.dates.orEmpty(),
    region = card.location ?: stringResource(Res.string.ask_event),
    logoUrl = card.event.img.orEmpty(),
    prize = card.prize.orEmpty(),
  )
  WithoutEventTransitions {
    EventPreviewItem(modifier, event) { navigate(AskDestination.Event(id)) }
  }
}

@Composable
internal fun AskTeamCard(card: AskCard.Team, navigate: (AskDestination) -> Unit, modifier: Modifier = Modifier) {
  val click = card.team.id?.let { id -> { navigate(AskDestination.Team(id)) } }
  PrismCard(modifier.fillMaxWidth(), onClick = click) {
    Profile(card.team, card.region, portrait = false)
    card.worldRank?.let { Detail(stringResource(Res.string.ask_world_rank, it)) }
    card.regionRank?.let { Detail(stringResource(Res.string.ask_region_rank, it)) }
    if (card.wins != null || card.losses != null) {
      Detail(stringResource(Res.string.ask_record, card.wins?.toString() ?: "–", card.losses?.toString() ?: "–"))
    }
  }
}

@Composable
internal fun AskPlayerCard(card: AskCard.Player, navigate: (AskDestination) -> Unit, modifier: Modifier = Modifier) {
  val player = card.player.id?.let { AskDestination.Player(it) }
  val teamTarget = card.team?.id?.let { AskDestination.Team(it) }
  val openPlayer = player?.let { target -> { navigate(target) } }
  PrismCard(modifier.fillMaxWidth(), onClick = if (teamTarget == null) openPlayer else null) {
    val badge = card.team?.img.takeIf { card.player.img == null }
    val header = if (teamTarget != null) Modifier.link(player, navigate) else Modifier
    Column(header.fillMaxWidth()) {
      Profile(card.player, card.country, portrait = badge == null, image = card.player.img ?: badge)
    }
    card.team?.let { team ->
      if (badge != null) {
        Text(
          team.name,
          Modifier.fillMaxWidth().link(teamTarget, navigate).padding(vertical = Prism.dimens.spacingS),
          style = Prism.typography.label,
          color = if (teamTarget == null) Prism.color.labelColor else Prism.color.accent,
        )
      } else {
        Column(Modifier.padding(top = Prism.dimens.spacingS)) {
          AskTableEntity(team, teamTarget, navigate)
        }
      }
    }
  }
}

@Composable
private fun Profile(ref: AskRef, location: String?, portrait: Boolean, image: String? = ref.img) {
  SharedNetworkIcon(
    imageUrl = image,
    contentDescription = ref.name,
    modifier = Modifier.clearAndSetSemantics {},
    size = PrismIconSize.Large,
    style = PrismIconStyle.Plain,
    conditionalOutline = !portrait,
  )
  Text(
    ref.name,
    Modifier.padding(top = Prism.dimens.spacingXs),
    color = Prism.color.titleColor,
    style = Prism.typography.cardTitle,
  )
  val detail = listOfNotNull(ref.tag?.takeUnless { it == ref.name }, location).joinToString(" · ")
  if (detail.isNotBlank()) Detail(detail)
}

@Composable
private fun Detail(value: String) {
  Text(
    value,
    Modifier.padding(top = Prism.dimens.spacingXs),
    color = Prism.color.labelColor,
    style = Prism.typography.bodySmall,
  )
}

@Composable
internal fun AskRosterCard(card: AskCard.Roster, navigate: (AskDestination) -> Unit, modifier: Modifier = Modifier) {
  val match = card.matchId?.let { AskDestination.Match(it) }
  PrismCard(modifier.fillMaxWidth()) {
    Text(
      stringResource(if (match == null) Res.string.ask_current_roster else Res.string.ask_lineup),
      Modifier.fillMaxWidth().link(match, navigate).padding(vertical = Prism.dimens.spacingS),
      style = Prism.typography.label,
      color = if (match == null) Prism.color.labelColor else Prism.color.accent,
    )
    AskTableEntity(card.team, card.team.id?.let { AskDestination.Team(it) }, navigate)
    card.players.forEach { player ->
      AskTableEntity(player, player.id?.let { AskDestination.Player(it) }, navigate, detail = player.tag.orEmpty())
    }
  }
}

@Composable
private fun Modifier.link(target: AskDestination?, navigate: (AskDestination) -> Unit): Modifier {
  if (target == null) return this
  return clickable(role = Role.Button) { navigate(target) }
    .heightIn(min = Prism.dimens.touchTargetMin)
    .wrapContentHeight(Alignment.CenterVertically)
}
