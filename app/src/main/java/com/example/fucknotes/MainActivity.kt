package com.example.fucknotes

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.rememberNavController
import com.example.fucknotes.data.repo.SettingsRepository
import com.example.fucknotes.data.model.PenButton
import com.example.fucknotes.input.PenButtonEvent
import com.example.fucknotes.input.PenInputBus
import com.example.fucknotes.input.PenMotionButtons
import com.example.fucknotes.input.PenPresses
import com.example.fucknotes.input.PenRelayEvents
import com.example.fucknotes.ui.nav.FucknotesNavGraph
import com.example.fucknotes.ui.theme.FucknotesTheme
import java.util.Locale

/**
 * Single-activity host.
 *
 * It extends [FragmentActivity] because `BiometricPrompt` needs a fragment host to attach to when
 * a locked note is opened.
 */
class MainActivity : FragmentActivity() {
    private val documentOpen by lazy {
        androidx.lifecycle.ViewModelProvider(this)[DocumentOpenViewModel::class.java]
    }


    private val penMotionButtons = PenMotionButtons()

    private val penPresses = PenPresses()

    private val penRelayEvents = PenRelayEvents(penPresses)

    private val penRelay = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != PEN_RELAY_ACTION || !hasWindowFocus()) return
            val button = when (intent.getStringExtra("button")) {
                "primary" -> PenButton.PRIMARY
                "secondary" -> PenButton.SECONDARY
                else -> return
            }
            val down = when (intent.getStringExtra("edge")) {
                "down" -> true
                "up" -> false
                else -> return
            }
            PenInputBus.recordRelayEvent(button, down)
            val now = SystemClock.uptimeMillis()
            val event = if (down) penRelayEvents.down(button, RELAY_DEVICE, now)
            else penRelayEvents.up(button, RELAY_DEVICE, now)
            event?.let(PenInputBus::emit)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        goFullscreen()

        if (BuildConfig.DEBUG) ServiceLocator.sync(this).acceptDebugIntent(intent)
        documentOpen.acceptInitial(intent)

        val settingsRepo = ServiceLocator.settings(this)

        setContent {
            val settings by settingsRepo.settings
                .collectAsStateWithLifecycle(initialValue = SettingsRepository.Settings())

            val document by documentOpen.state.collectAsStateWithLifecycle()

            LaunchedEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            FucknotesTheme(
                themeMode = settings.themeMode,
                accent = settings.accent,
                dynamicColor = settings.dynamicColor,
                darkReader = settings.darkReader,
                fontScalePercent = settings.fontScalePercent,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // The surface itself stays full-bleed so its colour reaches every corner,
                    // including behind a notch; the UI inside keeps clear of the cutout. With the
                    // status bar hidden there is no bar left to hide the camera behind, and the
                    // window is laid out through it, so without this a top-bar icon would sit
                    // under the lens.
                    Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout)) {
                        FucknotesNavGraph(
                            navController = rememberNavController(),
                            openNoteId = document.noteId,
                            onOpenNoteHandled = {
                                documentOpen.consumed()
                                setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            },
                        )
                        document.wordFile?.let { file ->
                            com.example.fucknotes.ui.document.ImportChoiceDialog(documentOpen::consumed) { asDocument ->
                                documentOpen.openWord(file, asDocument)
                            }
                        }
                        val importError = document.error
                        val importProgress = document.progress
                        if (importError != null) {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = documentOpen::consumed,
                                title = { androidx.compose.material3.Text("Import failed") },
                                text = {
                                    com.example.fucknotes.ui.common.ImmersiveDialogWindow()
                                    androidx.compose.material3.Text(importError)
                                },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(onClick = documentOpen::consumed) {
                                        androidx.compose.material3.Text("Close")
                                    }
                                },
                            )
                        } else if (importProgress != null) {
                            com.example.fucknotes.ui.components.ProgressDialog(
                                title = when {
                                    "PDF" in importProgress -> "Importing PDF"
                                    "presentation" in importProgress || "slide" in importProgress -> "Importing presentation"
                                    else -> "Importing document"
                                },
                                message = importProgress,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (BuildConfig.DEBUG) ServiceLocator.sync(this).acceptDebugIntent(intent)
        documentOpen.accept(intent)
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this, penRelay, IntentFilter(PEN_RELAY_ACTION),
            android.Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED,
        )
        // Optional PDF copies catch up when their export interval has elapsed.
        ServiceLocator.drive(this).syncIfDue()
    }

    override fun onStop() {
        unregisterReceiver(penRelay)
        super.onStop()
    }

    /** Xiaomi Pen buttons arrive as Android stylus key events on some firmware versions. */
    // ComponentActivity's library annotation is broader than this public Android override.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val button = penButtonFor(event)
        val device = event.device ?: InputDevice.getDevice(event.deviceId)
        val isStandardStylusButton = event.keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY ||
            event.keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY ||
            event.keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY ||
            event.keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL
        val isStylusSource = event.isFromSource(InputDevice.SOURCE_STYLUS) ||
            device?.sources?.and(InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS
        PenInputBus.recordKeyEvent(
            event,
            button.takeIf { isXiaomiPen(device) || isStandardStylusButton || isStylusSource },
        )
        if (button != null && (isXiaomiPen(device) || isStandardStylusButton || isStylusSource)) {
            val identity = penKeyIdentity(event, button)
            val now = event.eventTime
            // Down and up can come from different endpoints, a repeat can follow a hold, and
            // some firmware sends only an up: PenPresses sorts those into single presses.
            val transition = when (event.action) {
                KeyEvent.ACTION_DOWN -> penPresses.keyDown(button, identity, now, repeat = event.repeatCount > 0)
                KeyEvent.ACTION_MULTIPLE -> penPresses.keyMultiple(button, now)
                KeyEvent.ACTION_UP -> penPresses.keyUp(button, identity, now, cancelled = event.isCanceled)
                else -> null
            }
            transition?.let(PenInputBus::emit)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Other Xiaomi firmware exposes the same buttons as stylus motion button events. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        PenInputBus.recordMotionEvent(event)
        if (handlePenMotion(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    /** A few Xiaomi ROMs route the button state through the normal stylus touch stream. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        PenInputBus.recordMotionEvent(event)
        if (handlePenMotion(event)) return true
        return super.dispatchTouchEvent(event)
    }

    private fun handlePenMotion(event: MotionEvent): Boolean {
        val device = event.device ?: InputDevice.getDevice(event.deviceId)
        val isStylusSource = event.isFromSource(InputDevice.SOURCE_STYLUS) ||
            device?.sources?.and(InputDevice.SOURCE_STYLUS) == InputDevice.SOURCE_STYLUS
        val isPenMouseSource = event.isFromSource(InputDevice.SOURCE_MOUSE) && isXiaomiPen(device)
        if (!isXiaomiPen(device) && !isStylusSource && !isPenMouseSource) return false

        val deviceId = event.deviceId
        val state = event.buttonState
        val action = event.actionMasked
        val actionButton = penMotionMask(event.actionButton)
        val transitions = penMotionButtons.update(
            deviceId = deviceId,
            buttons = penMotionMask(state),
            pressButton = if (action == MotionEvent.ACTION_BUTTON_PRESS) actionButton else 0,
            releaseButton = if (action == MotionEvent.ACTION_BUTTON_RELEASE) actionButton else 0,
            cancelled = action == MotionEvent.ACTION_CANCEL,
            // The tip leaving the glass or hover range can omit the still-held side switch.
            preserveUnreported = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_HOVER_EXIT,
        )
        if (transitions != null) {
            val identity = deviceId.toLong() shl 32
            for (button in PenButton.entries) {
                if (transitions.released and button.motionMask != 0) {
                    penPresses.motionRelease(button, identity, event.eventTime)?.let(PenInputBus::emit)
                }
                if (transitions.pressed and button.motionMask != 0) {
                    penPresses.motionPress(button, identity, event.eventTime)?.let(PenInputBus::emit)
                }
            }
        }

        // Button press/release packets have no useful pointer data and must not reach the ink
        // surface. ACTION_MOVE/ACTION_DOWN still pass through so the pen can continue writing.
        return action == MotionEvent.ACTION_BUTTON_PRESS || action == MotionEvent.ACTION_BUTTON_RELEASE ||
            (isPenMouseSource && action == MotionEvent.ACTION_DOWN && state != 0)
    }

    // Only pen-sourced navigation keys reach this mapping; gestures use Compose BackHandler.
    @SuppressLint("GestureBackNavigation")
    private fun penButtonFor(event: KeyEvent): PenButton? = when (event.keyCode) {
        KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY -> PenButton.PRIMARY
        KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY -> PenButton.SECONDARY
        KeyEvent.KEYCODE_STYLUS_BUTTON_TERTIARY -> PenButton.TERTIARY
        KeyEvent.KEYCODE_STYLUS_BUTTON_TAIL -> PenButton.TERTIARY

        // Xiaomi Focus/Smart Pen HID descriptors commonly expose the controls as consecutive
        // function keys. Supporting all three ranges covers Android keyboard-layout variants.
        KeyEvent.KEYCODE_F13, KeyEvent.KEYCODE_F16, KeyEvent.KEYCODE_F19, KeyEvent.KEYCODE_F22 -> PenButton.PRIMARY
        KeyEvent.KEYCODE_F14, KeyEvent.KEYCODE_F17, KeyEvent.KEYCODE_F20, KeyEvent.KEYCODE_F23 -> PenButton.SECONDARY
        KeyEvent.KEYCODE_F15, KeyEvent.KEYCODE_F18, KeyEvent.KEYCODE_F21, KeyEvent.KEYCODE_F24 -> PenButton.TERTIARY

        // Some firmware uses gamepad-style HID usages for its side switches.
        KeyEvent.KEYCODE_BUTTON_A -> PenButton.PRIMARY
        KeyEvent.KEYCODE_BUTTON_B -> PenButton.SECONDARY
        KeyEvent.KEYCODE_BUTTON_C -> PenButton.TERTIARY
        KeyEvent.KEYCODE_BUTTON_1, KeyEvent.KEYCODE_BUTTON_4, KeyEvent.KEYCODE_BUTTON_7 -> PenButton.PRIMARY
        KeyEvent.KEYCODE_BUTTON_2, KeyEvent.KEYCODE_BUTTON_5, KeyEvent.KEYCODE_BUTTON_8 -> PenButton.SECONDARY
        KeyEvent.KEYCODE_BUTTON_3, KeyEvent.KEYCODE_BUTTON_6, KeyEvent.KEYCODE_BUTTON_9 -> PenButton.TERTIARY
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> PenButton.PRIMARY
        KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2 -> PenButton.SECONDARY
        KEYCODE_BUTTON_R3 -> PenButton.TERTIARY

        // A keyboard-profiled pen can fall back to navigation keys. These are handled only when
        // the source device is identified as a pen, so a normal keyboard's Back key is untouched.
        KeyEvent.KEYCODE_BACK -> PenButton.PRIMARY
        KeyEvent.KEYCODE_FORWARD -> PenButton.SECONDARY
        KeyEvent.KEYCODE_MENU -> PenButton.TERTIARY

        // The connected 2410CRP4CI tablet currently translates the Focus Pen's primary
        // HID switch to PAGE_DOWN (keyCode 93, Linux scan code 109). Other firmware uses
        // PAGE_UP for the second switch, so keep both navigation translations pen-scoped.
        KeyEvent.KEYCODE_PAGE_DOWN -> PenButton.PRIMARY
        KeyEvent.KEYCODE_PAGE_UP -> PenButton.SECONDARY

        // The standalone Focus Pen HID advertises KEY_KPPLUS (Linux code 78), which Android
        // translates to NUMPAD_ADD on some tablet builds.
        KeyEvent.KEYCODE_NUMPAD_ADD -> PenButton.PRIMARY
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> PenButton.SECONDARY
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> PenButton.TERTIARY

        else -> when {
            event.keyCode in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16 ->
                when ((event.keyCode - KeyEvent.KEYCODE_BUTTON_1) % 3) {
                    0 -> PenButton.PRIMARY
                    1 -> PenButton.SECONDARY
                    else -> PenButton.TERTIARY
                }
            else -> when (event.scanCode) {
                XIAOMI_PRIMARY_SCAN_CODE, XIAOMI_PRIMARY_PAGE_SCAN_CODE,
                SCAN_F13, SCAN_F16, SCAN_F19 -> PenButton.PRIMARY
                XIAOMI_SECONDARY_SCAN_CODE, XIAOMI_SECONDARY_HID_SCAN_CODE,
                XIAOMI_SECONDARY_LEGACY_SCAN_CODE,
                SCAN_F14, SCAN_F17, SCAN_F20 -> PenButton.SECONDARY
                XIAOMI_TERTIARY_SCAN_CODE, SCAN_F15, SCAN_F18, SCAN_F21 -> PenButton.TERTIARY
                // A few Xiaomi ROMs report KEYCODE_UNKNOWN with no usable scan code. A pen has
                // one physical control on those builds, so route it to Primary instead of losing
                // the press entirely.
                else -> if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN &&
                    isXiaomiPen(event.device ?: InputDevice.getDevice(event.deviceId))
                ) {
                    PenButton.PRIMARY
                } else {
                    null
                }
            }
        }
    }

    private fun penKeyIdentity(event: KeyEvent, button: PenButton): Long {
        // The Focus Pen can translate one physical switch to different Android keycodes (and, on
        // some firmware, different scan representations) between down and up. The mapped button
        // is the stable physical identity; the raw key/scan values remain visible in diagnostics.
        return (event.deviceId.toLong() shl 32) xor (button.ordinal + 1).toLong()
    }

    private fun isXiaomiPen(device: InputDevice?): Boolean {
        if (device == null) return false
        val name = device.name.orEmpty().lowercase(Locale.ROOT)
        // Focus Pen currently identifies as vendor 0x0022/product 0x4d80. Keep the name checks
        // for older Android releases where vendorId/productId were not populated on Bluetooth HID.
        val isFocusPenHid = device.vendorId == XIAOMI_VENDOR_ID && device.productId == XIAOMI_PRODUCT_ID
        return isFocusPenHid || name.contains("xiaomi") ||
            name.contains("mi pen") ||
            name.contains("smart pen") ||
            name.contains("focus pen") ||
            name.contains("stylus")
    }

    override fun onPause() {
        resetPenInput()
        super.onPause()
    }

    private fun resetPenInput() {
        // Permission dialogs and app switches can take focus while a button is held.
        penPresses.reset(SystemClock.uptimeMillis())
        penMotionButtons.clear()
        PenInputBus.emit(PenButtonEvent.Reset)
    }

    private val PenButton.motionMask: Int get() = 1 shl ordinal

    private fun penMotionMask(state: Int): Int {
        val primary = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_PRIMARY
        val secondary = MotionEvent.BUTTON_STYLUS_SECONDARY or MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_BACK
        val tertiary = STYLUS_TERTIARY_BUTTON_MASK or MotionEvent.BUTTON_TERTIARY or MotionEvent.BUTTON_FORWARD
        var mask = 0
        if (state and primary != 0) mask = mask or PenButton.PRIMARY.motionMask
        if (state and secondary != 0) mask = mask or PenButton.SECONDARY.motionMask
        if (state and tertiary != 0) mask = mask or PenButton.TERTIARY.motionMask
        return mask
    }

    /**
     * The bars come back whenever the window loses focus — a permission dialog, the biometric
     * sheet, the recents switcher, the notification shade. Re-hiding on every focus gain is what
     * makes the fullscreen stick instead of lasting until the first interruption.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goFullscreen()
        else resetPenInput()
    }

    /**
     * Hides the status and navigation bars for good.
     *
     * A page of handwriting wants the whole panel, and the navigation bar sits exactly where the
     * hand rests. `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` keeps them reachable: a swipe from the
     * edge floats them over the page, and they retreat on their own — so nothing is lost, and a
     * stray swipe cannot permanently resize the writing surface.
     */
    private fun goFullscreen() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun Intent.noteIdExtra(): Long? =
        getLongExtra(EXTRA_OPEN_NOTE_ID, -1L).takeIf { it > 0 }

    companion object {
        const val EXTRA_OPEN_NOTE_ID = "open_note_id"
        private const val PEN_RELAY_ACTION = "com.example.fucknotes.FOCUS_PEN_BUTTON"
        private const val RELAY_DEVICE = Long.MIN_VALUE
        private const val STYLUS_TERTIARY_BUTTON_MASK = 128
        private const val XIAOMI_PRIMARY_SCAN_CODE = 78
        // Android commonly exposes Linux KEY_PAGEUP as 104; some builds expose the raw HID
        // usage 0x4b (75), while older mappings used the adjacent 0x4a (74).
        private const val XIAOMI_SECONDARY_SCAN_CODE = 104
        private const val XIAOMI_SECONDARY_HID_SCAN_CODE = 75
        private const val XIAOMI_SECONDARY_LEGACY_SCAN_CODE = 74
        private const val XIAOMI_TERTIARY_SCAN_CODE = 55
        private const val XIAOMI_PRIMARY_PAGE_SCAN_CODE = 109
        private const val SCAN_F13 = 183
        private const val SCAN_F14 = 184
        private const val SCAN_F15 = 185
        private const val SCAN_F16 = 186
        private const val SCAN_F17 = 187
        private const val SCAN_F18 = 188
        private const val SCAN_F19 = 189
        private const val SCAN_F20 = 190
        private const val SCAN_F21 = 191
        // Android exposes R1/R2 constants but omits R3 even though the key code is defined.
        private const val KEYCODE_BUTTON_R3 = 105
        private const val XIAOMI_VENDOR_ID = 0x0022
        private const val XIAOMI_PRODUCT_ID = 0x4d80
    }
}
