/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.android.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import dev.staticvar.vlr.android.widget.match.FavoriteMatchWidget
import dev.staticvar.vlr.android.widget.match.FavoriteMatchWidgetReceiver

internal class UpcomingFavoritesWidgetReceiver : FavoriteSnapshotWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = UpcomingFavoritesWidget()
}

internal class SmallUpcomingFavoritesWidgetReceiver : FavoriteSnapshotWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = SmallUpcomingFavoritesWidget()
}

internal abstract class FavoriteSnapshotWidgetReceiver : GlanceAppWidgetReceiver() {

  override fun onEnabled(context: Context) {
    super.onEnabled(context)
    FavoriteWidgetRefreshScheduler.schedule(context)
    FavoriteWidgetRefreshScheduler.refreshNow(context)
  }

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    super.onUpdate(context, appWidgetManager, appWidgetIds)
    FavoriteWidgetRefreshScheduler.schedule(context)
    FavoriteWidgetRefreshScheduler.refreshNow(context)
  }

  override fun onDisabled(context: Context) {
    if (!FavoriteMatchWidgets.hasInstalledWidgets(context)) {
      FavoriteWidgetRefreshScheduler.cancel(context)
    }
    super.onDisabled(context)
  }
}

internal object FavoriteMatchWidgets {
  suspend fun updateAll(context: Context) {
    UpcomingFavoritesWidget().updateAll(context)
    SmallUpcomingFavoritesWidget().updateAll(context)
    FavoriteMatchWidget().updateAll(context)
  }

  fun hasInstalledWidgets(context: Context): Boolean = hasMatch(context) || hasUpcoming(context)

  fun hasMatch(context: Context): Boolean = installed(context, FavoriteMatchWidgetReceiver::class.java)

  fun hasUpcoming(context: Context): Boolean =
    installed(context, UpcomingFavoritesWidgetReceiver::class.java) || installed(context, SmallUpcomingFavoritesWidgetReceiver::class.java)

  private fun installed(context: Context, receiver: Class<*>): Boolean =
    AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, receiver)).isNotEmpty()
}
