/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.android.widget

import androidx.test.platform.app.InstrumentationRegistry
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.model.MatchStatus
import dev.staticvar.vlr.domain.model.TeamPreview
import dev.staticvar.vlr.shared.widget.FavoriteMatchState
import dev.staticvar.vlr.shared.widget.UpcomingMatchesSnapshot
import dev.staticvar.vlr.shared.widget.UpcomingWidgetMatch
import dev.staticvar.vlr.shared.widget.WidgetFavorites
import dev.staticvar.vlr.shared.widget.WidgetTheme
import dev.staticvar.vlr.shared.widget.favoriteMatchState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.mp.KoinPlatform

class WidgetSnapshotTest {
  private val json: Json = KoinPlatform.getKoin().get()

  @Test
  fun favoritePayloadUsesSharedFieldsAndTheme() {
    val snapshot = requireNotNull(parseWidgetSnapshot(
      """
      {
        "savedAtEpochMillis": 1000,
        "clientId": "test-client",
        "hasFavorites": true,
        "spoilersHidden": true,
        "matches": [{
          "id": "101", "event": "VCT Pacific", "team1": "Paper Rex", "team2": "Team Liquid",
          "startTimeEpochMillis": 1900000000000, "status": "live", "score1": 1, "score2": 2,
          "format": "BO3", "stage": "Playoffs", "futureField": "ignored"
        }],
        "theme": {
          "background": 4278190080, "surface": 4279308561, "accent": 4286332928,
          "content": 4294967295, "secondary": 4289374890, "border": 4281545523,
          "monospace": true, "futureColor": 12
        },
        "favorites": {"matchIds": ["101"]},
        "futureField": {"nested": true}
      }
      """.trimIndent(),
      json,
    ))
    assertEquals(1000L, snapshot.savedAtEpochMillis)
    assertTrue(snapshot.hasFavorites)
    assertTrue(snapshot.spoilersHidden)
    assertEquals(
      WidgetMatch("101", "VCT Pacific", "Paper Rex", "Team Liquid", 1900000000000L,
        WidgetMatchStatus.LIVE, 1, 2, "BO3", "Playoffs"),
      snapshot.matches.single(),
    )
    assertEquals(WidgetColors(4278190080L, 4279308561L, 4286332928L, 4294967295L,
      4289374890L, 4281545523L, true), snapshot.theme)
  }

  @Test
  fun fullPayloadKeepsResultsAndTeamFields() {
    val snapshot = requireNotNull(parseUpcomingMatchesSnapshot(
      """
      {
        "savedAtEpochMillis": 1000, "hasFavorites": true, "spoilersHidden": false,
        "matches": [{"id": "102", "event": "VCT", "team1": "Sentinels", "team2": "LOUD", "team1Id": "2"}],
        "results": [{
          "id": "101", "event": "VCT", "team1": "Paper Rex", "team2": "Team Liquid",
          "startTimeEpochMillis": 900, "status": "COMPLETED", "score1": 2, "score2": 1, "format": "BO3",
          "team1Id": "624", "team2Id": "474", "team1Logo": "https://owcdn.net/prx.png", "futureField": 1
        }],
        "theme": {"background": 1, "surface": 2, "accent": 3, "content": 4, "secondary": 5, "border": 6, "monospace": false}
      }
      """.trimIndent(),
      json,
    ))
    assertEquals(
      UpcomingWidgetMatch(
        id = "101", event = "VCT", team1 = "Paper Rex", team2 = "Team Liquid", startTimeEpochMillis = 900,
        status = "COMPLETED", score1 = 2, score2 = 1, format = "BO3",
        team1Id = "624", team2Id = "474", team1Logo = "https://owcdn.net/prx.png",
      ),
      snapshot.results.single(),
    )
    assertEquals(listOf("2" to null), snapshot.matches.map { it.team1Id to it.team2Logo })
    assertNull(parseUpcomingMatchesSnapshot("""{"savedAtEpochMillis":1000,"matches":[],"theme":null}""", json))
  }

