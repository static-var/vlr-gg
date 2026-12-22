/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.android.widget

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.staticvar.vlr.shared.widget.UpcomingMatchesSnapshot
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

  /** Bumps after every write, so open widget sessions know to read the snapshot again. */
  val revisions: StateFlow<Long> = revisionFlow.asStateFlow()

  suspend fun writeIfChanged(context: Context, json: String): Boolean =
    withContext(Dispatchers.IO) {
      try {
        synchronized(writeLock) {
          val atomicFile = AtomicFile(context.getFileStreamPath(FILE_NAME))
          val existing = atomicFile.readBytesOrNull()
          val merged = existing?.let { preserveMatchFeed(json, it.toString(Charsets.UTF_8)) } ?: json
          val bytes = merged.toByteArray(Charsets.UTF_8)
          if (existing?.contentEquals(bytes) == true) {
            return@synchronized false
          }

          atomicFile.write(bytes)
          revisionFlow.update { it + 1 }
          true
        }
      } catch (error: IOException) {
        Log.w(LOG_TAG, "Could not save the widget snapshot", error)
        false
      }
    }

  private fun UpcomingMatchesSnapshot.scheduleDigest(): String =
    MessageDigest.getInstance("SHA-256").digest(codec.encodeToString(matches).encodeToByteArray()).toHexString()

  private fun recordForegroundSchedule(expectedJson: String, replacementJson: String): String {
    val updated = parseUpcomingMatchesSnapshot(replacementJson, codec) ?: return replacementJson
    if (updated.matchCandidates == null) return replacementJson
    val previous = parseUpcomingMatchesSnapshot(expectedJson, codec) ?: return replacementJson
    val digest = previous.foregroundScheduleDigest ?: previous.scheduleDigest()
    return codec.encodeToString(updated.copy(foregroundScheduleDigest = digest))
  }

  private fun preserveMatchFeed(schedule: String, feed: String, expectedJson: String? = null): String? {
    val cached = parseUpcomingMatchesSnapshot(feed, codec) ?: return null
    val refreshed = cached.matchRefreshedAtEpochMillis ?: return null
    if (cached.matchCandidates == null || System.currentTimeMillis() - refreshed !in 0L until 30 * 60 * 1000L) return null
    val current = parseUpcomingMatchesSnapshot(schedule, codec) ?: return null
    if (!current.hasFavorites || current.clientId != cached.clientId || current.favorites != cached.favorites ||
      current.spoilersHidden != cached.spoilersHidden || (current.matchRefreshedAtEpochMillis ?: 0) >= refreshed
    ) return null
    val expected = expectedJson?.let { parseUpcomingMatchesSnapshot(it, codec) }
    val foreground = if (expectedJson == null) current.scheduleDigest() else current.foregroundScheduleDigest ?: current.scheduleDigest()
    val unchanged = if (expectedJson == null) cached.foregroundScheduleDigest == foreground else expected?.matches == current.matches
    return codec.encodeToString(
      current.copy(
        matches = if (unchanged) cached.matches else current.matches,
        foregroundScheduleDigest = foreground,
        matchCandidates = cached.matchCandidates,
        results = cached.results,
        matchRefreshedAtEpochMillis = refreshed,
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
          current?.let { preserveMatchFeed(it, replacementJson, expectedJson) } ?: return@synchronized SnapshotReplaceResult.STALE
        }
        when {
          current == updated -> SnapshotReplaceResult.UNCHANGED
          else -> {
            atomicFile.write(updated.toByteArray(Charsets.UTF_8))
            revisionFlow.update { it + 1 }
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
