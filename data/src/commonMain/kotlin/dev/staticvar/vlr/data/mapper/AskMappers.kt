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
import dev.staticvar.vlr.remotesource.ask.AskMetricDto
import dev.staticvar.vlr.remotesource.ask.AskMetricGroupDto
import dev.staticvar.vlr.remotesource.ask.AskRefDto
import dev.staticvar.vlr.remotesource.ask.AskResult
import dev.staticvar.vlr.remotesource.ask.AskStandingRowDto
import dev.staticvar.vlr.remotesource.ask.AskStatLineDto
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.time.Instant

private const val MaxStandingRows = 50
private val askJson = Json { ignoreUnknownKeys = true }
private val handle = Regex("r[1-9][0-9]*")
private val entityId = Regex("[A-Za-z0-9_-]{1,64}")
private val imageHosts = setOf("owcdn.net", "www.vlr.gg")
private val metricKeys = setOf(
  "kills", "deaths", "assists", "acs", "adr", "kast", "rating", "first_kills",
  "wins", "losses", "points", "win_rate", "score",
)

// A card can lose its type while retaining result fields from the Ask contract.
private val resultFields = metricKeys + setOf(
  "current_map", "world_rank", "region_rank", "rank", "map_diff",
  "played", "won", "lost", "unscored", "probability",
)
private val resultLists = setOf("maps", "rows", "groups", "metrics")

/** Replay a captured response with the same card validation as a network answer. */
fun decodeAskResponse(json: String): AskResponse = askJson.decodeFromString<AskResult.Answer>(json).toAskResponse()

internal fun AskResult.Answer.toAskResponse(): AskResponse {
  val answer = text.trim()
  check(answer.isNotEmpty()) { "Empty Ask answer" }
  val mode = kind.takeIf { it == "structured" || it == "generative" } ?: "text"
  val hideResults = answerContainsSpoilers || data.containsSpoilers()
  return AskResponse(
    text = answer,
    kind = mode,
    answerContainsSpoilers = hideResults,
    data = if (mode == "text") emptyMap() else data.decodeCards(),
    messages = if (mode == "text") emptyList() else messages.decodeMessages(),
    asOf = asOf,
  )
}

// A rejected card or encounter can still disclose a result in the fallback text.
private fun JsonElement?.containsSpoilers(): Boolean {
  if (this !is JsonObject) return hasUnverifiedContent()
  return values.any { card ->
    if (card !is JsonObject) return@any card.hasUnverifiedContent()
    card.isSpoiler() || when (val matches = card["matches"]) {
      null, JsonNull -> false
      is JsonArray -> matches.any { it !is JsonObject || it.isSpoiler(encounter = true) }
      else -> true
    }
  }
}

private fun JsonObject.isSpoiler(encounter: Boolean = false): Boolean {
  if (hasSpoilerFlag() || resultFields.any { hasValue(it) }) return true
  if (resultLists.any { this[it].hasUnverifiedContent() }) return true
  if (this["team1"].hasScore() || this["team2"].hasScore()) return true
  if (this["left"].hasScore() || this["right"].hasScore()) return true
  val type = this["type"].stringOrNull()
  val match = encounter || type == "match" || "team1" in this || "team2" in this
  if (match && this["status"].stringOrNull()?.toMatchStatus() != MatchStatus.UPCOMING) return true
  return when (type) {
    "rankings", "standings", "head_to_head", "player_stats", "comparison" -> true
    else -> false
  }
}

// Only missing, null or empty lists are safe when a collection cannot be validated.
private fun JsonElement?.hasUnverifiedContent(): Boolean = when (this) {
  null, JsonNull -> false
  is JsonArray -> isNotEmpty()
  else -> true
}

private fun JsonElement?.hasScore(): Boolean = when (this) {
  null, JsonNull -> false
  is JsonObject -> hasValue("score")
  else -> true
}

private fun JsonObject.hasSpoilerFlag(): Boolean = hasValue("spoiler") && this["spoiler"] != JsonPrimitive(false)

private fun JsonObject.hasValue(key: String): Boolean = key in this && this[key] != JsonNull

private fun JsonElement?.decodeCards(): Map<String, AskCard> {
  val records = this as? JsonObject ?: return emptyMap()
  return buildMap {
    for ((key, value) in records) {
      if (size == 6) break
      if (!handle.matches(key)) continue
      value.decodeOrNull(AskCardDto::toDomain)?.let { put(key, it) }
    }
  }
}

private inline fun <reified D, T : Any> JsonElement.decodeOrNull(convert: (D) -> T): T? = try {
  convert(askJson.decodeFromJsonElement<D>(this))
} catch (_: IllegalArgumentException) {
  null
}

