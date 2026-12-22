/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.sharedui.component.event

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.sharedui.component.common.SharedTextTransition
import dev.staticvar.vlr.sharedui.component.common.TransitionContentFade
import dev.staticvar.vlr.sharedui.component.common.rememberSharedTextTransition
import dev.staticvar.vlr.sharedui.component.common.rememberTransitionContentFade

@OptIn(ExperimentalSharedTransitionApi::class)
private data class EventTransitionScope(
  val sharedTransitionScope: SharedTransitionScope,
  val animatedVisibilityScope: AnimatedVisibilityScope,
)

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalEventTransitionScope = compositionLocalOf<EventTransitionScope?> { null }

/** Excludes event previews in a modal from the screen's shared transitions. */
@Composable
public fun WithoutEventTransitions(content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalEventTransitionScope provides null, content = content)
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
public fun ProvideEventTransitionScope(
  sharedTransitionScope: SharedTransitionScope,
  animatedVisibilityScope: AnimatedVisibilityScope,
  enabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  CompositionLocalProvider(
    LocalEventTransitionScope provides if (enabled) {
      EventTransitionScope(sharedTransitionScope, animatedVisibilityScope)
    } else {
      null
    },
    content = content,
  )
}

/** Keeps detail-only content hidden until the shared entrance has settled. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
public fun rememberEventDetailContentFade(ready: Boolean = true): TransitionContentFade {
  val scope = LocalEventTransitionScope.current
  return rememberTransitionContentFade(scope?.sharedTransitionScope, scope?.animatedVisibilityScope, ready)
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.eventLogoSharedElement(eventId: String): Modifier {
  val transitionScope = LocalEventTransitionScope.current ?: return this
  val animation = Prism.anim.standard
  return with(transitionScope.sharedTransitionScope) {
    sharedElement(
      sharedContentState = rememberSharedContentState(key = "event:$eventId:${EventSharedContent.Logo}"),
      animatedVisibilityScope = transitionScope.animatedVisibilityScope,
      boundsTransform = BoundsTransform { _, _ ->
        tween(durationMillis = animation.durationMillis, easing = animation.easing)
      },
    )
  }
}

internal enum class EventSharedContent { Card, Logo, Title }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun rememberEventSharedText(eventId: String, color: Color, fontSize: TextUnit? = null): SharedTextTransition {
  val scope = LocalEventTransitionScope.current
  return rememberSharedTextTransition(
    key = "event:$eventId:${EventSharedContent.Title}",
    sharedScope = scope?.sharedTransitionScope,
    visibilityScope = scope?.animatedVisibilityScope,
    color = color,
    fontSize = fontSize,
  )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.eventSharedBounds(eventId: String, content: EventSharedContent): Modifier {
  val transitionScope = LocalEventTransitionScope.current ?: return this
  val animation = Prism.anim.standard
  return with(transitionScope.sharedTransitionScope) {
    sharedBounds(
      sharedContentState = rememberSharedContentState(key = "event:$eventId:$content"),
      animatedVisibilityScope = transitionScope.animatedVisibilityScope,
      boundsTransform = BoundsTransform { _, _ ->
        tween(durationMillis = animation.durationMillis, easing = animation.easing)
      },
      resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
    )
  }
}
