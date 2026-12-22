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
  suspend fun team(key: WidgetKey): TeamContent = teamResponse(key.entityId).content(key.entityId)

  suspend fun event(key: WidgetKey, favorites: Set<String>, now: Instant, zone: TimeZone): EventData =
    eventResponse(key.entityId).content(key.entityId, favorites, now, zone)

  suspend fun teamResponse(id: String): TeamWidgetResponse {
    require(widgetId.matches(id))
    val response = client.get(ApiPaths.teamWidget(id))
    return json.decodeFromString<TeamWidgetResponse>(response.bodyAsText()).also {
      require(it.teamId == id && meaningfulText(it.name) != null)
    }
  }

  suspend fun eventResponse(id: String): EventWidgetResponse {
    require(widgetId.matches(id))
    val response = client.get(ApiPaths.eventWidget(id))
    return json.decodeFromString<EventWidgetResponse>(response.bodyAsText()).also {
      require(it.eventId == id && meaningfulText(it.name) != null)
    }
  }
}
