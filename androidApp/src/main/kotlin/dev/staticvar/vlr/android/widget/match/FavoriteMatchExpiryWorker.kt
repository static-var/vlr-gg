/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.android.widget.match

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.staticvar.vlr.android.widget.FavoriteMatchWidgets
import dev.staticvar.vlr.android.widget.WidgetSnapshotStore
import java.util.concurrent.TimeUnit

internal class FavoriteMatchExpiryWorker(
  appContext: Context,
  workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
  override suspend fun doWork(): Result {
    if (FavoriteMatchWidgets.hasMatch(applicationContext)) {
      WidgetSnapshotStore.invalidateDisplay()
      FavoriteMatchWidget().updateAll(applicationContext)
    }
    return Result.success()
  }

  companion object {
    fun schedule(context: Context, expiryEpochMillis: Long) {
      val delay = (expiryEpochMillis - System.currentTimeMillis()).coerceAtLeast(0L)
      val request = OneTimeWorkRequest.Builder(FavoriteMatchExpiryWorker::class.java)
        .setInitialDelay(delay, TimeUnit.MILLISECONDS)
        .build()
      // A late render of an older snapshot must not cancel the next deadline.
      WorkManager.getInstance(context).enqueueUniqueWork(
        "favorite-match-expiry-$expiryEpochMillis",
        ExistingWorkPolicy.KEEP,
        request,
      )
    }
  }
}
