/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.android.widget

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.staticvar.vlr.shared.widget.UpcomingMatchesSnapshot
import dev.staticvar.vlr.shared.widget.favoriteWidgetMatches
import dev.staticvar.vlr.shared.widget.favoriteWidgetResults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

internal object WidgetSnapshotStore {
  private const val LOG_TAG = "UpcomingWidget"
  private const val FILE_NAME = "upcoming_matches_widget.json"
  private val codec = Json { encodeDefaults = true; ignoreUnknownKeys = true }
  private val writeLock = Any()
  private val revisionFlow = MutableStateFlow(0L)

  /** Open widget sessions reload on writes and when a failed refresh requires a new projection. */
  val revisions: StateFlow<Long> = revisionFlow.asStateFlow()

  fun invalidateDisplay() {
    revisionFlow.update { it + 1 }
  }

  suspend fun writeIfChanged(context: Context, json: String): Boolean =
    withContext(Dispatchers.IO) {
      try {
        synchronized(writeLock) {
          val atomicFile = AtomicFile(context.getFileStreamPath(FILE_NAME))
          val existing = atomicFile.readBytesOrNull()
          val merged = existing?.let { mergeSnapshot(json, it.toString(Charsets.UTF_8)) } ?: json
          val bytes = merged.toByteArray(Charsets.UTF_8)
          if (existing?.contentEquals(bytes) == true) {
            return@synchronized false
          }

          atomicFile.write(bytes)
          invalidateDisplay()
          true
        }
      } catch (error: IOException) {
        Log.w(LOG_TAG, "Could not save the widget snapshot", error)
        false
      }
    }

  private fun UpcomingMatchesSnapshot.scheduleDigest(): String =
    MessageDigest.getInstance("SHA-256").digest(codec.encodeToString(matches).encodeToByteArray()).toHexString()

  private fun UpcomingMatchesSnapshot.liveScores(): Map<String, String> =
    matches.filter { it.status == "LIVE" }.associate { it.id to "${it.score1}:${it.score2}" }

  private fun recordForegroundSchedule(expectedJson: String, replacementJson: String): String {
    val updated = parseUpcomingMatchesSnapshot(replacementJson, codec) ?: return replacementJson
    val previous = parseUpcomingMatchesSnapshot(expectedJson, codec) ?: return replacementJson
    val digest = previous.foregroundScheduleDigest ?: previous.scheduleDigest()
    val base = if (updated.partialMatchFeed && previous.favorites == updated.favorites) {
      previous.completeFeedTime()
    } else {
      null
    }
    val scores = if (!updated.spoilersHidden && previous.favorites == updated.favorites) {
      previous.foregroundLiveScores ?: previous.liveScores()
    } else {
      null
    }
    return codec.encodeToString(
      updated.copy(foregroundScheduleDigest = digest, foregroundLiveScores = scores, partialBaseEpochMillis = base),
    )
  }

  private fun UpcomingMatchesSnapshot.completeFeedTime(): Long? {
    return if (partialMatchFeed) partialBaseEpochMillis else matchRefreshedAtEpochMillis
  }

  private fun UpcomingMatchesSnapshot.liveConfirmations(previous: UpcomingMatchesSnapshot): Map<String, Long> {
    val foreground = previous.foregroundLiveScores ?: previous.liveScores()
    val priorRows = previous.matches.associateBy { it.id }
    val finals = previous.finalIds()
    val confirmed = previous.matchCandidates.orEmpty().filter { it.status == "LIVE" }.mapTo(mutableSetOf()) { it.id }
    return buildMap {
      for (row in matches) {
        if (row.status != "LIVE") continue
        val prior = priorRows[row.id]
        if (row.id in finals) {
          put(row.id, 0L)
          continue
        }
        if (row.id !in foreground && prior?.status != "LIVE" && row.id !in confirmed &&
          row.id !in previous.carriedLiveSince
        ) continue
        if (foreground[row.id] != "${row.score1}:${row.score2}" && spoilersHidden == previous.spoilersHidden &&
          (prior?.status != "LIVE" || prior.score1 != row.score1 || prior.score2 != row.score2)
        ) continue
        val time = previous.carriedLiveSince[row.id]
          ?: previous.matchRefreshedAtEpochMillis?.takeIf { row.id in confirmed }
          ?: previous.scheduleRefreshedAtEpochMillis
          ?: previous.savedAtEpochMillis
        put(row.id, time)
      }
    }
  }

