/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.staticvar.vlr.domain.repository.AskResponse
import vlr.feature_home.generated.resources.Res

@Composable
internal expect fun isAskDemoEnabled(): Boolean

// Replay two recorded wire responses through the same decoder and catalog as a network answer.
@Composable
internal fun AskDemo(decode: (String) -> AskResponse, navigate: (AskDestination) -> Unit) {
  var compare by remember { mutableStateOf(false) }
  var response by remember { mutableStateOf<AskResponse?>(null) }
  LaunchedEffect(compare) {
    val file = if (compare) "comparison" else "recap"
    response = decode(Res.readBytes("files/ask/$file.json").decodeToString())
  }
  response?.let { AskAnswer(it, navigate, onFollowUp = { compare = !compare }) }
}
