package com.example.fucknotes.input

import com.example.fucknotes.input.PenMotionButtons.Transitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PenMotionButtonsTest {
    private val primary = 1
    private val secondary = 2

    @Test fun onePressAcrossDelayedStateTouchAndRepeatedHover() {
        val tracker = PenMotionButtons()
        assertEquals(Transitions(primary, 0), tracker.update(1, 0, pressButton = primary))
        assertNull(tracker.update(1, primary))
        assertNull(tracker.update(1, 0, preserveUnreported = true))
        repeat(10) { assertNull(tracker.update(1, primary)) }
        assertEquals(Transitions(0, primary), tracker.update(1, primary, releaseButton = primary))
        assertEquals(Transitions(primary, 0), tracker.update(1, 0, pressButton = primary))
    }

    @Test fun motionStateShowsReleaseEvenWithoutAnExplicitPacket() {
        val tracker = PenMotionButtons()
        assertEquals(Transitions(primary or secondary, 0), tracker.update(1, primary or secondary))
        assertEquals(Transitions(0, secondary), tracker.update(1, primary))
        assertEquals(Transitions(0, primary), tracker.update(1, 0))
        assertNull(tracker.update(1, 0))
    }

    @Test fun explicitReleaseWithStaleStateKeepsOtherHeldButtons() {
        val tracker = PenMotionButtons()
        assertEquals(Transitions(primary, 0), tracker.update(1, primary))
        assertEquals(Transitions(secondary, 0), tracker.update(1, 0, pressButton = secondary))
        assertEquals(Transitions(0, secondary), tracker.update(1, secondary, releaseButton = secondary))
        assertNull(tracker.update(1, primary))
    }

    @Test fun explicitReleaseIsForwardedWithoutAMotionDown() {
        val tracker = PenMotionButtons()
        assertEquals(Transitions(0, primary), tracker.update(1, primary, releaseButton = primary))
    }

    @Test fun devicesAreIndependentAndFocusResetAllowsNextPress() {
        val tracker = PenMotionButtons()
        assertEquals(Transitions(primary, 0), tracker.update(1, primary))
        assertEquals(Transitions(primary, 0), tracker.update(2, primary))
        assertEquals(Transitions(0, primary), tracker.update(1, primary, cancelled = true))
        assertNull(tracker.update(2, primary))
        assertEquals(Transitions(primary, 0), tracker.update(1, primary))
        tracker.clear()
        assertEquals(Transitions(primary, 0), tracker.update(2, primary))
    }
}
