/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

private val widgetJson = Json { ignoreUnknownKeys = true }
private val reference = Instant.parse("2026-10-20T12:00:00Z")

internal fun widgetEventFixture(id: String): EventData =
  widgetJson.decodeFromString<EventWidgetResponse>(readWidgetFixture("event-$id.json"))
    .content(id, emptySet(), reference, TimeZone.UTC)

internal class WidgetResponsesTest {
  @Test
  fun eventDatesAndStatusComeFromTheWidgetInsteadOfTheMatchWindow() {
    data class Case(val id: String, val title: String, val status: ReportedEventStatus, val start: String, val end: String)

    val cases = listOf(
      Case("2766", "Valorant Champions 2026", ReportedEventStatus.Completed, "2026-09-24", "2026-10-18"),
      Case("2977", "VCT 2026: Americas Stage 2", ReportedEventStatus.Completed, "2026-07-17", "2026-09-07"),
      Case("3122", "Project Blender 2026", ReportedEventStatus.Upcoming, "2026-10-03", "2026-12-21"),
      Case("3161", "Valorant Masters Seoul 2027", ReportedEventStatus.Unknown, "2027-02-20", "2027-03-03"),
    )
    for (case in cases) {
      val event = widgetEventFixture(case.id).event
      assertEquals(case.id, event.id)
      assertEquals(case.title, event.title)
      assertEquals(case.status, event.reportedStatus)
      assertEquals(EventDates(WidgetDay.parse(case.start), WidgetDay.parse(case.end)), event.dates)
    }
  }

  @Test
  fun eventKeepsFinalAndSharedPrizePositions() {
    val event = widgetEventFixture("2766")
    val final = event.matches.single { it.fixture.id == "754737" }
    assertEquals(Instant.parse("2026-10-18T06:00:00Z"), final.fixture.start)
    assertEquals("Grand Final", final.fixture.round)
    assertEquals("Playoffs", final.fixture.stage)
    assertEquals(WidgetScore(3, 1), assertIs<EventMatchPhase.Completed>(final.phase).score)
    assertEquals("6961", event.prizes.first().team.id)
    assertEquals("$1,000,000", event.prizes.first().amount)
    assertEquals(listOf("5th–6th", "5th–6th", "7th–8th", "7th–8th"), event.prizes.takeLast(4).map { it.position })
  }

  @Test
  fun groupRowsRetainScoresAndTeamLogos() {
    val groups = widgetEventFixture("2977").groups
    assertEquals(
      listOf("NRG", "LEVIATÁN", "MIBR", "Evil Geniuses", "ENVY", "FURIA"),
      groups.first().rows.map { it.team.name },
    )
    val row = groups.single { it.name == "Group Omega" }.rows.single { it.team.name == "Sentinels" }
    assertEquals("https://owcdn.net/img/62875027c8e06.png", row.team.logo)
    assertEquals(listOf(2, 3, 0, 0), listOf(row.wins, row.losses, row.ties, row.maps))
  }

  @Test
  fun unassignedFinalKeepsItsCalendarDayWithoutInventingAKickoff() {
    val event = widgetEventFixture("3122")
    val final = event.matches.single { it.fixture.id == "769163" }
    assertEquals(EventMatchPhase.Upcoming, final.phase)
    assertEquals("2026-10-24", final.fixture.floatingCalendarDay.toString())
    assertNull(final.fixture.start)
    assertEquals(emptyList(), final.fixture.participants.teams)
    assertEquals(emptyList(), event.prizes)
    assertNull(widgetEventFixture("3161").event.prizePool)
  }

  @Test
  fun invalidIdentityAndMalformedWidgetFieldsFailBeforeCaching() {
    for (name in listOf("", "  ", "TBD", "-")) {
      assertFailsWith<IllegalArgumentException> { TeamWidgetResponse("2", name).content("2") }
      assertFailsWith<IllegalArgumentException> {
        EventWidgetResponse("2", name, status = "ongoing").content("2", emptySet(), reference, TimeZone.UTC)
      }
    }
    assertFailsWith<SerializationException> {
      widgetJson.decodeFromString<TeamWidgetResponse>("""{"team_id":"2","name":"Team","recent":{}}""")
    }
    assertFailsWith<SerializationException> {
      widgetJson.decodeFromString<EventWidgetResponse>("""{"event_id":"2","name":"Event","status":"ongoing","live":[{}]}""")
    }
  }
}
