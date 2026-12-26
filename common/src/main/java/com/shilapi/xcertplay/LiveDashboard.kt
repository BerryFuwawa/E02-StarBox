package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import com.e02.starbox.example.DiPlayNavigationInput.DashboardFrame
import com.e02.starbox.example.DiPlayNavigationInput.VisualAnchor
import com.e02.starbox.navigationreceiver.DiPlayProjectionLanes
import com.e02.starbox.navigationreceiver.AmapDashboardMarkers
import com.e02.starbox.example.E02PlayRouteFeed
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Reads live dashboard cues in memory and releases the captured frame. */
internal object LiveDashboard {
    private val writer = Executors.newSingleThreadExecutor()

    // Keep the scratch bitmap on the projection reader thread. In the usual fullscreen
    // path the capture is already 1280 x 720 and the scratch bitmap is never allocated.
    private class FittedDashboard {
        private val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap)
        private val bounds = Rect(0, 0, 1280, 720)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        fun restore(frame: Bitmap, area: Rect): Bitmap {
            canvas.drawBitmap(frame, area, bounds, paint)
            return bitmap
        }
    }

    private data class DashboardReading(
        val anchor: VisualAnchor, val lanes: DiPlayProjectionLanes?, val markers: AmapDashboardMarkers?,
        val panelWidth: Int, val fullMap: Boolean
    )

    fun watchDashboard(
        feed: E02PlayRouteFeed,
        projection: Any,
        handler: Handler,
        current: () -> Boolean,
        renderedFrames: () -> Long?,
        nextFrame: ((Bitmap?) -> Unit) -> Unit,
    ) {
        var lastFrame: Long? = null
        var previous: DashboardReading? = null
        val reader by lazy { AmapDashboardMarkers.Reader() }
        val fitted by lazy { FittedDashboard() }
        val zoom by lazy { DashboardZoom() }

        fun scan() {
            if (!current()) {
                return
            }
            fun selected(@Suppress("UNUSED_PARAMETER") session: Any?, anchor: VisualAnchor?) {
                handler.post poll@{
                    if (!current()) {
                        return@poll
                    }
                    val started = SystemClock.elapsedRealtime()
                    fun again() {
                        val delay = if (anchor != null)
                            (750L - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(200L) else 950L
                        handler.postDelayed({ scan() }, delay)
                    }
                    if (anchor == null) {
                        previous = null
                    }
                    if (anchor == null || anchor.sampleOnly) {
                        again()
                        return@poll
                    }
                    val rendered = renderedFrames()
                    if (rendered == null || rendered == lastFrame) {
                        again()
                        return@poll
                    }
                    if (lastFrame?.let { rendered < it } == true) previous = null
                    lastFrame = rendered
                    nextFrame { frame ->
                        if (!current()) {
                            frame?.recycle()
                            return@nextFrame
                        }
                        lastFrame = renderedFrames() ?: rendered
                        writer.execute {
                            var cues: AmapDashboardMarkers? = null
                            var panelWidth = 0
                            var stage = DashboardFrame.CAPTURE_FAILED
                            val row = try {
                                frame?.let {
                                    val area = DiPlayProjectionLanes.dashboardContent(frame)
                                    val fit = (frame.width != 1280 || frame.height != 720) &&
                                        DiPlayProjectionLanes.canNormalize(area)
                                    val content = if (fit) fitted.restore(frame, area) else frame
                                    val image = zoom.restore(content)
                                    panelWidth = zoom.panelWidth()
                                    val split = reader.read(image, panelWidth != 0, fit)
                                    val markers = split ?: if (panelWidth == 0) reader.readFullMap(image, fit) else null
                                    cues = markers
                                    stage = when {
                                        markers == null -> DashboardFrame.OTHER_LAYOUT
                                        split == null -> DashboardFrame.AMAP_FULL
                                        fit || panelWidth != 0 -> DashboardFrame.AMAP_FITTED
                                        else -> DashboardFrame.AMAP_SPLIT
                                    }
                                    val lanes = when {
                                        stage == DashboardFrame.AMAP_FULL -> zoom.panels.fullMapPanel(image)
                                        panelWidth != 0 -> zoom.lanes(content)
                                        fit -> zoom.panels.find(image, DiPlayProjectionLanes.dashboardContent(image))
                                            ?: zoom.panels.find(frame, area)
                                        else -> zoom.panels.find(frame, area)
                                    }
                                    lanes
                                }
                            } finally { frame?.recycle() }
                            fun publish(confirmed: DiPlayProjectionLanes?, rolling: Int) {
                                feed.dailyVisual(projection, anchor, row?.turn(), confirmed?.actions(),
                                    confirmed?.recommendations(), if (rolling > 0) 5 else cues?.status ?: 0,
                                    if (rolling > 0) rolling else cues?.seconds ?: 0,
                                    cues?.takeIf { it.routeCamera }?.cameraKind, stage,
                                    if (rolling > 0) 8 else cues?.lightDirection ?: 0)
                            }
                            handler.post found@{
                                if (!current()) {
                                    return@found
                                }
                                run {
                                    val fullMap = stage == DashboardFrame.AMAP_FULL
                                    val old = previous?.takeIf { it.fullMap == fullMap && anchor.follows(it.anchor) }
                                    if (!anchor.sampleOnly) {
                                        val priorRow = old?.takeIf { DashboardZoom.sameLanePanel(it.panelWidth, panelWidth) }?.lanes
                                        val priorMarkers = old?.takeIf { it.panelWidth == panelWidth }?.markers
                                        publish(row?.takeIf { priorRow != null && it.sameDashboardRow(priorRow) },
                                            cues?.continuedGreen(priorMarkers) ?: 0)
                                    }
                                    previous = if (!anchor.sampleOnly && (row != null || cues != null))
                                        DashboardReading(anchor, row, cues, panelWidth, fullMap) else null
                                    again()
                                    return@found
                                }
                            }
                        }
                    }
                }
            }
            feed.dailyAnchor(projection, ::selected)
        }
        scan()
    }

    fun capture(surface: SurfaceView?, texture: TextureView?, handler: Handler, received: (Bitmap?) -> Unit) {
        val view = surface ?: texture
        if (view == null || view.width <= 0 || view.height <= 0) {
            received(null)
            return
        }
        val scale = minOf(1.0, 1280.0 / maxOf(view.width, view.height))
        val width = (view.width * scale).roundToInt().coerceAtLeast(1)
        val height = (view.height * scale).roundToInt().coerceAtLeast(1)
        if (surface == null) {
            received(texture?.takeIf { it.isAvailable }?.getBitmap(width, height))
            return
        }
        val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(surface, frame, { result ->
                if (result == PixelCopy.SUCCESS) received(frame)
                else {
                    frame.recycle()
                    received(null)
                }
            }, handler)
        } catch (detached: IllegalArgumentException) {
            frame.recycle()
            received(null)
        }
    }

}
