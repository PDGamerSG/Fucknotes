package com.example.fucknotes.bench

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.core.view.children
import androidx.ink.authoring.ExperimentalLatencyDataApi
import androidx.ink.authoring.latency.LatencyDataCallback
import com.example.fucknotes.ui.common.Milestones
import java.io.File
import java.lang.ref.WeakReference

/**
 * Writes down every frame the window draws and every milestone the app reaches, all on the
 * monotonic clock the injected input uses, so a script can say what followed what.
 *
 * `dumpsys gfxinfo` keeps only the last 120 frames; this keeps them all. It is a provider because
 * those start before the application does, and so nothing in the app has to know about it.
 */
class BenchRecorder : ContentProvider(), Application.ActivityLifecycleCallbacks {

    override fun onCreate(): Boolean {
        val app = context!!.applicationContext as Application
        app.registerActivityLifecycleCallbacks(this)
        Milestones.listener = ::mark
        mark("begin")
        return true
    }

    private val onFrame = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
        val gpu = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.GPU_DURATION) else 0
        val deadline = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else 0
        write(
            "F ${metrics.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)} " +
                "${metrics.getMetric(FrameMetrics.VSYNC_TIMESTAMP)} " +
                "${metrics.getMetric(FrameMetrics.TOTAL_DURATION)} $deadline $gpu " +
                "${metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION)} " +
                "${metrics.getMetric(FrameMetrics.ANIMATION_DURATION)} " +
                "${metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)} " +
                "${metrics.getMetric(FrameMetrics.DRAW_DURATION)} " +
                "${metrics.getMetric(FrameMetrics.SYNC_DURATION)} " +
                "${metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)} $dropped"
        )
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        activity.window.addOnFrameMetricsAvailableListener(onFrame, handler)
        window = WeakReference(activity.window)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        private val thread = HandlerThread("bench-recorder").apply { start() }
        private val handler = Handler(thread.looper)
        private val lines = ArrayList<String>()
        private var window = WeakReference<Window>(null)

        /** Has Ink report, for the page on screen, when each pen sample arrived and was painted. */
        @OptIn(ExperimentalLatencyDataApi::class)
        fun watchPen(): Boolean {
            fun find(view: View?): View? = view?.takeIf { it.javaClass.name.endsWith(".InProgressShapesView") }
                ?: (view as? ViewGroup)?.children?.firstNotNullOfOrNull(::find)
            val ink = find(window.get()?.decorView) ?: return false
            // Public in the library's bytecode but hidden from Kotlin; bench-rules.pro keeps it.
            val setter = ink.javaClass.getMethod("setLatencyDataCallback", LatencyDataCallback::class.java)
            setter.invoke(ink, LatencyDataCallback { data ->
                write(
                    "L ${data.eventAction} ${data.osDetectsEvent} ${data.strokesViewGetsAction} " +
                        "${data.canvasFrontBufferStrokesRenderHelperData.finishesDrawCalls} ${data.estimatedPixelPresentationTime}"
                )
            })
            return true
        }

        /** A name, when it happened, and what the process had used by then. */
        fun mark(name: String) = write("M ${System.nanoTime()} ${used()} $name")

        /**
         * Work rather than time, because time also measures whatever else the machine is doing:
         * milliseconds of processor for the process, nanoseconds for the thread that draws, bytes
         * allocated, and bytes handed to the file system.
         */
        fun used(): String {
            val main = text("/proc/self/task/${Process.myPid()}/schedstat").substringBefore(' ').ifBlank { "0" }
            val written = text("/proc/self/io").lineSequence().firstOrNull { it.startsWith("wchar:") }?.substringAfter(": ") ?: "0"
            return "${Process.getElapsedCpuTime()} $main ${Debug.getRuntimeStat("art.gc.bytes-allocated")} $written"
        }

        private fun text(path: String) = runCatching { File(path).readText().trim() }.getOrDefault("")

        private fun write(line: String) = synchronized(lines) { lines.add(line); Unit }

        fun clear() {
            synchronized(lines) { lines.clear() }
            mark("begin")
        }

        /** Frames reach the listener a little after they are drawn, so this goes through its queue. */
        fun save(context: Context, name: String, done: () -> Unit) = handler.postDelayed({
            mark("end")
            val text = synchronized(lines) { lines.joinToString("\n") }
            File(context.getExternalFilesDir(null), name).writeText(text)
            done()
        }, 200)
    }
}
