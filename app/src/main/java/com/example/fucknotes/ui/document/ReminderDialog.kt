package com.example.fucknotes.ui.document

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fucknotes.ui.common.ImmersiveDialogWindow
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** A day and then a time. [onPick] gets null when the reminder is taken away. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderDialog(current: Long?, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    val zone = remember { ZoneId.systemDefault() }
    val start = remember(current) {
        val now = LocalDateTime.now(zone)
        current?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), zone) }?.takeIf { it > now }
            ?: now.plusHours(1).withMinute(0)
    }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    // The date picker counts in days of UTC, wherever the user is.
    val dates = rememberDatePickerState(
        initialSelectedDateMillis = start.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        selectableDates = remember {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcDay(utcTimeMillis) >= LocalDate.now(zone)
                override fun isSelectableYear(year: Int) = year >= LocalDate.now(zone).year
            }
        },
    )
    val time = rememberTimePickerState(start.hour, start.minute)
    val chosen = day
    if (chosen == null) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(enabled = dates.selectedDateMillis != null, onClick = { day = dates.selectedDateMillis?.let(::utcDay) }) { Text("Next") }
            },
            dismissButton = {
                if (current != null) TextButton(onClick = { onPick(null) }) { Text("Remove reminder") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            },
        ) {
            ImmersiveDialogWindow()
            DatePicker(dates, Modifier.verticalScroll(rememberScrollState()))
        }
    } else {
        val at = LocalDateTime.of(chosen, LocalTime.of(time.hour, time.minute)).atZone(zone).toInstant().toEpochMilli()
        val past = at <= System.currentTimeMillis()
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Remind me at") },
            text = {
                ImmersiveDialogWindow()
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeInput(time)
                    if (past) Text("That time has passed already.")
                }
            },
            confirmButton = { TextButton(enabled = !past, onClick = { onPick(at) }) { Text("Set reminder") } },
            dismissButton = { TextButton(onClick = { day = null }) { Text("Back") } },
        )
    }
}

private fun utcDay(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
