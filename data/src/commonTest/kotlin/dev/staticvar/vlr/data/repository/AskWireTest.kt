/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.data.repository

import dev.staticvar.vlr.data.mapper.decodeAskResponse
import dev.staticvar.vlr.data.readFixture
import dev.staticvar.vlr.domain.model.AskCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskWireTest {
  @Test
  fun structuredResponseRetainsMatchAndEntityLinks() {
    val result = decodeAskResponse(readFixture("ask_structured.json"))
    assertEquals("structured", result.kind)
    assertEquals(2, result.messages.size)
    val match = assertIs<AskCard.Match>(result.data["r1"])
    assertEquals("2026-10-16T06:00:00Z", match.preview.time)
    assertEquals(13, match.maps.single().left)
    assertEquals(1, assertIs<AskCard.Team>(result.data["r2"]).regionRank)
    assertEquals("2059", assertIs<AskCard.Player>(result.data["r3"]).team?.id)
    assertEquals("2766", assertIs<AskCard.Event>(result.data["r4"]).event.id)
    assertEquals("33902", assertIs<AskCard.Roster>(result.data["r5"]).players.single().id)
  }

  @Test
  fun generativeResponsePreservesMetricScopeAndScores() {
    val result = decodeAskResponse(readFixture("ask_generative.json"))
    assertEquals("generative", result.kind)
    assertTrue(result.answerContainsSpoilers)
    assertEquals(1523.2, assertIs<AskCard.Rankings>(result.data["r1"]).rows.single().rating)
    assertEquals(-2, assertIs<AskCard.Standings>(result.data["r2"]).rows.single().mapDiff)
    val history = assertIs<AskCard.HeadToHead>(result.data["r3"])
    assertEquals(0.32, history.probability)
    assertEquals(2, history.matches.single().preview.team2.score)
    assertEquals(2, assertIs<AskCard.PlayerStats>(result.data["r4"]).rows.single().firstKills)
    val comparison = assertIs<AskCard.Comparison>(result.data["r5"])
    assertEquals("Summit", comparison.groups.single().name)
    assertEquals(26.0, comparison.groups.single().metrics.single().right)
    assertTrue(result.data.values.all { it.spoiler })
  }

  @Test
  fun rejectedCardStillProtectsTheFallbackAnswer() {
    val cards = listOf(
      """{"type":"match","spoiler":true,"status":"upcoming","id":"invalid link"}""",
      """{"type":"match","id":"bad id","status":"completed","event":{"name":"Open"},
          "team1":{"name":"Red","score":2},"team2":{"name":"Blue","score":1}}""",
      """{"type":"match","status":"final","spoiler":false}""",
      """{"type":"match","status":"upcoming","team2":{"score":0}}""",
      """{"type":"match","status":"upcoming","current_map":{"name":"Lotus"}}""",
      """{"type":"match","status":"upcoming","maps":[{"name":"Bind","left":13}]}""",
      """{"type":"match","status":"upcoming","maps":{"name":"Bind","left":13,"right":7}}""",
      """{"type":"unknown","maps":[{"name":"Bind","left":13,"right":7}]}""",
      """{"current_map":{"name":"Lotus","left":7,"right":5}}""",
      """{"maps":{"name":"Bind","left":13}}""",
      """{"type":"unknown","matches":[{"status":"upcoming","team1":{"score":2}}]}""",
      """{"type":"team","team":{"name":"Red"},"wins":2}""",
      """{"type":"rankings","rows":[]}""",
      """{"rows":[{"player":{"name":"A"},"kills":21}]}""",
      """{"type":"unknown","groups":[{"name":"Bind","metrics":[{"key":"acs","left":210,"right":198}]}]}""",
      """{"type":"unknown","rows":{"rank":1}}""",
      """{"groups":"invalid"}""",
      """{"won":0}""",
      """{"type":"unknown","lost":2}""",
      """{"type":"unknown","probability":0.7}""",
      """{"type":"unknown","kills":21}""",
      """{"name":"Lotus","left":0,"right":null}""",
      """{"key":"rating","right":1.25}""",
      """{"key":"kills","left":10,"right":26}""",
      """{"type":"head_to_head","matches":[{"status":"completed","team1":{"score":2}}]}""",
      """{"type":"head_to_head","played":1,"won":2,"matches":[{"id":"7","spoiler":true}]}""",
    )
    for (card in cards) {
      val response = decodeAskResponse(
        """{"answer":"Red won.","answer_contains_spoilers":false,"kind":"structured","data":{"r1":$card}}""",
      )
      assertTrue(response.data.isEmpty())
      assertTrue(response.answerContainsSpoilers, card)
    }
  }

  @Test
  fun unexpectedDataCannotExposeResultsButEmptyDataDoesNotHideProse() {
    fun fallback(data: String) = decodeAskResponse(
      """{"answer":"Answer","kind":"structured","answer_contains_spoilers":false,"data":$data}""",
    )
    val result = fallback("""[{"type":"match","status":"completed","team1":{"score":2},"team2":{"score":1}}]""")
    assertTrue(result.data.isEmpty())
    assertTrue(result.answerContainsSpoilers)
    for (empty in listOf("null", "{}", "[]")) {
      assertFalse(fallback(empty).answerContainsSpoilers, empty)
    }
    assertFalse(decodeAskResponse("""{"answer":"Answer"}""").answerContainsSpoilers)
  }

  @Test
  fun rejectedUpcomingMatchWithoutResultsKeepsTheScheduleVisible() {
    val response = decodeAskResponse(
      """
        {"answer":"Tomorrow.","kind":"structured","data":{
          "r1":{"type":"match","id":"bad id","status":"TBD","team1":{"score":null},"maps":[],"current_map":null},
          "r2":{"type":"team","team":{"name":"Red"},"wins":null},
          "r3":{"type":"unknown","maps":[],"current_map":null,"rows":[],"groups":null,"won":null},
          "r4":{"rows":null,"groups":[],"lost":null,"probability":null},
          "r5":{"left":{"id":"1","name":"Red"},"right":{"id":"2","name":"Blue"}},
          "r6":{"name":"Lotus","left":null,"right":null}
        }}
      """.trimIndent(),
    )
    assertTrue(response.data.isEmpty())
    assertFalse(response.answerContainsSpoilers)
  }

  @Test
  fun malformedOptionalLinksDoNotRemoveNamesOrScores() {
    val result = decodeAskResponse(
      """
        {"answer":"Red won.","kind":"structured","data":{
          "r1":{"type":"match","id":"7","status":"completed","event":{"name":"Open","id":true},
            "team1":{"name":"Red","score":2,"img":{},"id":123},"team2":{"name":"Blue","score":1}},
          "r2":{"type":"player","player":{"id":"5","name":"A","img":[]}},
          "r3":{"type":"roster","team":{"name":"Red"},"players":[{"name":"A","id":{}}],"match_id":7},
          "r4":{"type":"player","player":{"id":5,"name":"B"}}
        }}
      """.trimIndent(),
    )
    val match = assertIs<AskCard.Match>(result.data["r1"]).preview
    assertEquals("", match.eventId)
    assertEquals("Red", match.team1.name)
    assertEquals(2, match.team1.score)
    assertNull(match.team1.id)
    assertEquals("", match.team1.img)
    assertNull(assertIs<AskCard.Player>(result.data["r2"]).player.img)
    val roster = assertIs<AskCard.Roster>(result.data["r3"])
    assertNull(roster.matchId)
    assertNull(roster.players.single().id)
    assertNull(result.data["r4"])
  }

  @Test
  fun dropsImagesOutsideTheApprovedOrigins() {
    val origins = listOf(
      "http://owcdn.net", "https://img.example", "https://owcdn.net.example", "https://owcdn.net:444",
      "https://owcdn.net@example.org", "https://user@owcdn.net", "https://127.0.0.1",
    )
    for (origin in origins) {
      val response = decodeAskResponse(
        """
          {"answer":"Red","kind":"structured","data":{
            "r1":{"type":"team","team":{"id":"1","name":"Red","img":"$origin/img/red.png"}}
          }}
        """.trimIndent(),
      )
      assertNull(assertIs<AskCard.Team>(response.data["r1"]).team.img, origin)
    }
  }

  @Test
  fun playerProfilesAndStatsSurviveAnInvalidTeam() {
    val result = decodeAskResponse(
      """
        {"answer":"Match stats.","kind":"structured","data":{
          "r1":{"type":"player_stats","scope":"Final","player":{"name":"A"},
            "team":{"id":"42","name":"Red","img":"https://www.vlr.gg/img/red.png"},"rows":[{"map":"Lotus","kills":7}]},
          "r2":{"type":"player_stats","scope":"Final","player":{"name":"B"},
            "team":{"id":"43"},"rows":[{"map":"Lotus","kills":9}]},
          "r3":{"type":"player","player":{"id":"5","name":"B"},"team":{"name":" "}}
        }}
      """.trimIndent(),
    )
    val team = assertIs<AskCard.PlayerStats>(result.data["r1"]).team
    assertEquals("42", team?.id)
    assertEquals("https://www.vlr.gg/img/red.png", team?.img)
    val other = assertIs<AskCard.PlayerStats>(result.data["r2"])
    assertNull(other.team)
    assertEquals(9, other.rows.single().kills)
    val profile = assertIs<AskCard.Player>(result.data["r3"])
    assertEquals("5", profile.player.id)
    assertNull(profile.team)
  }

  @Test
  fun keepsTheTallyAndUsableMapScoresWhenAnEncounterIsIncomplete() {
    val result = decodeAskResponse(
      """
        {"answer":"A leads.","kind":"structured","data":{
          "r1":{"type":"head_to_head","left":{"name":"A"},"right":{"name":"B"},"scope":"All",
            "played":3,"won":2,"lost":1,"unscored":0,"matches":[
              {"id":"11","event":{"name":"Open"}},
              {"id":"12","event":{"name":"Open"},"status":"completed","team1":{"name":"A"},"team2":{"name":"B"},
                "date":"2026-01-10","time":"2026-01-10T10:00:00Z"},
              {"id":"13","event":{"name":"Open"},"status":"completed","team1":{"name":"A"},"team2":{"name":"B"},
                "maps":[null,{"name":"Haven","left":-1},{"name":"Lotus","left":13,"right":7}]}
            ]},
          "r2":{"type":"head_to_head","left":{"name":"A"},"right":{"name":"B"},"scope":"All",
            "played":3,"won":2,"lost":2,"unscored":0}
        }}
      """.trimIndent(),
    )
    val history = assertIs<AskCard.HeadToHead>(result.data["r1"])
    assertEquals(3, history.played)
    assertEquals(2, history.won)
    val match = history.matches.single()
    assertEquals("13", match.preview.id)
    assertEquals("Lotus", match.maps.single().name)
    assertNull(result.data["r2"])
  }

  @Test
  fun keepsKnownComparisonMetricsAndDropsEmptyGroups() {
    val result = decodeAskResponse(
      """
        {"answer":"Compare A and B.","kind":"generative","data":{
          "r1":{"type":"comparison","subject":"player","left":{"name":"A"},"right":{"name":"B"},
            "left_team":{"id":"1"},"right_team":{"name":"Blue","id":"2"},
            "scope":"Final","groups":[
              {"name":"Haven","metrics":[{"key":"future","left":2,"right":3}]},
              {"name":"Lotus","metrics":[{"key":"kd","left":2,"right":3},
                {"key":"acs","left":"unknown"},{"key":"kills","left":19,"right":15}]}
            ]}
        }}
      """.trimIndent(),
    )
    val comparison = assertIs<AskCard.Comparison>(result.data["r1"])
    assertNull(comparison.leftTeam)
    assertEquals("2", comparison.rightTeam?.id)
    val group = comparison.groups.single()
    assertEquals("Lotus", group.name)
    assertEquals("kills", group.metrics.single().key)
  }

  @Test
  fun capsValidRowsInOrderAndTreatsBlankEventFieldsAsAbsent() {
    val teams = listOf(
      "G2 Esports", "NRG", "LEVIATÁN", "100 Thieves", "LOUD", "FURIA", "MIBR", "KRÜ Esports",
      "Sentinels", "ENVY", "Cloud9", "Evil Geniuses",
    )
    val circuit = teams.mapIndexed { index, team ->
      """{"team":{"name":"$team"},"rank":${index + 1}}"""
    }.joinToString(",")
    val rows = (1..51).joinToString(",") { """{"team":{"name":"Team $it"},"rank":$it}""" }
    val result = decodeAskResponse(
      """
        {"answer":"League standings.","kind":"structured","data":{
          "r1":{"type":"standings","scope":"2026 · Americas Points","event":42,"rows":[$circuit]},
          "r2":{"type":"event","event":{"id":"12","name":"League","tag":" "},"subtitle":"","location":"  "},
          "r3":{"type":"roster","team":{"name":"A"},"players":[null,{"name":" "}]},
          "r4":{"type":"player_stats","scope":"Lotus","rows":[{},{"player":{"name":"B"},"kills":0}]},
          "r5":{"type":"rankings","scope":"World","rows":[{},{"team":{"name":"A"},"rank":0},$rows]},
          "r6":{"type":"standings","scope":"League","rows":[{},{"team":{"name":"A"},"rank":0},$rows]}
        }}
      """.trimIndent(),
    )
    val standings = assertIs<AskCard.Standings>(result.data["r1"])
    assertNull(standings.event)
    assertEquals(teams, standings.rows.map { it.team.name })
    assertEquals((1..50).toList(), assertIs<AskCard.Rankings>(result.data["r5"]).rows.map { it.rank })
    assertEquals((1..50).toList(), assertIs<AskCard.Standings>(result.data["r6"]).rows.map { it.rank })
    val event = assertIs<AskCard.Event>(result.data["r2"])
    assertNull(event.event.tag)
    assertNull(event.subtitle)
    assertNull(event.location)
    assertNull(result.data["r3"])
    assertEquals(0, assertIs<AskCard.PlayerStats>(result.data["r4"]).rows.single().kills)
  }
}