  private fun UpcomingMatchesSnapshot.finalIds(): Set<String> = completedMatchIds + results.map { it.id }

  private fun mergeSnapshot(schedule: String, feed: String, expectedJson: String? = null): String? {
    val cached = parseUpcomingMatchesSnapshot(feed, codec) ?: return null
    val current = parseUpcomingMatchesSnapshot(schedule, codec) ?: return null
    if (!current.hasFavorites || current.clientId != cached.clientId || current.favorites != cached.favorites) return null
    if (current.spoilersHidden != cached.spoilersHidden) {
      if (expectedJson != null) return null
      return codec.encodeToString(current.copy(carriedLiveSince = current.liveConfirmations(cached)))
    }
    val now = System.currentTimeMillis()
    fun fresh(time: Long?): Boolean = time != null && now - time in 0L until 30 * 60 * 1000L
    val expected = expectedJson?.let { parseUpcomingMatchesSnapshot(it, codec) ?: return null }
    val stalePartial = cached.partialMatchFeed && expected != null &&
      expected.matchRefreshedAtEpochMillis != current.matchRefreshedAtEpochMillis
    val replacesPartial = expected != null && current.partialMatchFeed && !cached.partialMatchFeed &&
      (cached.matchRefreshedAtEpochMillis ?: 0) > (current.completeFeedTime() ?: 0) &&
      (cached.matchRefreshedAtEpochMillis ?: 0) > (expected.matchRefreshedAtEpochMillis ?: 0)
    val newerFeed = (cached.matchRefreshedAtEpochMillis ?: 0) > (current.matchRefreshedAtEpochMillis ?: 0)
    val useFeed = !stalePartial && cached.matchCandidates != null && fresh(cached.matchRefreshedAtEpochMillis) &&
      (newerFeed || replacesPartial)
    val foreground = if (expected == null) {
      current.scheduleDigest()
    } else {
      current.foregroundScheduleDigest ?: current.scheduleDigest()
    }
    val sameSchedule = if (expected != null) {
      expected.scheduleRefreshedAtEpochMillis == current.scheduleRefreshedAtEpochMillis &&
        (expected.foregroundScheduleDigest ?: expected.scheduleDigest()) == foreground
    } else {
      cached.foregroundScheduleDigest == foreground
    }
    val scheduleTime = cached.scheduleRefreshedAtEpochMillis
    val patchTime = cached.schedulePatchedAtEpochMillis
    val partialAfterComplete = stalePartial && !current.partialMatchFeed && fresh(current.matchRefreshedAtEpochMillis)
    val newFinals = cached.finalIds() - current.finalIds()
    val completeAfterComplete = expected != null && !current.partialMatchFeed && !cached.partialMatchFeed &&
      current.matchCandidates != null && cached.matchCandidates != null &&
      expected.matchRefreshedAtEpochMillis != current.matchRefreshedAtEpochMillis &&
      fresh(current.matchRefreshedAtEpochMillis) && fresh(cached.matchRefreshedAtEpochMillis) &&
      (useFeed || newFinals.isNotEmpty())
    val mergePatches = ((replacesPartial && useFeed) || partialAfterComplete ||
      (completeAfterComplete && fresh(current.schedulePatchedAtEpochMillis))) &&
      current.schedulePatchedAtEpochMillis != null &&
      cached.scheduleRefreshedAtEpochMillis == current.scheduleRefreshedAtEpochMillis
    val useSchedule = when {
      !sameSchedule -> false
      patchTime == null -> fresh(scheduleTime) && (scheduleTime ?: 0) > maxOf(
        current.scheduleRefreshedAtEpochMillis ?: 0,
        current.schedulePatchedAtEpochMillis ?: 0,
      )
      !fresh(patchTime) -> false
      expected == null || mergePatches -> true
      else -> useFeed && expected.matches == current.matches &&
        expected.schedulePatchedAtEpochMillis == current.schedulePatchedAtEpochMillis
    }
    val carried = when {
      useFeed -> cached.carriedLiveSince
      expected == null && useSchedule && current.matchCandidates == null -> cached.liveConfirmations(cached)
      expected == null && current.matchCandidates == null -> current.liveConfirmations(cached)
      else -> current.carriedLiveSince
    }
    if (!useSchedule && !useFeed && !completeAfterComplete && carried == current.carriedLiveSince) return null
    val selected = if (useFeed) cached else current
    val otherFeed = if (useFeed) current else cached
    val finals = if (completeAfterComplete) selected.results + otherFeed.results else emptyList()
    val finishedIds = when {
      completeAfterComplete -> current.finalIds() + newFinals
      useFeed && !cached.partialMatchFeed -> cached.finalIds()
      else -> emptySet()
    }
    val matches = when {
      !useSchedule -> current.matches
      mergePatches && expected != null && patchTime != null -> {
        // Prefer the complete or newer feed and keep independent changes from the other patch.
        val original = expected.matches.associateBy { it.id }
        val other = otherFeed.matches.associateBy { it.id }
        val merged = selected.matches.mapNotNull { row ->
          when {
            row.id in finishedIds -> null
            row == original[row.id] -> other[row.id]
            else -> row
          }
        }
        favoriteWidgetMatches(merged, now, current.spoilersHidden)
      }
      else -> cached.matches
    }
    return codec.encodeToString(
      current.copy(
        matches = matches.filterNot { it.id in finishedIds },
        foregroundScheduleDigest = foreground,
        foregroundLiveScores = when {
          current.spoilersHidden -> null
          expected == null -> current.liveScores()
          else -> current.foregroundLiveScores ?: current.liveScores()
        },
        scheduleRefreshedAtEpochMillis = if (useSchedule) scheduleTime else current.scheduleRefreshedAtEpochMillis,
        schedulePatchedAtEpochMillis = when {
          !useSchedule -> current.schedulePatchedAtEpochMillis
          mergePatches && patchTime != null -> maxOf(patchTime, current.schedulePatchedAtEpochMillis ?: 0)
          else -> patchTime
        },
        completedMatchIds = if (completeAfterComplete) finishedIds else selected.completedMatchIds,
        matchCandidates = selected.matchCandidates?.filterNot { it.id in finishedIds },
        partialBaseEpochMillis = when {
          !useFeed -> current.partialBaseEpochMillis
          !cached.partialMatchFeed -> null
          expected != null -> expected.completeFeedTime()
          else -> cached.partialBaseEpochMillis
        },
        partialMatchFeed = if (useFeed) cached.partialMatchFeed else current.partialMatchFeed,
        carriedLiveSince = carried,
        results = if (completeAfterComplete) favoriteWidgetResults(finals, current.spoilersHidden) else selected.results,
        matchRefreshedAtEpochMillis = if (useFeed) cached.matchRefreshedAtEpochMillis else current.matchRefreshedAtEpochMillis,
      ),
    )
  }