private inline fun <reified D, T : Any> List<JsonElement>.decodeRows(
  convert: (D) -> T,
  limit: Int = 10,
  required: Boolean = true,
): List<T> = buildList {
  for (item in this@decodeRows) {
    if (size == limit) break
    item.decodeOrNull(convert)?.let { add(it) }
  }
  require(!required || isNotEmpty())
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

private fun JsonElement?.stringOrNull() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonElement?.safeId() = stringOrNull().safeId()

private fun String?.safeId() = this?.takeIf { id ->
  entityId.matches(id) && (!id.startsWith('0') || id.any { it !in '0'..'9' })
}

private fun String.nonBlank() = trim().also { require(it.isNotEmpty()) }

private fun String?.optionalText() = this?.trim()?.takeIf { it.isNotEmpty() }

private fun String.trustedImageUrl(): String? {
  if (!startsWith("https://") || any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
  val url = runCatching { Url(this) }.getOrNull() ?: return null
  if (url.protocol != URLProtocol.HTTPS || url.port != 443 || url.host !in imageHosts) return null
  if (url.user != null || url.password != null) return null
  return url.toString()
}

private fun AskRefDto.ref() = AskRef(
  id.safeId(),
  name.nonBlank(),
  img.stringOrNull()?.trustedImageUrl(),
  tag.optionalText(),
)

private fun JsonElement?.optionalRef() = this?.decodeOrNull(AskRefDto::ref)

private fun AskRefDto.entity(): AskRef = ref().also { requireNotNull(it.id) }

private fun AskCardDto.toDomain(): AskCard = when (this) {
  is AskCardDto.Match -> match()
  is AskCardDto.Team -> AskCard.Team(
    team = team.entity(),
    region = region.optionalText(),
    worldRank = worldRank.positive(),
    regionRank = regionRank.positive(),
    wins = wins.nonNegative(),
    losses = losses.nonNegative(),
    spoiler = spoiler || worldRank != null || regionRank != null || wins != null || losses != null,
  )
  is AskCardDto.Player -> AskCard.Player(player.entity(), country.optionalText(), team.optionalRef(), spoiler)
  is AskCardDto.Event -> AskCard.Event(
    event = event.entity(),
    subtitle = subtitle.optionalText(),
    dates = dates.optionalText(),
    location = location.optionalText(),
    prize = prize.optionalText(),
    status = status.optionalText(),
    spoiler = spoiler,
  )
  is AskCardDto.Roster -> AskCard.Roster(team.ref(), players.decodeRows(AskRefDto::ref), matchId.safeId(), spoiler)
  is AskCardDto.Rankings -> AskCard.Rankings(
    scope.nonBlank(),
    rows.decodeRows(AskStandingRowDto::row, limit = MaxStandingRows),
  )
  is AskCardDto.Standings -> AskCard.Standings(
    scope.nonBlank(),
    rows.decodeRows(AskStandingRowDto::row, limit = MaxStandingRows),
    event.optionalRef(),
  )
  is AskCardDto.HeadToHead -> headToHead()
  is AskCardDto.PlayerStats -> AskCard.PlayerStats(
    scope = scope.nonBlank(),
    rows = rows.decodeRows(AskStatLineDto::line),
    matchId = matchId.safeId(),
    player = player?.ref(),
    team = team.optionalRef(),
  )
  is AskCardDto.Comparison -> AskCard.Comparison(
    subject = subject.also { require(it == "team" || it == "player") },
    left = left.ref(),
    right = right.ref(),
    scope = scope.nonBlank(),
    groups = groups.decodeRows(AskMetricGroupDto::group, limit = 7),
    leftTeam = leftTeam.optionalRef(),
    rightTeam = rightTeam.optionalRef(),
    matchId = matchId.safeId(),
  )
}

private fun AskCardDto.Match.match(): AskCard.Match {
  val start = time.optionalText()
  val day = date.optionalText()
  require(start == null || day == null)
  start?.let { Instant.parse(it) }
  day?.let { LocalDate.parse(it) }
  val state = status.toMatchStatus()
  val preview = MatchPreview(
    id = requireNotNull(id.safeId()),
    event = event.name.nonBlank(),
    eventId = event.id.safeId().orEmpty(),
    series = series?.trim().orEmpty(),
    time = start,
    status = state,
    team1 = team1.side(team2.score.takeIf { state == MatchStatus.COMPLETED }),
    team2 = team2.side(team1.score.takeIf { state == MatchStatus.COMPLETED }),
    currentMap = currentMap?.takeIf { state == MatchStatus.LIVE }?.decodeOrNull(AskMapScoreDto::mapScore)?.let {
      CurrentMatchMap(it.name, null, it.left, it.right)
    },
  )
  return AskCard.Match(
    preview = preview,
    date = day,
    maps = maps.decodeRows(AskMapScoreDto::mapScore, limit = 7, required = false),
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
  return AskCard.HeadToHead(
    left = left.ref(),
    right = right.ref(),
    scope = scope.nonBlank(),
    played = played,
    won = won,
    lost = lost,
    unscored = unscored,
    matches = matches.decodeRows(AskCardDto.Match::match, limit = 5, required = false),
    probability = probability?.also { require(it in 0.0..1.0) },
  )
}

private fun AskStatLineDto.line() = AskStatLine(
  player = player?.ref(),
  agent = agent.optionalText(),
  map = map.optionalText(),
  kills = kills.nonNegative(),
  deaths = deaths.nonNegative(),
  assists = assists.nonNegative(),
  acs = acs,
  adr = adr,
  kast = kast,
  rating = rating,
  firstKills = firstKills.nonNegative(),
).also { line ->
  require(line.player != null || line.agent != null || line.map != null)
  require(listOf(kills, deaths, assists, acs, adr, kast, rating, firstKills).any { it != null })
}

private fun AskMetricGroupDto.group() = AskMetricGroup(
  name = name.nonBlank(),
  metrics = metrics.decodeRows(AskMetricDto::metric),
)

private fun AskMetricDto.metric() = AskMetric(key.also { require(it in metricKeys) }, left, right)