  @Test
  fun legacyPayloadKeepsOptionalDefaultsAndUnknownStatus() {
    val snapshot = requireNotNull(parseWidgetSnapshot(
      """
      {"savedAtEpochMillis":1000,"matches":[
        {"id":"101","event":"VCT","team1":"A","team2":"B"},
        {"id":"102","event":"VCT","team1":"C","team2":"D",
         "status":"POSTPONED","startTimeEpochMillis":null,"score1":null,"score2":null}
      ],"theme":null}
      """.trimIndent(),
      json,
    ))
    assertFalse(snapshot.hasFavorites)
    assertFalse(snapshot.spoilersHidden)
    assertEquals(WidgetColors.Default, snapshot.theme)
    assertEquals(listOf(WidgetMatchStatus.UPCOMING, WidgetMatchStatus.OTHER), snapshot.matches.map { it.status })
    snapshot.matches.forEach { match ->
      assertNull(match.startTimeEpochMillis)
      assertNull(match.score1)
      assertNull(match.score2)
      assertEquals("", match.format)
      assertEquals("", match.stage)
    }
  }

  @Test
  fun malformedRequiredFieldsInvalidateSnapshot() {
    val payloads = listOf(
      "not json",
      "[]",
      """{"matches":[]}""",
      """{"savedAtEpochMillis":1000}""",
      """{"savedAtEpochMillis":1000,"matches":{}}""",
      """{"savedAtEpochMillis":1000,"matches":[null]}""",
      """{"savedAtEpochMillis":1000,"matches":[{"id":"101","event":"VCT","team1":"A"}]}""",
      """{"savedAtEpochMillis":1000,"matches":[{"id":{},"event":"VCT","team1":"A","team2":"B"}]}""",
      """{"savedAtEpochMillis":1000,"matches":[],"theme":{"background":1}}""",
    )
    payloads.forEach { payload -> assertNull(payload, parseWidgetSnapshot(payload, json)) }
    assertNotNull(parseWidgetSnapshot("""{"savedAtEpochMillis":1000,"matches":[]}""", json))
  }

