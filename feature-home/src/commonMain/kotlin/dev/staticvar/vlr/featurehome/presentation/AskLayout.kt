/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.a2ui.compose.runtime.A2uiMessageParser
import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiException
import androidx.a2ui.model.protocol.A2uiUpdateComponentsMessage
import dev.staticvar.vlr.domain.model.AskCard
import dev.staticvar.vlr.domain.repository.AskResponse

internal const val AskCatalogId = "urn:dev.staticvar.vlr:ask"
internal const val AskSurfaceId = "ask"
private const val MaxCards = 6
private const val MaxQuestions = 2
private const val MaxQuestionLength = 250
private val componentId = Regex("[A-Za-z0-9_-]{1,64}")
private val recordId = Regex("r[1-9][0-9]*")

internal val AskCard.componentName: String
  get() = when (this) {
    is AskCard.Match -> "MatchPreview"
    is AskCard.Team -> "Team"
    is AskCard.Player -> "Player"
    is AskCard.Event -> "Event"
    is AskCard.Roster -> "Roster"
    is AskCard.Rankings -> "Rankings"
    is AskCard.Standings -> "Standings"
    is AskCard.HeadToHead -> "HeadToHead"
    is AskCard.PlayerStats -> "PlayerStats"
    is AskCard.Comparison -> "Comparison"
  }

internal fun AskResponse.validatedLayout(hideSpoilers: Boolean): A2uiUpdateComponentsMessage? {
  if ((kind != "structured" && kind != "generative") || messages.size != 2) return null
  val parser = A2uiMessageParser()
  return try {
    val create = parser.parse(messages.first()) as? A2uiCreateSurfaceMessage
    val update = parser.parse(messages.last()) as? A2uiUpdateComponentsMessage
    if (create?.surfaceId == AskSurfaceId && create.catalogId == AskCatalogId && update?.surfaceId == AskSurfaceId) {
      AskLayout(data, hideSpoilers).build(update.components)
    } else {
      null
    }
  } catch (_: A2uiException) {
    null
  }
}

// Only the root and a pair can reference children. Never pass through actions or data bindings.
private class AskLayout(private val data: Map<String, AskCard>, private val hideSpoilers: Boolean) {
  private val cards = mutableSetOf<String>()
  private val questions = mutableSetOf<String>()
  private val output = mutableListOf<A2uiComponentPayload>()
  private var hasProse = false

  fun build(components: List<A2uiComponentPayload>): A2uiUpdateComponentsMessage? {
    val nodes = components.groupBy { it.id }.mapValues { it.value.singleOrNull() }
    val root = nodes["root"]?.takeIf { it.type == "Answer" } ?: return null
    val children = root.children().distinct().mapNotNull { id ->
      val node = nodes[id] ?: return@mapNotNull null
      when (node.type) {
        "Prose" -> if (hasProse) null else add(node, emptyMap()).also { hasProse = true }
        "FollowUp" -> followUp(node)
        "Pair" -> pair(node, nodes)
        else -> card(node)
      }
    }
    add(root, mapOf("children" to children))
    return if (hasProse) A2uiUpdateComponentsMessage(AskSurfaceId, output) else null
  }

  private fun pair(node: A2uiComponentPayload, nodes: Map<String, A2uiComponentPayload?>): String? {
    val ids = node.children().distinct()
    val members = ids.mapNotNull { nodes[it] }.filter { it.type == "Team" || it.type == "Player" }
    if (ids.size != 2 || members.map { it.type }.distinct().size != 1) return null
    val children = members.mapNotNull(::card)
    return if (children.size < 2) children.singleOrNull() else add(node, mapOf("children" to children))
  }

  private fun card(node: A2uiComponentPayload): String? {
    val ref = node.properties["ref"] as? String ?: return null
    val card = data[ref]
    return when {
      card == null || !recordId.matches(ref) || card.componentName != node.type -> null
      hideSpoilers && card.spoiler && card !is AskCard.Match -> null
      cards.size >= MaxCards || !cards.add(ref) -> null
      else -> add(node, mapOf("ref" to ref))
    }
  }

  private fun followUp(node: A2uiComponentPayload): String? {
    val question = (node.properties["question"] as? String)?.trim() ?: return null
    return when {
      hideSpoilers || questions.size >= MaxQuestions -> null
      question.length !in 1..MaxQuestionLength || !questions.add(question) -> null
      else -> add(node, mapOf("question" to question))
    }
  }

  private fun add(node: A2uiComponentPayload, properties: Map<String, Any?>): String {
    output += A2uiComponentPayload(node.id, node.type, properties)
    return node.id
  }

  private fun A2uiComponentPayload.children(): List<String> = (properties["children"] as? List<*>)
    .orEmpty().filterIsInstance<String>().filter { componentId.matches(it) }
}
