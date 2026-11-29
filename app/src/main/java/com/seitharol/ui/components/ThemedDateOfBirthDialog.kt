package com.seitharol.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.OutfitFontFamily
import com.example.ui.theme.SyneFontFamily
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Reusable Compose Material 3 Date of Birth picker dialog with crisp 5.dp corner radius and
 * adaptive Light/Dark app theming for Onboarding and Edit Profile.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemedDateOfBirthDialog(
    initialBirthdateIso: String,
    fallbackAgeYears: Int = 20,
    onDismiss: () -> Unit,
    onDateSelected: (isoDate: String, displayDate: String, calculatedAgeYears: Int) -> Unit
) {
    val initialUtcMillis = androidx.compose.runtime.remember(initialBirthdateIso, fallbackAgeYears) {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val parsed = if (initialBirthdateIso.isNotBlank()) {
            runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(initialBirthdateIso)
            }.getOrNull()
        } else null
        if (parsed != null) {
            cal.time = parsed
        } else {
            cal.add(Calendar.YEAR, -fallbackAgeYears.coerceIn(5, 110))
        }
        cal.timeInMillis
    }

    val nowUtcMillis = androidx.compose.runtime.remember { System.currentTimeMillis() }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialUtcMillis,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                return utcTimeMillis <= nowUtcMillis
            }
        }
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(5.dp),
        colors = DatePickerDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            headlineContentColor = MaterialTheme.colorScheme.primary,
            weekdayContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            subheadContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            navigationContentColor = MaterialTheme.colorScheme.onSurface,
            yearContentColor = MaterialTheme.colorScheme.onSurface,
            selectedYearContentColor = MaterialTheme.colorScheme.onPrimary,
            selectedYearContainerColor = MaterialTheme.colorScheme.primary,
            dayContentColor = MaterialTheme.colorScheme.onSurface,
            selectedDayContentColor = MaterialTheme.colorScheme.onPrimary,
            selectedDayContainerColor = MaterialTheme.colorScheme.primary,
            todayContentColor = MaterialTheme.colorScheme.primary,
            todayDateBorderColor = MaterialTheme.colorScheme.primary
        ),
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = datePickerState.selectedDateMillis ?: initialUtcMillis
                    val selectedUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                        timeInMillis = millis
                    }
                    val isoFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val displayFormat = SimpleDateFormat("MMMM d, yyyy", Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                    val isoStr = isoFormat.format(selectedUtc.time)
                    val dispStr = displayFormat.format(selectedUtc.time)

                    val today = Calendar.getInstance()
                    var calcAge = today.get(Calendar.YEAR) - selectedUtc.get(Calendar.YEAR)
                    val selDayOfYear = Calendar.getInstance().apply {
                        set(today.get(Calendar.YEAR), selectedUtc.get(Calendar.MONTH), selectedUtc.get(Calendar.DAY_OF_MONTH))
                    }.get(Calendar.DAY_OF_YEAR)
                    if (today.get(Calendar.DAY_OF_YEAR) < selDayOfYear) {
                        calcAge--
                    }
                    onDateSelected(isoStr, dispStr, calcAge.coerceAtLeast(0))
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Confirm", fontFamily = OutfitFontFamily, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            ) {
                Text("Cancel", fontFamily = OutfitFontFamily)
            }
        }
    ) {
        DatePicker(
            state = datePickerState,
            title = {
                Text(
                    text = "Select Date of Birth",
                    fontFamily = SyneFontFamily,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 12.dp)
                )
            },
            colors = DatePickerDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                headlineContentColor = MaterialTheme.colorScheme.primary,
                weekdayContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                subheadContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                navigationContentColor = MaterialTheme.colorScheme.onSurface,
                yearContentColor = MaterialTheme.colorScheme.onSurface,
                selectedYearContentColor = MaterialTheme.colorScheme.onPrimary,
                selectedYearContainerColor = MaterialTheme.colorScheme.primary,
                dayContentColor = MaterialTheme.colorScheme.onSurface,
                selectedDayContentColor = MaterialTheme.colorScheme.onPrimary,
                selectedDayContainerColor = MaterialTheme.colorScheme.primary,
                todayContentColor = MaterialTheme.colorScheme.primary,
                todayDateBorderColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}
