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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal class FavoriteMatchExpiryWorker(
  appContext: Context,
  workerParameters: WorkerParameters,
) : CoroutineWorker(appContext, workerParameters) {
  override suspend fun doWork(): Result {
    if (FavoriteMatchWidgets.hasMatch(applicationContext)) {
      // The first widget may replace this work while the remaining instances still need a redraw.
      withContext(NonCancellable) {
        WidgetSnapshotStore.invalidateDisplay()
        FavoriteMatchWidget().updateAll(applicationContext)
      }
    }
    return Result.success()
  }

  companion object {
    private const val WORK_NAME = "favorite-match-expiry"

    fun cancel(context: Context) {
      WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun schedule(context: Context, expiryEpochMillis: Long?) {
      if (expiryEpochMillis == null || !FavoriteMatchWidgets.hasMatch(context)) return cancel(context)
      val delay = (expiryEpochMillis - System.currentTimeMillis()).coerceAtLeast(0L)
      val request = OneTimeWorkRequest.Builder(FavoriteMatchExpiryWorker::class.java)
        .setInitialDelay(delay, TimeUnit.MILLISECONDS)
        .build()
      // An early wake can re-arm the deadline while the previous worker is still running.
      WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
  }
}