  suspend fun replaceIfUnchanged(
    context: Context,
    expectedJson: String,
    replacementJson: String,
  ): SnapshotReplaceResult = withContext(Dispatchers.IO) {
    try {
      synchronized(writeLock) {
        val atomicFile = AtomicFile(context.getFileStreamPath(FILE_NAME))
        val current = atomicFile.readBytesOrNull()?.toString(Charsets.UTF_8)
        val updated = if (current == expectedJson) {
          recordForegroundSchedule(expectedJson, replacementJson)
        } else {
          current?.let { mergeSnapshot(it, replacementJson, expectedJson) } ?: return@synchronized SnapshotReplaceResult.STALE
        }
        when {
          current == updated -> SnapshotReplaceResult.UNCHANGED
          else -> {
            atomicFile.write(updated.toByteArray(Charsets.UTF_8))
            invalidateDisplay()
            SnapshotReplaceResult.WRITTEN
          }
        }
      }
    } catch (error: IOException) {
      Log.w(LOG_TAG, "Could not replace the widget snapshot", error)
      SnapshotReplaceResult.FAILED
    }
  }

  fun read(context: Context): String? = synchronized(writeLock) {
    val atomicFile = AtomicFile(context.getFileStreamPath(FILE_NAME))
    try {
      atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { reader -> reader.readText() }
    } catch (error: IOException) {
      if (error !is FileNotFoundException) {
        Log.w(LOG_TAG, "Could not read the widget snapshot", error)
      }
      null
    }
  }

  private fun AtomicFile.readBytesOrNull(): ByteArray? = try {
    openRead().use { input -> input.readBytes() }
  } catch (_: FileNotFoundException) {
    null
  }

  private fun AtomicFile.write(bytes: ByteArray) {
    val output = startWrite()
    try {
      output.write(bytes)
      finishWrite(output)
    } catch (error: IOException) {
      failWrite(output)
      throw error
    }
  }
}

internal enum class SnapshotReplaceResult {
  WRITTEN,
  UNCHANGED,
  STALE,
  FAILED,
}
