package com.example.fucknotes.input

import com.example.fucknotes.data.model.PenButton

/** One logical button's transitions after duplicate device packets have been removed. */
sealed interface PenButtonEvent {
    data class Pressed(val button: PenButton) : PenButtonEvent
    data class Released(val button: PenButton) : PenButtonEvent

    /** Firmware that emits a complete shortcut without its start or duration. */
    data class Tapped(val button: PenButton) : PenButtonEvent

    data object Reset : PenButtonEvent
}
