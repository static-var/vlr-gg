/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import dev.staticvar.vlr.remotesource.common.ApiPaths
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.time.Instant

internal class FavoriteWidgetRemote(private val client: HttpClient, private val json: Json) {
  suspend fun team(key: WidgetKey): TeamContent {
    val response = client.get(ApiPaths.teamWidget(key.entityId.encodeURLPathPart()))
    return json.decodeFromString<TeamWidgetResponse>(response.bodyAsText()).content(key.entityId)
  }

  suspend fun event(key: WidgetKey, favorites: Set<String>, now: Instant, zone: TimeZone): EventData {
    val response = client.get(ApiPaths.eventWidget(key.entityId.encodeURLPathPart())) {
      favorites.asSequence().filter { teamId.matches(it) }.take(200).forEach {
        url.parameters.append("favorite_teams", it)
      }
    }
    return json.decodeFromString<EventWidgetResponse>(response.bodyAsText()).content(key.entityId, favorites, now, zone)
  }

  private val teamId = Regex("[1-9][0-9]{0,9}")
}
