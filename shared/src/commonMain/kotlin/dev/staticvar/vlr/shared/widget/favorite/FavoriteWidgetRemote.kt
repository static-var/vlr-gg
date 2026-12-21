/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import dev.staticvar.vlr.remotesource.common.ApiPaths
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.time.Instant

internal class FavoriteWidgetRemote(private val client: HttpClient, private val json: Json) {
  suspend fun team(key: WidgetKey): TeamContent {
    require(widgetId.matches(key.entityId))
    val response = client.get(ApiPaths.teamWidget(key.entityId))
    return json.decodeFromString<TeamWidgetResponse>(response.bodyAsText()).content(key.entityId)
  }

  suspend fun event(key: WidgetKey, favorites: Set<String>, now: Instant, zone: TimeZone): EventData {
    require(widgetId.matches(key.entityId))
    val response = client.get(ApiPaths.eventWidget(key.entityId)) {
      favorites.asSequence().filter { widgetId.matches(it) }.take(200).forEach {
        url.parameters.append("favorite_teams", it)
      }
    }
    return json.decodeFromString<EventWidgetResponse>(response.bodyAsText()).content(key.entityId, favorites, now, zone)
  }
}
