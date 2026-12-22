package com.example.fucknotes.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import javax.swing.JComponent
import javax.swing.JRootPane

// What differs between the systems. Everything here is asked for politely: where a system does not
// know it, the window is simply a plain one.

/** The page runs up under the title bar, as in the system's own apps. */
internal fun blendTitleBar(root: JRootPane, dark: Boolean) {
    if (platform != "macos") return
    root.putClientProperty("apple.awt.fullWindowContent", true)
    root.putClientProperty("apple.awt.transparentTitleBar", true)
    root.putClientProperty("apple.awt.windowTitleVisible", false)
    root.putClientProperty("apple.awt.windowAppearance", if (dark) "NSAppearanceNameDarkAqua" else "NSAppearanceNameAqua")
}

/** Gives the title bar of Windows 11 the colour of the app's top strip; Windows 10 knows light and dark. */
internal fun tintTitleBar(window: Window, dark: Boolean, bar: Color, text: Color) {
    if (platform != "windows") return
    runCatching {
        val set = NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        val handle: Pointer = Native.getComponentPointer(window)
        fun attribute(id: Int, value: Int) { set.invokeInt(arrayOf(handle, id, IntByReference(value), 4)) }
        fun bgr(color: Color) = color.toArgb().let { (it and 0xFF shl 16) or (it and 0xFF00) or (it ushr 16 and 0xFF) }
        attribute(20, if (dark) 1 else 0)
        attribute(35, bgr(bar))
        attribute(36, bgr(text))
    }
}

/** Whether the system was told to move less. Takes a moment: not for the main thread. */
internal fun systemWantsLessMotion(): Boolean = runCatching {
    when (platform) {
        "macos" -> output("defaults", "read", "com.apple.universalaccess", "reduceMotion") == "1"
        "windows" -> {
            val animated = IntByReference(1)
            NativeLibrary.getInstance("user32").getFunction("SystemParametersInfoW").invokeInt(arrayOf(0x1042, 0, animated, 0))
            animated.value == 0
        }
        else -> output("gsettings", "get", "org.gnome.desktop.interface", "enable-animations") == "false"
    }
}.getOrDefault(false)

internal fun output(vararg command: String): String {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    if (!process.waitFor(3, TimeUnit.SECONDS)) { process.destroyForcibly(); return "" }
    return process.inputStream.bufferedReader().readText().trim()
}

/** Whether enough of the title bar would show to take hold of it. A screen may be gone since. */
internal fun onScreen(place: WindowPlace): Boolean {
    val bar = Rectangle(place.x, place.y, place.width, 40)
    return GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { screen ->
        screen.defaultConfiguration.bounds.intersection(bar).let { it.width > 120 && it.height > 10 }
    }
}

/** macOS trackpad gestures reach Swing through Apple's JDK adapter, not pointer events. */
internal fun macPinch(component: JComponent, zoom: (Float) -> Unit): (() -> Unit)? = runCatching {
    val base = "com.apple.eawt.event"
    val listener = Class.forName("$base.GestureListener")
    val magnify = Class.forName("$base.MagnificationListener")
    val amount = Class.forName("$base.MagnificationEvent").getMethod("getMagnification")
    val utilities = Class.forName("$base.GestureUtilities")
    val proxy = Proxy.newProxyInstance(magnify.classLoader, arrayOf(magnify)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args.firstOrNull()
            "toString" -> "Desktop magnification listener"
            "magnify" -> {
                val factor = (1 + (amount.invoke(args[0]) as Double)).toFloat().coerceAtLeast(0.1f)
                zoom(factor)
                null
            }
            else -> null
        }
    }
    utilities.getMethod("addGestureListenerTo", JComponent::class.java, listener).invoke(null, component, proxy)
    val remove: () -> Unit = {
        utilities.getMethod("removeGestureListenerFrom", JComponent::class.java, listener).invoke(null, component, proxy)
    }
    remove
}.getOrNull()
