/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.data.mapper.parseMatchScore
import dev.staticvar.vlr.data.mapper.toCurrentMapModel
import dev.staticvar.vlr.data.mapper.toMatchStatus
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.domain.repository.AskRepository
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.remotesource.ask.AskDataSource
import dev.staticvar.vlr.remotesource.ask.AskResult
import dev.staticvar.vlr.remotesource.match.MatchDetailsDto
import dev.staticvar.vlr.remotesource.match.TeamDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

private const val MaxMatches = 3
private const val PreviewTimeoutMillis = 5_000L
private const val CitationRequest = "\n\nFor each specific match, put both full team names on the same line. " +
  "At the end, cite up to $MaxMatches matches as separate plain text lines of the form Match ID: <number> " +
  "using only exact match_id or match id values from tool results. Omit missing IDs. Never guess."
private val citation = Regex("""Match ID:\s*([1-9][0-9]{0,8})\.?""", RegexOption.IGNORE_CASE)

internal class AskRepositoryImpl(
  private val source: AskDataSource,
  private val matchDetails: suspend (String) -> Result<MatchDetailsDto>,
) : AskRepository {
  override suspend fun ask(query: String): AskResponse {
    val question = query.trim()
    require(question.length in 1..AskRepository.MaxQueryLength)
    val request = if (question.length + CitationRequest.length <= AskRepository.MaxQueryLength) {
      question + CitationRequest
    } else {
      question
    }
    val answer = when (val result = source.ask(request)) {
      is AskResult.Answer -> result.text.trim().also { check(it.isNotEmpty()) { "Empty Ask answer" } }
      AskResult.RateLimited -> throw AskRateLimitException()
    }
    val ids = linkedSetOf<String>()
    val text = answer.lineSequence().filter { line ->
      val id = citation.matchEntire(line.trim())?.groupValues?.get(1) ?: return@filter true
      if (ids.size < MaxMatches) ids.add(id)
      false
    }.joinToString("\n").trim()
    if (ids.isEmpty() || text.isEmpty()) return AskResponse(answer)

    val matches = coroutineScope {
      ids.map { id -> async { resolveMatch(id, text) } }.awaitAll().filterNotNull()
    }
    return AskResponse(text, matches)
  }

  private suspend fun resolveMatch(id: String, text: String): MatchPreview? = try {
    withTimeoutOrNull(PreviewTimeoutMillis) {
      matchDetails(id).getOrNull()?.verifiedPreview(id, text)
    }
  } catch (_: CancellationException) {
    currentCoroutineContext().ensureActive()
    null
  } catch (_: Exception) {
    null
  }
}

// A citation is a lookup hint. Only match details supply card content and the app chooses the route.
private fun MatchDetailsDto.verifiedPreview(matchId: String, text: String): MatchPreview? {
  if (id.isNotBlank() && id != matchId) return null
  if (teams.size != 2 || teams[0].name.equals(teams[1].name, ignoreCase = true)) return null
  if (teams.any { it.name.isBlank() }) return null
  val scores = parseMatchScore(score)
  val first = teams[0].preview(scores?.first)
  val second = teams[1].preview(scores?.second)
  if (!text.mentionsMatch(first, second)) return null
  return MatchPreview(
    id = matchId,
    event = event.name,
    eventId = event.id,
    series = event.stage.ifBlank { event.series }.takeUnless { it == event.name }.orEmpty(),
    time = event.date,
    status = event.status?.name.orEmpty().toMatchStatus(),
    team1 = first,
    team2 = second,
    currentMap = toCurrentMapModel(),
  )
}

private val seriesScore = Regex("""\b([0-5])\s*[-–—:]\s*([0-5])\b""")

private fun String.mentionsMatch(first: TeamPreview, second: TeamPreview): Boolean {
  val names = listOf(first, second).map { team ->
    Regex("""(?<![\p{L}\p{N}])${Regex.escape(team.name.trim())}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
  }
  return lineSequence().any { line ->
    if (!names.all { it.containsMatchIn(line) }) return@any false
    val scores = seriesScore.findAll(line)
    if (first.score == null || second.score == null) return@any scores.none()
    scores.none() || scores.any { score ->
      val (a, b) = score.destructured
      (a.toInt() == first.score && b.toInt() == second.score) ||
        (a.toInt() == second.score && b.toInt() == first.score)
    }
  }
}

private fun TeamDto.preview(points: Long?) = TeamPreview(id, name, region, img, points?.toInt() ?: score, winner)
