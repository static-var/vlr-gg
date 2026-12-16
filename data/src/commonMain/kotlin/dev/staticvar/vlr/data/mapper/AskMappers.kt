/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.mapper

import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.model.AskMapScore
import dev.staticvar.vlr.domain.model.AskMetric
import dev.staticvar.vlr.domain.model.AskMetricGroup
import dev.staticvar.vlr.domain.model.AskRef
import dev.staticvar.vlr.domain.model.AskStandingRow
import dev.staticvar.vlr.domain.model.AskStatLine
import dev.staticvar.vlr.domain.model.CurrentMatchMap
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.MatchStatus
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.remotesource.ask.AskCardDto
import dev.staticvar.vlr.remotesource.ask.AskMapScoreDto
import dev.staticvar.vlr.remotesource.ask.AskMetricGroupDto
import dev.staticvar.vlr.remotesource.ask.AskRefDto
import dev.staticvar.vlr.remotesource.ask.AskResult
import dev.staticvar.vlr.remotesource.ask.AskStandingRowDto
import dev.staticvar.vlr.remotesource.ask.AskStatLineDto
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.time.Instant

private val askJson = Json { ignoreUnknownKeys = true }
private val handle = Regex("r[1-9][0-9]*")
private val entityId = Regex("[A-Za-z0-9_-]{1,64}")
private val imageUrl = Regex("""https://[A-Za-z0-9.-]+(?::[0-9]+)?(?:[/?#][^\s]*)?""")
private val metricKeys = setOf(
  "kills", "deaths", "assists", "acs", "adr", "kast", "rating", "first_kills",
  "wins", "losses", "points", "win_rate", "score",
)

/** Replay a captured response with the same card validation as a network answer. */
fun decodeAskResponse(json: String): AskResponse = askJson.decodeFromString<AskResult.Answer>(json).toAskResponse()

internal fun AskResult.Answer.toAskResponse(): AskResponse {
  val answer = text.trim()
  check(answer.isNotEmpty()) { "Empty Ask answer" }
  val mode = kind.takeIf { it == "structured" || it == "generative" } ?: "text"
  val cards = if (mode == "text") emptyMap() else data.decodeCards()
  return AskResponse(
    text = answer,
    kind = mode,
    answerContainsSpoilers = answerContainsSpoilers,
    data = cards,
    messages = if (mode == "text") emptyList() else messages.decodeMessages(),
    asOf = asOf,
  )
}

private fun JsonElement?.decodeCards(): Map<String, AskCard> {
  val records = this as? JsonObject ?: return emptyMap()
  return buildMap {
    for ((key, value) in records) {
      if (size == 6) break
      if (!handle.matches(key)) continue
      try {
        put(key, askJson.decodeFromJsonElement<AskCardDto>(value).toDomain())
      } catch (_: IllegalArgumentException) {
        // A newer card type or invalid record must not discard the other records.
      }
    }
  }
}

private fun JsonElement?.decodeMessages(): List<String> {
  val messages = this as? JsonArray ?: return emptyList()
  if (messages.size != 2) return emptyList()
  return messages.filterIsInstance<JsonObject>().map { it.withValidComponents().toString() }
}

// A single missing component ID otherwise causes the A2UI parser to reject the entire message.
private fun JsonObject.withValidComponents(): JsonObject {
  val update = this["updateComponents"] as? JsonObject ?: return this
  val components = update["components"] as? JsonArray ?: return this
  val valid = components.filterIsInstance<JsonObject>().filter { it.hasString("id") && it.hasString("component") }
  return JsonObject(this + ("updateComponents" to JsonObject(update + ("components" to JsonArray(valid)))))
}

private fun JsonObject.hasString(key: String): Boolean {
  val value = this[key] as? JsonPrimitive ?: return false
  return value.isString && value.content.isNotBlank()
}

private fun String?.safeId() = this?.takeIf { id ->
  entityId.matches(id) && (!id.startsWith('0') || id.any { it !in '0'..'9' })
}

private fun String.nonBlank() = trim().also { require(it.isNotEmpty()) }

private fun AskRefDto.ref(): AskRef = AskRef(id.safeId(), name.nonBlank(), img?.takeIf(imageUrl::matches), tag)

private fun AskRefDto.entity(): AskRef = ref().also { requireNotNull(it.id) }

