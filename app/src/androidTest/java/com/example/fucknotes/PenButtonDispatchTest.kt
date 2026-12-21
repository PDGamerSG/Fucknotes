package com.example.fucknotes

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.fucknotes.data.model.PenButton
import com.example.fucknotes.input.PenButtonEvent
import com.example.fucknotes.input.PenInputBus
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PenButtonDispatchTest {
    @Test fun standardStylusKeyDispatchesOnlyOnePressAndReleaseForALongHold() {
        assertHold(KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, InputDevice.SOURCE_STYLUS)
    }

    @Test fun focusPenPageDownDispatchesPrimaryHoldAndRelease() {
        assertHold(KeyEvent.KEYCODE_PAGE_DOWN, focusPenId(), 109, InputDevice.SOURCE_KEYBOARD)
    }

    @Test fun remappedFocusPenButtonsKeepTheirPressAndRelease() {
        val deviceId = focusPenId()
        assertHold(KeyEvent.KEYCODE_F13, deviceId, 183, InputDevice.SOURCE_KEYBOARD)
        assertHold(KeyEvent.KEYCODE_F14, deviceId, 184, InputDevice.SOURCE_KEYBOARD, PenButton.SECONDARY)
    }

    private fun focusPenId(): Int {
        val pen = InputDevice.getDeviceIds().asSequence().mapNotNull(InputDevice::getDevice)
            .firstOrNull { it.vendorId == 0x0022 && it.productId == 0x4d80 }
        assumeNotNull(pen)
        // Android can group the Focus Pen's keyboard and mouse interfaces under one device.
        return requireNotNull(pen).id
    }

    private fun assertHold(
        keyCode: Int, deviceId: Int, scanCode: Int, source: Int, button: PenButton = PenButton.PRIMARY,
    ) = runBlocking {
        withContext(Dispatchers.Main.immediate) {
            // Exercise the handled branch without launching the shelf or opening the owner's data.
            val activity = MainActivity()
            val events = mutableListOf<PenButtonEvent>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                PenInputBus.events.collect { events.add(it) }
            }
            val downTime = SystemClock.uptimeMillis()
            fun dispatch(action: Int, afterMs: Long, repeats: Int = 0) {
                val event = KeyEvent(downTime, downTime + afterMs, action, keyCode, repeats, 0, deviceId, scanCode, 0, source)
                assertTrue(activity.dispatchKeyEvent(event))
            }
            try {
                dispatch(KeyEvent.ACTION_DOWN, 0)
                dispatch(KeyEvent.ACTION_DOWN, 500, repeats = 1)
                dispatch(KeyEvent.ACTION_DOWN, 4100, repeats = 7)
                yield()
                val pressed = PenButtonEvent.Pressed(button)
                assertEquals(listOf(pressed), events)

                dispatch(KeyEvent.ACTION_UP, 4700)
                yield()
                assertEquals(listOf(pressed, PenButtonEvent.Released(button)), events)
            } finally {
                collector.cancel()
            }
        }
    }
}
