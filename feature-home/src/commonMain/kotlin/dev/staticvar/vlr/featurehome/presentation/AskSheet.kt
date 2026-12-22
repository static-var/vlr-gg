/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import dev.staticvar.designsystem.component.button.PrismButton
import dev.staticvar.designsystem.component.button.PrismButtonStyle
import dev.staticvar.designsystem.component.sheet.PrismModalSheet
import dev.staticvar.designsystem.prism.Prism
import dev.staticvar.vlr.domain.repository.AskRateLimitException
import dev.staticvar.vlr.domain.repository.AskRepository
import dev.staticvar.vlr.domain.repository.AskResponse
import dev.staticvar.vlr.sharedui.spoilers.LocalSpoilerMode
import dev.staticvar.vlr.sharedui.spoilers.SpoilerModeButton
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.stringResource
import vlr.feature_home.generated.resources.Res
import vlr.feature_home.generated.resources.ask_close
import vlr.feature_home.generated.resources.ask_demo
import vlr.feature_home.generated.resources.ask_demo_title
import vlr.feature_home.generated.resources.ask_error
import vlr.feature_home.generated.resources.ask_example
import vlr.feature_home.generated.resources.ask_hidden
import vlr.feature_home.generated.resources.ask_hint
import vlr.feature_home.generated.resources.ask_limit
import vlr.feature_home.generated.resources.ask_loading
import vlr.feature_home.generated.resources.ask_new
import vlr.feature_home.generated.resources.ask_rate_limit
import vlr.feature_home.generated.resources.ask_retry
import vlr.feature_home.generated.resources.ask_send
import vlr.feature_home.generated.resources.ask_title

internal sealed interface AskReply {
  data object Demo : AskReply
  data object Loading : AskReply
  data object Failed : AskReply
  data object RateLimited : AskReply
  data class Answer(val response: AskResponse) : AskReply
}

internal suspend fun fetchAnswer(question: String, onAsk: suspend (String) -> AskResponse): AskReply {
  val result = try {
    AskReply.Answer(onAsk(question.trim()))
  } catch (_: AskRateLimitException) {
    AskReply.RateLimited
  } catch (_: Exception) {
    AskReply.Failed
  }
  currentCoroutineContext().ensureActive()
  return result
}

@Composable
internal fun AskButton(
  onAsk: suspend (String) -> AskResponse,
  decodeSample: ((String) -> AskResponse)?,
  navigate: (AskDestination) -> Unit,
) {
  var pendingNavigation by remember { mutableStateOf<AskDestination?>(null) }
  var visible by remember { mutableStateOf(false) }
  val title = stringResource(Res.string.ask_title)
  PrismButton(onClick = { visible = true }, style = PrismButtonStyle.Alternate) {
    Text(title, maxLines = 1)
  }

  var question by remember { mutableStateOf("") }
  var fromFollowUp by remember { mutableStateOf(false) }
  val hideQuestion = fromFollowUp && LocalSpoilerMode.current.enabled
  var reply by remember { mutableStateOf<AskReply?>(null) }
  val demo = reply == AskReply.Demo
  val loading = reply == AskReply.Loading
  val tooLong = question.trim().length > AskRepository.MaxQueryLength
  val canSend = !loading && !tooLong && question.isNotBlank()
  val dismiss = { visible = false }
  val open = { destination: AskDestination ->
    if (visible) {
      pendingNavigation = destination
      dismiss()
    }
  }
  val edit = { text: String ->
    question = text
    reply = null
  }
  val reset = {
    fromFollowUp = false
    edit("")
  }
  val submit = { if (canSend && reply !is AskReply.Answer) reply = AskReply.Loading }
  if (visible && loading) {
    LaunchedEffect(question) { reply = fetchAnswer(question, onAsk) }
  }

  PrismModalSheet(
    visible = visible,
    onDismissRequest = dismiss,
    onCollapsed = {
      reset()
      val destination = pendingNavigation
      pendingNavigation = null
      destination?.let(navigate)
    },
    paneTitle = title,
    header = {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Prism.dimens.spacingS),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = if (demo) stringResource(Res.string.ask_demo_title) else title,
          modifier = Modifier.weight(1f).semantics { heading() },
          color = Prism.color.titleColor,
          style = Prism.typography.sectionTitle,
        )
        val answer = (reply as? AskReply.Answer)?.response
        if (demo || fromFollowUp || remember(answer) { answer?.needsSpoilerControl == true }) SpoilerModeButton()
      }
    },
    footer = {
      val focus = LocalFocusManager.current
      val retry = reply == AskReply.Failed || reply == AskReply.RateLimited
      val startNew = demo || reply is AskReply.Answer || (hideQuestion && reply == null)
      val resetInsteadOfClose = hideQuestion && retry
      PrismButton(
        onClick = { if (resetInsteadOfClose) reset() else dismiss() },
        style = PrismButtonStyle.Secondary,
      ) {
        Text(stringResource(if (resetInsteadOfClose) Res.string.ask_new else Res.string.ask_close))
      }
      PrismButton(
        enabled = startNew || canSend,
        style = if (demo) PrismButtonStyle.Secondary else PrismButtonStyle.Primary,
        onClick = {
          focus.clearFocus()
          if (startNew) reset() else submit()
        },
        modifier = Modifier.weight(1f),
      ) {
        val action = when {
          startNew -> Res.string.ask_new
          retry -> Res.string.ask_retry
          else -> Res.string.ask_send
        }
        Text(stringResource(action))
      }
    },
  ) {
    if (hideQuestion && reply == null) {
      Text(stringResource(Res.string.ask_hidden), style = Prism.typography.bodySmall)
    } else if (!demo && !hideQuestion) {
      AskField(question, loading, tooLong, onSend = submit, onEdit = edit)
      if (question.isBlank() && decodeSample != null && isAskDemoEnabled()) {
        val focus = LocalFocusManager.current
        PrismButton(
          onClick = {
            focus.clearFocus()
            reply = AskReply.Demo
          },
          style = PrismButtonStyle.Alternate,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(stringResource(Res.string.ask_demo))
        }
      }
    }
    AskStatus(
      reply,
      tooLong,
      decodeSample,
      navigate = open,
      onFollowUp = { next ->
        if (visible && reply is AskReply.Answer) {
          question = next
          fromFollowUp = true
          reply = AskReply.Loading
        }
      },
    )
  }
}

