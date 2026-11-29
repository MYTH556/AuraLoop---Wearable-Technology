package com.auraloop.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View

/** The last 5 minutes of heart rate readings. */
class HrGraph(context: Context) : View(context) {
    private val points = ArrayList<Pair<Long, Int>>()

    /** The saved resting heart rate, drawn as a dotted line. Null hides it. */
    var resting: Double? = null
        set(value) {
            if (field != value) { field = value; invalidate() }
        }
    private val restLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.success; style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat()
        strokeCap = Paint.Cap.ROUND
        pathEffect = android.graphics.DashPathEffect(
            floatArrayOf(context.dp(2).toFloat(), context.dp(6).toFloat()), 0f)
    }
    private val restText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.success; textSize = context.dp(11).toFloat()
        textAlign = Paint.Align.RIGHT
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.primary; strokeWidth = context.dp(2).toFloat()
    }
    private val grid = Paint().apply { color = Palette.line; strokeWidth = context.dp(1).toFloat() }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textSize = context.dp(11).toFloat()
    }

    fun add(hr: Int) {
        val now = SystemClock.elapsedRealtime()
        points.add(now to hr)
        points.removeAll { now - it.first > WINDOW_MS }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = context.dp(18).toFloat()
        val bottom = height - context.dp(20).toFloat()
        val dot = context.dp(4).toFloat()
        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2
            canvas.drawLine(0f, y, width.toFloat(), y, grid)
        }
        // The scale always includes the resting line.
        val rest = resting
        val values = points.map { it.second.toDouble() } + listOfNotNull(rest)
        if (values.isEmpty()) {
            canvas.drawText("No heart rate readings yet", 0f, height - 4f, text)
            return
        }
        val spare = if (points.isEmpty()) 15 else 5
        val low = Math.floor(values.min()).toInt() - spare
        val high = Math.ceil(values.max()).toInt() + spare
        if (rest != null) {
            val level = bottom - ((rest - low) / (high - low)).toFloat() * (bottom - top)
            val path = android.graphics.Path()
            path.moveTo(0f, level)
            path.lineTo(width.toFloat(), level)
            canvas.drawPath(path, restLine)
            canvas.drawText("┈ resting ${Math.round(rest)} bpm", width.toFloat(),
                top - context.dp(5), restText)
        }
        if (points.isEmpty()) {
            canvas.drawText("No heart rate readings yet", 0f, height - 4f, text)
            return
        }
        val now = SystemClock.elapsedRealtime()
        fun x(t: Long) = dot + (width - 2 * dot) * (1f - (now - t).toFloat() / WINDOW_MS)
        fun y(v: Int) = bottom - (v - low).toFloat() / (high - low) * (bottom - top)
        for (i in points.indices) {
            val (t, v) = points[i]
            // Don't draw a line across a gap in the data.
            if (i > 0 && t - points[i - 1].first < MAX_LINK_MS) {
                canvas.drawLine(x(points[i - 1].first), y(points[i - 1].second), x(t), y(v), line)
            }
            canvas.drawCircle(x(t), y(v), dot, line)
        }
        canvas.drawText("$high bpm", 0f, top - context.dp(5), text)
        canvas.drawText("$low bpm  ·  last 5 minutes", 0f, height - 4f, text)
    }

    private companion object {
        const val WINDOW_MS = 300_000L
        const val MAX_LINK_MS = 75_000L
    }
}