private fun AskCardDto.toDomain(): AskCard = when (this) {
  is AskCardDto.Match -> match()
  is AskCardDto.Team -> AskCard.Team(
    team = team.entity(),
    region = region,
    worldRank = worldRank.positive(),
    regionRank = regionRank.positive(),
    wins = wins.nonNegative(),
    losses = losses.nonNegative(),
    spoiler = spoiler || worldRank != null || regionRank != null || wins != null || losses != null,
  )
  is AskCardDto.Player -> AskCard.Player(player.entity(), country, team?.ref(), spoiler)
  is AskCardDto.Event -> AskCard.Event(event.entity(), subtitle, dates, location, prize, status, spoiler)
  is AskCardDto.Roster -> AskCard.Roster(team.ref(), players.bounded().map { it.ref() }, matchId.safeId(), spoiler)
  is AskCardDto.Rankings -> AskCard.Rankings(scope.nonBlank(), rows.bounded().map { it.row() })
  is AskCardDto.Standings -> AskCard.Standings(scope.nonBlank(), rows.bounded().map { it.row() }, event?.ref())
  is AskCardDto.HeadToHead -> headToHead()
  is AskCardDto.PlayerStats -> AskCard.PlayerStats(
    scope = scope.nonBlank(),
    rows = rows.bounded().map { it.line() },
    matchId = matchId.safeId(),
    player = player?.ref(),
  )
  is AskCardDto.Comparison -> AskCard.Comparison(
    subject = subject.also { require(it == "team" || it == "player") },
    left = left.ref(),
    right = right.ref(),
    scope = scope.nonBlank(),
    groups = groups.bounded(7).map { it.group() },
    leftTeam = leftTeam?.ref(),
    rightTeam = rightTeam?.ref(),
    matchId = matchId.safeId(),
  )
}

private fun <T> List<T>.bounded(max: Int = 10): List<T> = also { require(size in 1..max) }

private fun AskCardDto.Match.match(): AskCard.Match {
  require(time == null || date == null)
  time?.let { Instant.parse(it) }
  date?.let { LocalDate.parse(it) }
  require(maps.size <= 7)
  val state = status.toMatchStatus()
  val preview = MatchPreview(
    id = requireNotNull(id.safeId()),
    event = event.name.nonBlank(),
    eventId = event.id.safeId().orEmpty(),
    series = series.orEmpty(),
    time = time,
    status = state,
    team1 = team1.side(team2.score.takeIf { state == MatchStatus.COMPLETED }),
    team2 = team2.side(team1.score.takeIf { state == MatchStatus.COMPLETED }),
    currentMap = currentMap?.takeIf { state == MatchStatus.LIVE }?.mapScore()?.let {
      CurrentMatchMap(it.name, null, it.left, it.right)
    },
  )
  return AskCard.Match(
    preview = preview,
    date = date,
    maps = maps.map { it.mapScore() },
    spoiler = spoiler || state != MatchStatus.UPCOMING || team1.score != null || team2.score != null ||
      currentMap != null || maps.isNotEmpty(),
  )
}

private fun AskRefDto.side(otherScore: Int?): TeamPreview {
  val team = ref()
  val points = score.nonNegative()
  return TeamPreview(
    id = team.id,
    name = team.name,
    region = "",
    img = team.img.orEmpty(),
    score = points,
    isWinner = if (points != null && otherScore != null && points != otherScore) points > otherScore else null,
  )
}

private fun Int?.positive(): Int? = also { require(it == null || it > 0) }

private fun Int?.nonNegative(): Int? = also { require(it == null || it >= 0) }

private fun AskMapScoreDto.mapScore() = AskMapScore(name.nonBlank(), left.nonNegative(), right.nonNegative())

private fun AskStandingRowDto.row() = AskStandingRow(
  team = team.ref(),
  rank = rank.positive(),
  wins = wins.nonNegative(),
  losses = losses.nonNegative(),
  points = points,
  rating = rating,
  mapDiff = mapDiff,
)

private fun AskCardDto.HeadToHead.headToHead(): AskCard.HeadToHead {
  require(played >= 0 && won >= 0 && lost >= 0 && unscored >= 0 && played.toLong() == won.toLong() + lost + unscored)
  require(matches.size <= 5)
  return AskCard.HeadToHead(
    left = left.ref(),
    right = right.ref(),
    scope = scope.nonBlank(),
    played = played,
    won = won,
    lost = lost,
    unscored = unscored,
    matches = matches.map { it.match() },
    probability = probability?.also { require(it in 0.0..1.0) },
  )
}

private fun AskStatLineDto.line() = AskStatLine(
  player = player?.ref(),
  agent = agent,
  map = map,
  kills = kills.nonNegative(),
  deaths = deaths.nonNegative(),
  assists = assists.nonNegative(),
  acs = acs,
  adr = adr,
  kast = kast,
  rating = rating,
  firstKills = firstKills.nonNegative(),
)

private fun AskMetricGroupDto.group() = AskMetricGroup(
  name = name.nonBlank(),
  metrics = metrics.bounded().map {
    require(it.key in metricKeys)
    AskMetric(it.key, it.left, it.right)
  },
)
