package com.example.fucknotes.desktop.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/** Notes (or a folder) on their way to somewhere else in the window. */
internal class NoteDrag {
    /** Where something can be let go. [accepts] and [drop] get the pointer in the target's own box. */
    class Target(val accepts: (Load) -> Boolean, val drop: (Load, at: Offset, bounds: Rect) -> Unit) { var bounds = Rect.Zero }

    data class Load(val notes: Set<String> = emptySet(), val folder: String? = null, val label: String)

    var load by mutableStateOf<Load?>(null)
        private set
    var pointer by mutableStateOf(Offset.Zero)
        private set
    var over by mutableStateOf<Any?>(null)
        private set
    private val targets = LinkedHashMap<Any, Target>()

    fun register(key: Any, target: Target) { targets[key] = target }
    fun unregister(key: Any) { targets.remove(key); if (over == key) over = null }

    fun start(what: Load, at: Offset) { load = what; move(at) }
    fun move(at: Offset) {
        pointer = at
        val what = load ?: return
        // The smallest box under the pointer: a row lies on its list.
        over = targets.entries.filter { at in it.value.bounds && it.value.accepts(what) }.minByOrNull { it.value.bounds.width * it.value.bounds.height }?.key
    }
    fun end() {
        val what = load
        val target = over?.let(targets::get)
        load = null
        over = null
        if (what != null && target != null) target.drop(what, pointer - target.bounds.topLeft, target.bounds)
    }
    fun cancel() { load = null; over = null }
}

/** Picks [what] up when the pointer drags it. A plain click still arrives as one. */
internal fun Modifier.draggedAs(drag: NoteDrag, key: Any, what: () -> NoteDrag.Load?): Modifier = composed {
    val load by rememberUpdatedState(what)
    val place = remember { arrayOf(Offset.Zero) }
    onGloballyPositioned { place[0] = it.positionInWindow() }.pointerInput(drag, key) {
        detectDragGestures(
            onDragStart = { at -> load()?.let { drag.start(it, place[0] + at) } },
            onDrag = { change, _ -> if (drag.load != null) { change.consume(); drag.move(place[0] + change.position) } },
            onDragEnd = drag::end, onDragCancel = drag::cancel,
        )
    }
}

internal fun Modifier.dropTarget(target: NoteDrag.Target): Modifier = onGloballyPositioned { target.bounds = it.boundsInWindow() }
