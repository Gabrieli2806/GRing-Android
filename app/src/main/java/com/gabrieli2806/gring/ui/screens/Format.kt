package com.gabrieli2806.gring.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.gabrieli2806.gring.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

const val KM_PER_MILE = 1.609344

@Composable
fun locale(): Locale = LocalConfiguration.current.locales[0]

@Composable
fun number(v: Number, digits: Int = 0, signed: Boolean = false): String {
    val f = NumberFormat.getNumberInstance(locale()).apply { minimumFractionDigits = digits; maximumFractionDigits = digits }
    return (if (signed && v.toDouble() > 0) "+" else "") + f.format(v)
}

@Composable
fun duration(min: Int): String = if (min < 60) stringResource(R.string.duration_m, min) else stringResource(R.string.duration_hm, min / 60, min % 60)

@Composable
fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.FULL, locale()).replaceFirstChar { it.titlecase(locale()) }

@Composable
fun dayMonth(d: LocalDate): String = DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(locale(), "dMMMM"), locale()).format(d)

@Composable
fun pace(secPerKm: Int, miles: Boolean): String { val s = if (miles) (secPerKm * KM_PER_MILE).toInt() else secPerKm; return "%d:%02d".format(s / 60, s % 60) }
