/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlin.test.Test
import kotlin.test.assertEquals

internal class WidgetSeriesRulesTest {
  private val locale = EnglishWidgetLocale()
  private val match = WidgetMatchResponse(
    status = "live",
    teams = listOf(WidgetSideResponse("2", "Sentinels", "SEN"), WidgetSideResponse("1", "FNATIC", "FNC")),
  )

  @Test
  fun `format uses supported best of lengths only`() {
    for ((count, label) in listOf(1 to "Bo1", 3 to "Bo3", 5 to "Bo5", 2 to null, null to null)) {
      assertEquals(label, match.copy(bestOf = count).format?.label)
    }
  }

  @Test
  fun `map order scores winners and picks reflect the selected side`() {
    val series = match.copy(
      maps = listOf(
        WidgetMapResponse(3, "Ascent", "live", listOf(7, 5)),
        WidgetMapResponse(1, "Haven", "completed", listOf(13, 8), winner = 0, pickedBy = 0),
        WidgetMapResponse(2, "Lotus", "completed", listOf(9, 13), winner = 1, pickedBy = 1),
        WidgetMapResponse(4, "Split", "upcoming", listOf(0, 0), decider = true),
      ),
    )
    assertEquals(
      listOf(
        WidgetMap("Haven", WidgetMapPick.Team("SEN"), WidgetMapStatus.Won, WidgetScore(13, 8)),
        WidgetMap("Lotus", WidgetMapPick.Opponent("FNC"), WidgetMapStatus.Lost, WidgetScore(9, 13)),
        WidgetMap("Ascent", WidgetMapPick.Unknown, WidgetMapStatus.Live, WidgetScore(7, 5)),
        WidgetMap("Split", WidgetMapPick.Decider, WidgetMapStatus.Next, null),
      ),
      series.mapsFor(0),
    )
    assertEquals(
      listOf(
        WidgetMap("Haven", WidgetMapPick.Opponent("SEN"), WidgetMapStatus.Lost, WidgetScore(8, 13)),
        WidgetMap("Lotus", WidgetMapPick.Team("FNC"), WidgetMapStatus.Won, WidgetScore(13, 9)),
        WidgetMap("Ascent", WidgetMapPick.Unknown, WidgetMapStatus.Live, WidgetScore(5, 7)),
        WidgetMap("Split", WidgetMapPick.Decider, WidgetMapStatus.Next, null),
      ),
      series.mapsFor(1),
    )
  }

  @Test
  fun `only completed maps infer missing winners from unequal scores`() {
    val series = match.copy(
      maps = listOf(
        WidgetMapResponse(1, "Haven", "completed", listOf(15, 13)),
        WidgetMapResponse(2, "Split", "completed", listOf(13, 13)),
        WidgetMapResponse(3, "Lotus", "completed", listOf(null, 13)),
        WidgetMapResponse(4, "Sunset", "live", listOf(13, 11)),
        WidgetMapResponse(5, "Abyss", "unknown", listOf(13, 11)),
      ),
    )
    assertEquals(
      listOf(
        WidgetMap("Haven", WidgetMapPick.Unknown, WidgetMapStatus.Lost, WidgetScore(13, 15)),
        WidgetMap("Sunset", WidgetMapPick.Unknown, WidgetMapStatus.Live, WidgetScore(11, 13)),
      ),
      series.mapsFor(1),
    )
  }

  @Test
  fun `incomplete scores retain explicit winners and live status`() {
    for (scores in listOf(emptyList(), listOf(7), listOf(7, null), listOf(null, 5), listOf(-1, 5))) {
      val series = match.copy(
        teams = listOf(WidgetSideResponse(name = "Sentinels"), WidgetSideResponse()),
        maps = listOf(
          WidgetMapResponse(1, "Haven", "completed", scores, winner = 0, pickedBy = 0),
          WidgetMapResponse(2, "Lotus", "live", scores, pickedBy = 1),
        ),
      )
      val maps = series.mapsFor(0)
      assertEquals(WidgetMap("Haven", WidgetMapPick.Team("Sentinels"), WidgetMapStatus.Won, null), maps.first())
      assertEquals(WidgetMap("Lotus", WidgetMapPick.Unknown, WidgetMapStatus.Live, null), maps.last())
      assertEquals("Playing now", WidgetSeriesRules.mapSubtitle(maps.last(), locale))
    }
  }

