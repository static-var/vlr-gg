/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.model.protocol.A2uiUpdateDataModelMessage
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.MatchStatus
import dev.staticvar.vlr.domain.model.TeamPreview

// Snapshot from remote-source/src/commonTest/resources/match_754736.json.
internal val demoMatch = MatchPreview(
  id = "754736",
  event = "Valorant Champions 2026",
  series = "Playoffs · Upper Final",
  status = MatchStatus.COMPLETED,
  team1 = TeamPreview("2059", "Team Vitality", "", "https://owcdn.net/img/6466d79e1ed40.png", 1, false),
  team2 = TeamPreview("6961", "LOUD", "", "https://owcdn.net/img/62bbec8dc1b9f.png", 2, true),
  time = "2026-10-16T06:00:00Z",
  eventId = "2766",
)

internal const val DemoSurface = "upper-final"

internal val demoStats = mapOf(
  "Lotus" to mapOf(
    "kills" to listOf(16, 15), "openers" to listOf(5, 4), "acs" to listOf(217, 207),
    "note" to "Both played Chamber. Sayonara edged lukxo by one kill and one opening kill.",
  ),
  "Summit" to mapOf(
    "kills" to listOf(10, 26), "openers" to listOf(2, 5), "acs" to listOf(172, 386),
    "note" to "lukxo’s 16 extra kills on Summit made up the full series gap.",
  ),
  "Haven" to mapOf(
    "kills" to listOf(22, 23), "openers" to listOf(2, 7), "acs" to listOf(244, 279),
    "note" to "Only one kill separated them, but lukxo took seven opening kills to Sayonara’s two.",
  ),
)

internal fun demoMapUpdate(map: String): A2uiUpdateDataModelMessage? = demoStats[map]?.let {
  A2uiUpdateDataModelMessage(DemoSurface, "/map", it + ("name" to map))
}

// These local messages stand in for the two responses from an A2UI server.
internal val recapMessage = A2uiMessageParser().parse(
  """
  {"version":"v0.9","updateComponents":{"surfaceId":"upper-final","components":[
    {"id":"root","component":"Answer","children":["question","match","sides","lotus","summit","haven","note","follow"],"fallback":"Team Vitality 1–2 LOUD"},
    {"id":"question","component":"Question","text":"How did LOUD beat Vitality?"},
    {"id":"match","component":"MatchPreview","matchId":"754736"},
    {"id":"sides","component":"Sides","left":"Team Vitality","right":"LOUD","label":"Rounds"},
    {"id":"lotus","component":"SplitStat","label":"Lotus","left":13,"right":8},
    {"id":"summit","component":"SplitStat","label":"Summit","left":5,"right":13},
    {"id":"haven","component":"SplitStat","label":"Haven","left":11,"right":13},
    {"id":"note","component":"Insight","text":"LOUD lost Lotus, won all six rounds after halftime on Summit, then took five of the last six rounds on Haven."},
    {"id":"follow","component":"FollowUp","label":"Compare Sayonara and lukxo","action":{"event":{"name":"compare"}}}
  ]}}
  """.trimIndent(),
)

internal val compareMessage = A2uiMessageParser().parse(
  """
  {"version":"v0.9","updateComponents":{"surfaceId":"upper-final","components":[
    {"id":"root","component":"Answer","children":["question","players","maps","kills","openers","acs","note","follow"],"fallback":"Sayonara vs lukxo"},
    {"id":"question","component":"Question","text":"Who had the edge on each map?"},
    {"id":"players","component":"Pair","children":["say","luk"]},
    {"id":"say","component":"Player","playerId":"33902"},
    {"id":"luk","component":"Player","playerId":"28716"},
    {"id":"maps","component":"MapPicker","selected":{"path":"/map/name"}},
    {"id":"kills","component":"SplitStat","label":"Kills","left":{"path":"/map/kills/0"},"right":{"path":"/map/kills/1"}},
    {"id":"openers","component":"SplitStat","label":"First kills","left":{"path":"/map/openers/0"},"right":{"path":"/map/openers/1"}},
    {"id":"acs","component":"SplitStat","label":"Avg. combat score","left":{"path":"/map/acs/0"},"right":{"path":"/map/acs/1"}},
    {"id":"note","component":"Insight","text":{"path":"/map/note"}},
    {"id":"follow","component":"FollowUp","label":"Show match recap","action":{"event":{"name":"recap"}}}
  ]}}
  """.trimIndent(),
)