@Composable
private fun AskField(
  question: String,
  loading: Boolean,
  tooLong: Boolean,
  onSend: () -> Unit,
  onEdit: (String) -> Unit,
) {
  val focus = LocalFocusManager.current
  OutlinedTextField(
    value = question,
    onValueChange = onEdit,
    readOnly = loading,
    modifier = Modifier.fillMaxWidth(),
    placeholder = { Text(stringResource(Res.string.ask_hint), color = Prism.color.labelColor) },
    isError = tooLong,
    textStyle = Prism.typography.bodyLarge,
    minLines = 2,
    maxLines = 4,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
    keyboardActions = KeyboardActions(
      onSend = {
        if (question.isNotBlank() && !tooLong) {
          focus.clearFocus()
          onSend()
        }
      },
    ),
    shape = Prism.shapes.small,
    colors = OutlinedTextFieldDefaults.colors(
      focusedTextColor = Prism.color.contentPrimary,
      unfocusedTextColor = Prism.color.contentPrimary,
      cursorColor = Prism.color.accent,
      focusedBorderColor = Prism.color.accent,
      unfocusedBorderColor = Prism.color.stroke,
      errorBorderColor = Prism.color.danger,
    ),
  )
  if (question.isBlank()) {
    val example = stringResource(Res.string.ask_example)
    PrismButton(onClick = { onEdit(example) }, style = PrismButtonStyle.Tertiary) {
      Text(example)
    }
  }
}

@Composable
private fun AskStatus(
  reply: AskReply?,
  tooLong: Boolean,
  decodeSample: ((String) -> AskResponse)?,
  navigate: (AskDestination) -> Unit,
  onFollowUp: (String) -> Unit,
) {
  val status = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
  when (reply) {
    AskReply.Demo -> decodeSample?.let { AskDemo(it, navigate) }
    is AskReply.Answer -> AskAnswer(reply.response, navigate, onFollowUp)
    AskReply.Loading -> Text(stringResource(Res.string.ask_loading), status, style = Prism.typography.bodySmall)
    AskReply.Failed -> AskError(stringResource(Res.string.ask_error), status)
    AskReply.RateLimited -> AskError(stringResource(Res.string.ask_rate_limit), status)
    null -> if (tooLong) AskError(stringResource(Res.string.ask_limit), status)
  }
}

@Composable
private fun AskError(message: String, modifier: Modifier) {
  Text(message, modifier, style = Prism.typography.bodySmall, color = Prism.color.danger)
}