  @Test
  fun `pills keep finished and live maps plus only the first next map`() {
    val maps = listOf(
      map("Ascent", WidgetMapStatus.Won, WidgetScore(13, 10)),
      map("Haven", WidgetMapStatus.Next),
      map("Icebox", WidgetMapStatus.Lost, WidgetScore(8, 13)),
      map("Split", WidgetMapStatus.Live, WidgetScore(7, 5)),
      map("Lotus", WidgetMapStatus.Next),
    )
    assertEquals(listOf("Ascent", "Haven", "Icebox", "Split"), WidgetSeriesRules.visibleMaps(maps).map { it.name })
    assertEquals(
      listOf(
        WidgetMapPill("13–10", WidgetMapStatus.Won),
        WidgetMapPill("Haven next", WidgetMapStatus.Next),
        WidgetMapPill("8–13", WidgetMapStatus.Lost),
        WidgetMapPill("Split 7–5", WidgetMapStatus.Live),
      ),
      WidgetSeriesRules.pills(maps, locale),
    )
  }

  @Test
  fun `up to three visible pills keep map names and a Bo5 decider keeps all five`() {
    val maps = listOf(
      map("Ascent", WidgetMapStatus.Won, WidgetScore(13, 9)),
      map("Sunset", WidgetMapStatus.Lost, WidgetScore(9, 13)),
      map("Haven", WidgetMapStatus.Won, WidgetScore(13, 9)),
      map("Lotus", WidgetMapStatus.Lost, WidgetScore(9, 13)),
      map("Split", WidgetMapStatus.Live, WidgetScore(6, 4)),
    )
    val cases = listOf(
      1 to listOf("Ascent 13–9"),
      2 to listOf("Ascent 13–9", "Sunset 9–13"),
      3 to listOf("Ascent 13–9", "Sunset 9–13", "Haven 13–9"),
      5 to listOf("13–9", "9–13", "13–9", "9–13", "Split 6–4"),
    )
    for ((count, expected) in cases) {
      assertEquals(expected, WidgetSeriesRules.pills(maps.take(count), locale).map { it.text })
    }
  }

  @Test
  fun `pills use a dash for missing scores and translated next text`() {
    data class Case(val status: WidgetMapStatus, val compact: Boolean, val expected: String)
    val cases = listOf(
      Case(WidgetMapStatus.Won, false, "Haven –"),
      Case(WidgetMapStatus.Lost, true, "–"),
      Case(WidgetMapStatus.Live, true, "Haven –"),
      Case(WidgetMapStatus.Next, false, "Haven next"),
      Case(WidgetMapStatus.Next, true, "Haven next"),
    )
    for (case in cases) {
      assertEquals(case.expected, WidgetSeriesRules.pillText(map("Haven", case.status), case.compact, locale))
    }
  }

  @Test
  fun `map rows compose pick and status text and reserve Next for upcoming maps`() {
    val cases = listOf(
      map("Haven", WidgetMapStatus.Won, WidgetScore(13, 8)).copy(pick = WidgetMapPick.Team("SEN")) to "SEN pick · Won",
      map("Haven", WidgetMapStatus.Lost, WidgetScore(9, 13)).copy(pick = WidgetMapPick.Opponent("FNC")) to
        "FNC pick · Lost",
      map("Haven", WidgetMapStatus.Live, WidgetScore(7, 5)) to "Decider · Playing now",
      map("Haven", WidgetMapStatus.Next) to "Decider · Next",
    )
    for ((map, expected) in cases) {
      assertEquals(expected, WidgetSeriesRules.mapSubtitle(map, locale))
    }
    assertEquals("13–8", WidgetSeriesRules.mapScoreText(cases.first().first, locale))
    for (status in listOf(WidgetMapStatus.Live, WidgetMapStatus.Won, WidgetMapStatus.Lost)) {
      assertEquals("–", WidgetSeriesRules.mapScoreText(map("Haven", status), locale))
    }
    assertEquals("Next", WidgetSeriesRules.mapScoreText(cases.last().first, locale))
  }

  private fun map(name: String, status: WidgetMapStatus, score: WidgetScore? = null): WidgetMap =
    WidgetMap(name, WidgetMapPick.Decider, status, score)
}
