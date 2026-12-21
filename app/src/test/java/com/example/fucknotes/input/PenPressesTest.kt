package com.example.fucknotes.input

import com.example.fucknotes.data.model.PenButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Paired HID, keyboard and motion packets form one logical press and release. */
class PenPressesTest {
    private val hid = 1L shl 32
    private val keyboard = 2L shl 32
    private val primary = PenButton.PRIMARY
    private val secondary = PenButton.SECONDARY
    private val pressed = PenButtonEvent.Pressed(primary)
    private val released = PenButtonEvent.Released(primary)
    private val tapped = PenButtonEvent.Tapped(primary)

    @Test fun aPlainDownUpHasBothEdges() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(released, presses.keyUp(primary, hid, 1250))
        assertEquals(pressed, presses.keyDown(primary, hid, 2000))
        assertEquals(released, presses.keyUp(primary, hid, 2100))
    }

    @Test fun aDifferentEndpointCanFinishTheSamePress() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(released, presses.keyUp(primary, keyboard, 1400))
        assertEquals(pressed, presses.keyDown(primary, keyboard, 3000))
        assertEquals(released, presses.keyUp(primary, hid, 3200))
    }

    @Test fun duplicateDownAndUpAreIgnored() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertNull(presses.keyDown(primary, keyboard, 1004))
        assertEquals(released, presses.keyUp(primary, hid, 1300))
        assertNull(presses.keyUp(primary, keyboard, 1301))
    }

    @Test fun fastDownUpPairsFromTheSameEndpointStillHaveBothEdges() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(released, presses.keyUp(primary, hid, 1030))
        assertEquals(pressed, presses.keyDown(primary, hid, 1060))
        assertEquals(released, presses.keyUp(primary, hid, 1090))
    }

    @Test fun delayedDownFromAnotherEndpointDoesNotReopenTheJustReleasedPress() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(released, presses.keyUp(primary, hid, 1030))
        assertNull(presses.keyDown(primary, keyboard, 1050))
        assertNull(presses.keyUp(primary, keyboard, 1351))
    }

    @Test fun repeatsDoNotRestartALongHold() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertNull(presses.keyDown(primary, hid, 1500, repeat = true))
        assertNull(presses.keyDown(primary, hid, 9000, repeat = true))
        assertEquals(released, presses.keyUp(primary, hid, 10000))
    }

    @Test fun instantaneousPacketsProvideATapWithoutStartingAHold() {
        val presses = PenPresses()
        assertEquals(tapped, presses.keyUp(primary, hid, 1000))
        assertEquals(tapped, presses.keyMultiple(primary, 1600))
        assertNull(presses.keyUp(primary, keyboard, 1650))
        assertEquals(tapped, presses.keyUp(primary, hid, 1800))
    }

    @Test fun relayReleaseWithoutDownStillCountsAsAClick() {
        val relay = PenRelayEvents(PenPresses())
        assertEquals(tapped, relay.up(primary, hid, 1000))
    }

    @Test fun relayDownAndUpStillPreserveHoldEdges() {
        val relay = PenRelayEvents(PenPresses())
        assertEquals(pressed, relay.down(primary, hid, 1000))
        assertEquals(released, relay.up(primary, hid, 5000))
    }

    @Test fun motionReleaseCanEndAKeyPress() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertNull(presses.motionPress(primary, keyboard, 1200))
        assertEquals(released, presses.motionRelease(primary, keyboard, 1400))
        assertNull(presses.keyUp(primary, hid, 1402))
    }

    @Test fun keyReleaseCanEndAMotionPress() {
        val presses = PenPresses()
        assertEquals(pressed, presses.motionPress(primary, keyboard, 3000))
        assertNull(presses.keyDown(primary, hid, 3050))
        assertEquals(released, presses.keyUp(primary, hid, 4000))
        assertNull(presses.motionRelease(primary, keyboard, 4010))
    }

    @Test fun aLateMotionPacketDuringALongKeyHoldIsStillTheSamePress() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertNull(presses.motionPress(primary, keyboard, 4000))
        assertEquals(released, presses.keyUp(primary, hid, 4500))
    }

    @Test fun aLostReleaseDoesNotKillTheButton() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(pressed, presses.keyDown(primary, hid, 3000))
        assertEquals(released, presses.keyUp(primary, hid, 3300))
    }

    @Test fun differentButtonsAreIndependent() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        assertEquals(PenButtonEvent.Pressed(secondary), presses.keyDown(secondary, hid, 1010))
        assertEquals(PenButtonEvent.Released(secondary), presses.keyUp(secondary, hid, 1200))
        assertEquals(released, presses.keyUp(primary, hid, 1300))
    }

    @Test fun focusResetDiscardsAnInterruptedRelease() {
        val presses = PenPresses()
        assertEquals(pressed, presses.keyDown(primary, hid, 1000))
        presses.reset(4000)
        assertNull(presses.keyUp(primary, hid, 4100))
        assertEquals(pressed, presses.keyDown(primary, hid, 4200))
        assertEquals(released, presses.keyUp(primary, hid, 4500))
    }
}
