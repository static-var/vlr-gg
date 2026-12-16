/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.sharedui.component.common

import androidx.compose.runtime.Composable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import vlr.shared_ui.generated.resources.Res
import vlr.shared_ui.generated.resources.format_match_preview_date
import vlr.shared_ui.generated.resources.format_match_preview_day
import vlr.shared_ui.generated.resources.format_month_apr
import vlr.shared_ui.generated.resources.format_month_aug
import vlr.shared_ui.generated.resources.format_month_dec
import vlr.shared_ui.generated.resources.format_month_feb
import vlr.shared_ui.generated.resources.format_month_jan
import vlr.shared_ui.generated.resources.format_month_jul
import vlr.shared_ui.generated.resources.format_month_jun
import vlr.shared_ui.generated.resources.format_month_mar
import vlr.shared_ui.generated.resources.format_month_may
import vlr.shared_ui.generated.resources.format_month_nov
import vlr.shared_ui.generated.resources.format_month_oct
import vlr.shared_ui.generated.resources.format_month_sep
import kotlin.time.Instant

@Composable
public fun formatMatchPreviewTime(isoUtcTime: String?, timeZone: TimeZone = TimeZone.currentSystemDefault()): String? {
  val dateTime = parseMatchPreviewTime(isoUtcTime, timeZone) ?: return null
  return stringResource(
    Res.string.format_match_preview_date,
    previewMonthName(dateTime.month),
    dateTime.dayOfMonth,
    dateTime.hour.twoDigits(),
    dateTime.minute.twoDigits(),
  )
}

@Composable
internal fun formatMatchPreviewDay(isoDate: String): String? {
  val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return null
  return stringResource(Res.string.format_match_preview_day, previewMonthName(date.month), date.dayOfMonth, date.year)
}

internal fun parseMatchPreviewTime(
  isoUtcTime: String?,
  timeZone: TimeZone = TimeZone.currentSystemDefault(),
): kotlinx.datetime.LocalDateTime? = isoUtcTime?.takeIf(String::isNotBlank)
  ?.let { runCatching { Instant.parse(it).toLocalDateTime(timeZone) }.getOrNull() }

private fun Int.twoDigits(): String = toString().padStart(length = 2, padChar = '0')

@Composable
internal fun previewMonthName(month: Month): String = stringResource(previewMonthResources[month.ordinal])

/** Localized short month name, matching the month used in match times. */
@Composable
public fun shortMonthName(month: Month): String = previewMonthName(month)

private val previewMonthResources = listOf(
  Res.string.format_month_jan,
  Res.string.format_month_feb,
  Res.string.format_month_mar,
  Res.string.format_month_apr,
  Res.string.format_month_may,
  Res.string.format_month_jun,
  Res.string.format_month_jul,
  Res.string.format_month_aug,
  Res.string.format_month_sep,
  Res.string.format_month_oct,
  Res.string.format_month_nov,
  Res.string.format_month_dec,
)

public suspend fun getMatchPreviewTime(
  isoUtcTime: String?,
  timeZone: TimeZone = TimeZone.currentSystemDefault(),
): String? {
  val dateTime = parseMatchPreviewTime(isoUtcTime, timeZone) ?: return null
  return getString(
    Res.string.format_match_preview_date,
    getString(previewMonthResources[dateTime.month.ordinal]),
    dateTime.dayOfMonth,
    dateTime.hour.twoDigits(),
    dateTime.minute.twoDigits(),
  )
}