  @Test
  fun legacyWriterFiltersSortsAndReplacesSnapshotWithHiddenScores() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = context.getFileStreamPath("all_matches_widget.json")
    val previous = file.takeIf { it.exists() }?.readBytes()
    try {
      val matches = listOf(
        match("upcoming", MatchStatus.UPCOMING, "2030-01-01T00:00:00Z"),
        match("completed", MatchStatus.COMPLETED, null),
        match("live", MatchStatus.LIVE, "invalid-time"),
      )
      LegacyMatchSnapshotStore.write(context, matches, spoilersHidden = false, json)
      val root = json.parseToJsonElement(file.readText()).jsonObject
      assertEquals(setOf("savedAtEpochMillis", "spoilersHidden", "matches"), root.keys)
      assertEquals("false", root.getValue("spoilersHidden").jsonPrimitive.content)
      assertTrue(root.getValue("savedAtEpochMillis").jsonPrimitive.content.toLong() > 0)
      val rows = root.getValue("matches").jsonArray.map { it.jsonObject }
      assertEquals(listOf("live", "upcoming"), rows.map { it.getValue("id").jsonPrimitive.content })
      assertEquals("2", rows.first().getValue("score1").jsonPrimitive.content)
      assertEquals("1", rows.first().getValue("score2").jsonPrimitive.content)
      assertEquals("Playoffs", rows.first().getValue("stage").jsonPrimitive.content)
      val visible = requireNotNull(LegacyMatchSnapshotStore.read(context, json))
      assertEquals(WidgetMatchStatus.LIVE, visible.matches.first().status)
      assertNull(visible.matches.first().startTimeEpochMillis)
      assertEquals(1893456000000L, visible.matches.last().startTimeEpochMillis)
      assertEquals(WidgetColors.Default, visible.theme)
      assertFalse(visible.hasFavorites)

      LegacyMatchSnapshotStore.write(context, matches.take(1), spoilersHidden = true, json)
      val hidden = requireNotNull(LegacyMatchSnapshotStore.read(context, json))
      assertEquals(listOf("upcoming"), hidden.matches.map { it.id })
      assertTrue(hidden.spoilersHidden)
      assertNull(hidden.matches.single().score1)
      assertNull(hidden.matches.single().score2)
      val hiddenRow = json.parseToJsonElement(file.readText()).jsonObject.getValue("matches").jsonArray.single().jsonObject
      assertTrue(hiddenRow["score1"] == null || hiddenRow["score1"] == JsonNull)
      assertTrue(hiddenRow["score2"] == null || hiddenRow["score2"] == JsonNull)
    } finally {
      if (previous == null) file.delete() else file.writeBytes(previous)
    }
  }

  @Test
  fun foregroundWritesAndRefreshesPreserveIndependentFeeds() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now,
      clientId = "race-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11")),
      matches = emptyList(),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    val live = UpcomingWidgetMatch("101", "Cup", "A", "B", status = "LIVE", score1 = 1)
    val worker = source.copy(
      scheduleRefreshedAtEpochMillis = now,
      matches = listOf(live),
      matchCandidates = listOf(live),
      matchRefreshedAtEpochMillis = now,
      results = listOf(live.copy(id = "99", status = "COMPLETED")),
    )
    val foreground = source.copy(matches = listOf(live.copy(id = "103")))
    suspend fun write(value: UpcomingMatchesSnapshot) = WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(value))
    fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
    try {
      write(source)
      val before = requireNotNull(WidgetSnapshotStore.read(context))
      write(foreground)
      assertEquals(SnapshotReplaceResult.WRITTEN, WidgetSnapshotStore.replaceIfUnchanged(context, before, json.encodeToString(worker)))
      assertEquals(foreground.matches, read().matches)
      assertEquals(worker.matchCandidates, read().matchCandidates)
      write(source)
      assertEquals(worker.results, read().results)
      assertEquals(now, read().matchRefreshedAtEpochMillis)
      write(source.copy(spoilersHidden = true))
      assertNull(read().matchCandidates)
      assertTrue(read().results.isEmpty())
      assertEquals(SnapshotReplaceResult.STALE, WidgetSnapshotStore.replaceIfUnchanged(context, before, json.encodeToString(worker)))
      write(worker.copy(matchRefreshedAtEpochMillis = now - 3600000, scheduleRefreshedAtEpochMillis = now - 3600000))
      write(source)
      assertNull(read().matchCandidates)

      val metadata = source.copy(theme = source.theme.copy(monospace = true), savedAtEpochMillis = now + 1)
      write(metadata)
      val revision = WidgetSnapshotStore.revisions.value
      assertEquals(SnapshotReplaceResult.WRITTEN, WidgetSnapshotStore.replaceIfUnchanged(context, before, json.encodeToString(worker)))
      assertEquals(revision + 1, WidgetSnapshotStore.revisions.value)
      assertEquals(worker.matches, read().matches)
      assertEquals(worker.matchCandidates, read().matchCandidates)
      assertEquals(metadata.theme, read().theme)
      assertEquals(metadata.savedAtEpochMillis, read().savedAtEpochMillis)

      write(source.copy(spoilersHidden = true))
      val initial = source.copy(matches = listOf(live))
      write(initial)
      val finished = worker.copy(matches = emptyList(), matchCandidates = emptyList())
      val base = requireNotNull(WidgetSnapshotStore.read(context))
      assertEquals(SnapshotReplaceResult.WRITTEN, WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(finished)))
      write(initial.copy(theme = metadata.theme))
      assertTrue(read().matches.isEmpty())
      assertEquals(metadata.theme, read().theme)
      write(foreground)
      assertEquals(foreground.matches, read().matches)
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun upcomingRefreshTracksForegroundChangesIndependentlyOfDisplayedMatches() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val row = UpcomingWidgetMatch("201", "Cup", "A", "B", status = "LIVE")
    val first = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now - 2000,
      clientId = "schedule-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11")),
      matches = listOf(row),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    val second = first.copy(savedAtEpochMillis = now - 1000, matches = listOf(row.copy(id = "202")))
    fun stored() = requireNotNull(WidgetSnapshotStore.read(context))
    fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(stored())
    suspend fun write(value: UpcomingMatchesSnapshot) = WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(value))
    try {
      write(first)
      val refreshed = second.copy(scheduleRefreshedAtEpochMillis = now - 1000)
      val result = WidgetSnapshotStore.replaceIfUnchanged(context, stored(), json.encodeToString(refreshed))
      assertEquals(SnapshotReplaceResult.WRITTEN, result)
      write(first.copy(theme = first.theme.copy(monospace = true)))
      assertEquals(second.matches, read().matches)
      assertTrue(read().theme.monospace)
      assertNull(read().matchCandidates)
      val before = stored()
      write(second)
      val third = second.copy(
        scheduleRefreshedAtEpochMillis = now,
        savedAtEpochMillis = now,
        matches = listOf(row.copy(id = "203")),
        matchCandidates = emptyList(),
        matchRefreshedAtEpochMillis = now,
      )
      assertEquals(SnapshotReplaceResult.WRITTEN, WidgetSnapshotStore.replaceIfUnchanged(context, before, json.encodeToString(third)))
      assertEquals(second.matches, read().matches)
      assertEquals(third.matchCandidates, read().matchCandidates)
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun overlappingWorkerCanUpdateMatchFeedWithoutRestoringStaleUpcomingRows() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val live = UpcomingWidgetMatch("301", "Cup", "A", "B", status = "LIVE")
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now - 2000,
      clientId = "overlap-test",
      scheduleRefreshedAtEpochMillis = now - 3000,
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11")),
      matches = listOf(live),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    try {
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(source))
      val base = requireNotNull(WidgetSnapshotStore.read(context))
      val fresh = source.copy(
        savedAtEpochMillis = now - 1000,
        scheduleRefreshedAtEpochMillis = now - 1500,
        matches = emptyList(),
      )
      val fallback = source.copy(
        savedAtEpochMillis = now,
        matchCandidates = listOf(live.copy(id = "302")),
        matchRefreshedAtEpochMillis = now,
      )
      suspend fun commit(value: UpcomingMatchesSnapshot) =
        WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(value))
      fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
      fun checkMerged() {
        val merged = read()
        assertEquals(fresh.matches, merged.matches)
        assertEquals(fresh.scheduleRefreshedAtEpochMillis, merged.scheduleRefreshedAtEpochMillis)
        assertEquals(fallback.matchCandidates, merged.matchCandidates)
      }
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fresh))
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fallback))
      checkMerged()
      val late = source.copy(savedAtEpochMillis = now, scheduleRefreshedAtEpochMillis = now)
      assertEquals(SnapshotReplaceResult.STALE, commit(late))

      file.writeText(base)
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fallback))
      assertEquals(source.scheduleRefreshedAtEpochMillis, read().scheduleRefreshedAtEpochMillis)
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fresh))
      checkMerged()
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun themeWritesKeepFallbackCompletionsWithoutBlockingSuccessfulSchedules() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val live = UpcomingWidgetMatch("401", "Cup", "A", "B", status = "LIVE")
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now - 2000,
      clientId = "patch-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11")),
      matches = listOf(live),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    val fallback = source.copy(
      savedAtEpochMillis = now - 1000,
      schedulePatchedAtEpochMillis = now - 1000,
      matches = emptyList(),
      matchCandidates = emptyList(),
      results = listOf(live.copy(status = "COMPLETED")),
      matchRefreshedAtEpochMillis = now - 1000,
    )
    val changed = source.copy(matches = listOf(live.copy(id = "402")))
    val fresh = changed.copy(savedAtEpochMillis = now, scheduleRefreshedAtEpochMillis = now)
    fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
    suspend fun write(value: UpcomingMatchesSnapshot) =
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(value))
    try {
      write(source)
      val base = requireNotNull(WidgetSnapshotStore.read(context))
      suspend fun commit(value: UpcomingMatchesSnapshot) =
        WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(value))
      write(source.copy(theme = source.theme.copy(monospace = true)))
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fallback))
      assertTrue(read().theme.monospace)
      assertTrue(read().matches.isEmpty())
      write(source)
      assertTrue(read().matches.isEmpty())
      assertEquals(fallback.schedulePatchedAtEpochMillis, read().schedulePatchedAtEpochMillis)
      assertNull(read().scheduleRefreshedAtEpochMillis)
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fresh))
      assertEquals(fresh.matches, read().matches)
      assertNull(read().schedulePatchedAtEpochMillis)

      file.writeText(base)
      write(changed)
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(fallback))
      assertEquals(changed.matches, read().matches)
      assertEquals(fallback.results, read().results)
      assertNull(read().schedulePatchedAtEpochMillis)
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun partialWorkerCannotRestoreLiveMatchAfterConcurrentCompletion() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val live = UpcomingWidgetMatch("501", "Cup", "A", "B", status = "LIVE")
    val later = live.copy(id = "504", status = "UPCOMING", startTimeEpochMillis = now + 60000)
    val second = later.copy(id = "502", startTimeEpochMillis = now + 120000)
    val third = live.copy(id = "503")
    val kickoff = later.copy(id = "505", startTimeEpochMillis = now - 1500)
    val started = kickoff.copy(status = "LIVE")
    val updated = second.copy(status = "LIVE", score1 = 1, score2 = 0)
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now - 3000,
      clientId = "partial-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11", "12")),
      matches = listOf(live, third, kickoff, later, second),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    val initial = source.copy(matchCandidates = listOf(live), matchRefreshedAtEpochMillis = now - 2000)
    val finished = initial.copy(
      matches = listOf(started, third, later, second),
      schedulePatchedAtEpochMillis = now - 1000,
      matchCandidates = emptyList(),
      results = listOf(live.copy(status = "COMPLETED")),
      matchRefreshedAtEpochMillis = now - 1000,
    )
    val partial = initial.copy(
      matches = listOf(live, updated, later),
      schedulePatchedAtEpochMillis = now,
      partialMatchFeed = true,
      carriedLiveSince = mapOf(live.id to now - 2000),
      matchRefreshedAtEpochMillis = now,
    )
    fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
    try {
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(initial))
      val base = requireNotNull(WidgetSnapshotStore.read(context))
      suspend fun commit(value: UpcomingMatchesSnapshot) =
        WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(value))
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(finished))
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(partial))
      val retained = read()
      assertEquals(listOf(started, updated, later), retained.matches)
      assertEquals(finished.matchCandidates, retained.matchCandidates)
      assertEquals(finished.results, retained.results)
      assertFalse(retained.partialMatchFeed)
      assertTrue(retained.carriedLiveSince.isEmpty())

      file.writeText(base)
      val metadata = source.copy(theme = source.theme.copy(monospace = true))
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(metadata))
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(partial))
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(source))
      val merged = read()
      assertEquals(partial.matches, merged.matches)
      assertTrue(merged.partialMatchFeed)
      assertEquals(partial.carriedLiveSince, merged.carriedLiveSince)
      assertEquals(partial.matchCandidates, merged.matchCandidates)
      assertEquals(SnapshotReplaceResult.WRITTEN, commit(finished))
      val complete = read()
      assertEquals(listOf(started, updated, later), complete.matches)
      assertEquals(finished.matchCandidates, complete.matchCandidates)
      assertEquals(finished.results, complete.results)
      assertFalse(complete.partialMatchFeed)
      assertTrue(complete.carriedLiveSince.isEmpty())

      assertEquals(now, retained.schedulePatchedAtEpochMillis)
      assertEquals(now, complete.schedulePatchedAtEpochMillis)
      val betweenPatches = source.copy(scheduleRefreshedAtEpochMillis = now - 500)
      assertEquals(SnapshotReplaceResult.STALE, commit(betweenPatches))
      assertEquals(complete, read())

      val afterFinal = requireNotNull(WidgetSnapshotStore.read(context))
      val retry = complete.copy(partialMatchFeed = true, matchRefreshedAtEpochMillis = now)
      assertEquals(
        SnapshotReplaceResult.WRITTEN,
        WidgetSnapshotStore.replaceIfUnchanged(context, afterFinal, json.encodeToString(retry)),
      )
      val delayed = initial.copy(
        matchRefreshedAtEpochMillis = now - 1500,
        scheduleRefreshedAtEpochMillis = now - 1500,
      )
      assertEquals(SnapshotReplaceResult.STALE, commit(delayed))
      assertEquals(finished.results, read().results)
      assertEquals(complete.matches, read().matches)
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun metadataWritesDoNotRenewExpiredLiveScores() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val expired = now - 31 * 60 * 1000L
    val live = UpcomingWidgetMatch("601", "Cup", "A", "B", status = "LIVE", score1 = 1)
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now,
      clientId = "expiry-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11")),
      matches = listOf(live),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    fun read() = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
    suspend fun write(value: UpcomingMatchesSnapshot) =
      WidgetSnapshotStore.writeIfChanged(context, json.encodeToString(value))
    try {
      val app = source.copy(matches = emptyList())
      val confirmation = now - 29 * 60 * 1000L
      val schedule = source.copy(savedAtEpochMillis = confirmation, scheduleRefreshedAtEpochMillis = confirmation)
      val initial = json.encodeToString(app.copy(savedAtEpochMillis = expired))
      file.writeText(initial)
      assertEquals(
        SnapshotReplaceResult.WRITTEN,
        WidgetSnapshotStore.replaceIfUnchanged(context, initial, json.encodeToString(schedule)),
      )
      write(app.copy(theme = app.theme.copy(monospace = true)))
      assertEquals(listOf(live), read().matches)
      assertEquals(confirmation, read().carriedLiveSince[live.id])
      file.delete()

      val other = live.copy(id = "602", status = "UPCOMING", startTimeEpochMillis = expired + 1000)
      write(source.copy(matches = listOf(live, other)))
      val workerRow = live.copy(stage = "Final", score1 = 3)
      val worker = source.copy(
        savedAtEpochMillis = expired,
        matches = listOf(workerRow),
        matchCandidates = listOf(workerRow),
        matchRefreshedAtEpochMillis = expired,
      )
      val base = requireNotNull(WidgetSnapshotStore.read(context))
      assertEquals(
        SnapshotReplaceResult.WRITTEN,
        WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(worker)),
      )
      write(source.copy(theme = source.theme.copy(monospace = true)))
      assertEquals(expired, read().carriedLiveSince[live.id])
      write(source)
      assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(read(), now))
      write(source.copy(spoilersHidden = true, matches = listOf(live.copy(score1 = null))))
      assertNull(read().matches.single().score1)
      assertEquals(expired, read().carriedLiveSince[live.id])
      assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(read(), now))
      write(source)
      assertEquals(expired, read().carriedLiveSince[live.id])
      assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(read(), now))
      val updated = live.copy(score1 = 2)
      write(source.copy(matches = listOf(updated)))
      assertEquals(FavoriteMatchState.Live(updated), favoriteMatchState(read(), now))
      val started = live.copy(id = "603", score1 = null)
      val added = started.copy(id = "604")
      val old = source.copy(savedAtEpochMillis = expired, matches = listOf(started.copy(status = "UPCOMING")))
      file.writeText(json.encodeToString(old))
      write(source.copy(spoilersHidden = true, matches = listOf(started, added)))
      assertTrue(read().carriedLiveSince.isEmpty())
      assertEquals(FavoriteMatchState.Live(started), favoriteMatchState(read(), now))
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun concurrentCompleteFallbacksKeepBothCompletionsInEitherOrder() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    val now = System.currentTimeMillis()
    val first = UpcomingWidgetMatch("701", "Cup", "A", "B", status = "LIVE")
    val second = first.copy(id = "702")
    val source = UpcomingMatchesSnapshot(
      savedAtEpochMillis = now - 3000,
      clientId = "complete-test",
      hasFavorites = true,
      favorites = WidgetFavorites(teamIds = listOf("11", "12")),
      matches = listOf(first, second),
      theme = WidgetTheme(0, 1, 2, 3, 4, 5, false),
    )
    val base = json.encodeToString(source)
    val earlier = source.copy(
      matches = listOf(second),
      matchCandidates = listOf(second),
      results = listOf(first.copy(status = "COMPLETED")),
      schedulePatchedAtEpochMillis = now - 1000,
      matchRefreshedAtEpochMillis = now - 1000,
    )
    val later = earlier.copy(
      matches = emptyList(),
      matchCandidates = emptyList(),
      results = earlier.results + second.copy(status = "COMPLETED"),
      schedulePatchedAtEpochMillis = now,
      matchRefreshedAtEpochMillis = now,
    )
    suspend fun commit(value: UpcomingMatchesSnapshot) =
      WidgetSnapshotStore.replaceIfUnchanged(context, base, json.encodeToString(value))
    try {
      val unrelated = second.copy(id = "703", status = "UPCOMING", startTimeEpochMillis = now + 60000)
      val foreground = source.copy(matches = listOf(first.copy(score1 = 2), second, unrelated))
      for (feed in listOf(earlier, earlier.copy(partialMatchFeed = true, matchCandidates = emptyList()))) {
        file.writeText(json.encodeToString(foreground))
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(feed))
        val merged = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
        assertEquals(listOf(second, unrelated), merged.matches)
        assertEquals(earlier.results, merged.results)
      }

      for ((a, b) in listOf(earlier to later, later to earlier)) {
        file.writeText(base)
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(a))
        assertEquals(if (b == later) SnapshotReplaceResult.WRITTEN else SnapshotReplaceResult.STALE, commit(b))
        val stored = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
        assertTrue(stored.matches.isEmpty())
        assertEquals(later.results, stored.results)
      }
      val conflicting = later.copy(
        matches = listOf(first),
        matchCandidates = listOf(first),
        results = listOf(second.copy(status = "COMPLETED")),
      )
      val five = (1..5).map { first.copy(id = "8$it", status = "COMPLETED", startTimeEpochMillis = now - it) }
      val six = earlier.copy(results = five, completedMatchIds = five.map { it.id }.toSet() + first.id)
      val changedLive = listOf(first.copy(score1 = 2))
      val stale = conflicting.copy(matches = changedLive, matchCandidates = changedLive)
      for ((a, b) in listOf(six to stale, stale to six)) {
        file.writeText(base)
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(a))
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(b))
        val stored = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
        assertTrue(stored.matches.isEmpty())
        assertTrue(requireNotNull(stored.matchCandidates).isEmpty())
        assertEquals(five, stored.results)
        assertEquals(six.completedMatchIds + second.id, stored.completedMatchIds)
      }
      val firstFeed = earlier.copy(schedulePatchedAtEpochMillis = null)
      val secondFeed = conflicting.copy(schedulePatchedAtEpochMillis = null)
      val orders = listOf(earlier to conflicting, conflicting to earlier, firstFeed to secondFeed, secondFeed to firstFeed)
      for ((a, b) in orders) {
        file.writeText(base)
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(a))
        assertEquals(SnapshotReplaceResult.WRITTEN, commit(b))
        val stored = json.decodeFromString<UpcomingMatchesSnapshot>(requireNotNull(WidgetSnapshotStore.read(context)))
        assertTrue(stored.matches.isEmpty())
        assertTrue(requireNotNull(stored.matchCandidates).isEmpty())
        assertEquals(later.results, stored.results)
        assertEquals(now, stored.matchRefreshedAtEpochMillis)
      }
    } finally {
      if (previous == null) file.delete() else file.writeText(previous)
    }
  }

  @Test
  fun snapshotRevisionChangesOnlyWhenContentIsWritten() = runBlocking {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val previous = WidgetSnapshotStore.read(context)
    val file = context.getFileStreamPath("upcoming_matches_widget.json")
    try {
      WidgetSnapshotStore.writeIfChanged(context, "first")
      val start = WidgetSnapshotStore.revisions.value

      assertFalse(WidgetSnapshotStore.writeIfChanged(context, "first"))
      assertEquals(SnapshotReplaceResult.STALE, WidgetSnapshotStore.replaceIfUnchanged(context, "other", "second"))
      assertEquals(start, WidgetSnapshotStore.revisions.value)

      assertTrue(WidgetSnapshotStore.writeIfChanged(context, "second"))
      assertEquals(SnapshotReplaceResult.WRITTEN, WidgetSnapshotStore.replaceIfUnchanged(context, "second", "third"))
      assertEquals(start + 2, WidgetSnapshotStore.revisions.value)
    } finally {
      if (previous == null) file.delete() else WidgetSnapshotStore.writeIfChanged(context, previous)
    }
  }

  private fun match(id: String, status: MatchStatus, time: String?): MatchPreview = MatchPreview(
    id = id,
    event = "VCT Pacific",
    series = "Playoffs",
    status = status,
    team1 = TeamPreview(null, "Paper Rex", "APAC", "", 2, null),
    team2 = TeamPreview(null, "Team Liquid", "EMEA", "", 1, null),
    time = time,
    eventId = "event-1",
  )
}
