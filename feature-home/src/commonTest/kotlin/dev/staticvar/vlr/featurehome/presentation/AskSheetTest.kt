/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.featurehome.presentation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AskSheetTest {
  @Test
  fun transportCancellationAllowsRetryButDismissalDiscardsLateAnswers() = runTest {
    assertEquals(AskReply.Failed, fetchAnswer("Next match?") { throw CancellationException() })

    var result: AskReply? = null
    launch {
      result = fetchAnswer("Next match?") {
        cancel()
        "Late reply"
      }
    }.join()
    assertNull(result)
  }
}
