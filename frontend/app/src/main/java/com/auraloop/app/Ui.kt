package com.auraloop.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.PI

/** Colours and building blocks shared by every screen. */
object Palette {
    val background = Color.parseColor("#F4F5FB")
    val surface = Color.WHITE
    val ink = Color.parseColor("#14162B")
    val muted = Color.parseColor("#636883")
    val line = Color.parseColor("#E3E5F0")
    val primary = Color.parseColor("#4F46E5")
    val primarySoft = Color.parseColor("#EEEDFD")
    val success = Color.parseColor("#0B7A55")
    val successSoft = Color.parseColor("#E3F5EE")
    val warning = Color.parseColor("#8A4B08")
    val warningSoft = Color.parseColor("#FDF1DC")
    val danger = Color.parseColor("#B42318")
    val dangerSoft = Color.parseColor("#FDECEA")
}

enum class Style { PRIMARY, SECONDARY, QUIET, DANGER }

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.rounded(fill: Int, radius: Int = 16, stroke: Int? = null) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dp(radius).toFloat()
    if (stroke != null) setStroke(dp(1), stroke)
}

fun Context.pressable(shape: Drawable) =
    RippleDrawable(ColorStateList.valueOf(Color.argb(40, 20, 22, 43)), shape, null)

fun below(context: Context, gap: Int = 12) = LinearLayout.LayoutParams(
    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
).apply { bottomMargin = context.dp(gap) }

fun Context.text(value: String, size: Float = 15f, color: Int = Palette.ink,
                 bold: Boolean = false) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    setLineSpacing(0f, 1.15f)
}

fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

/** A white rounded panel with an optional title. */
fun Context.card(title: String? = null, subtitle: String? = null): LinearLayout = column().apply {
    background = rounded(Palette.surface, 18, Palette.line)
    setPadding(dp(18), dp(16), dp(18), dp(16))
    if (title != null) addView(context.text(title, 17f, bold = true), below(context, 4))
    if (subtitle != null) addView(context.text(subtitle, 13f, Palette.muted), below(context, 10))
}

fun Context.button(name: String, style: Style = Style.PRIMARY, action: () -> Unit) =
    Button(this).apply {
        text = name
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        stateListAnimator = null
        minHeight = dp(50)
        minimumHeight = dp(50)
        val (fill, ink, stroke) = when (style) {
            Style.PRIMARY -> Triple(Palette.primary, Color.WHITE, null)
            Style.SECONDARY -> Triple(Palette.primarySoft, Palette.primary, null)
            Style.QUIET -> Triple(Palette.surface, Palette.ink, Palette.line)
            Style.DANGER -> Triple(Palette.dangerSoft, Palette.danger, null)
        }
        setTextColor(ink)
        background = pressable(rounded(fill, 14, stroke))
        setOnClickListener { action() }
    }

fun Context.field(value: String, type: Int, hintText: String = "") = EditText(this).apply {
    setText(value)
    inputType = type
    hint = hintText
    setSingleLine()
    textSize = 16f
    setTextColor(Palette.ink)
    setHintTextColor(Palette.muted)
    background = rounded(Palette.background, 12, Palette.line)
    setPadding(dp(14), dp(12), dp(14), dp(12))
}

/** A small rounded status label. */
fun Context.chip(value: String, ink: Int, fill: Int) = text(value, 12f, ink, true).apply {
    gravity = Gravity.CENTER
    background = rounded(fill, 20)
    setPadding(dp(12), dp(6), dp(12), dp(6))
}

fun Context.meter(percent: Int) =
    ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = percent
        progressTintList = ColorStateList.valueOf(Palette.primary)
        progressBackgroundTintList = ColorStateList.valueOf(Palette.line)
    }

/** Countdown ring with the time left in the middle. */
class RingView(context: Context) : View(context) {
    private var fraction = 0f
    private var center = ""
    private val box = RectF()
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = context.dp(12).toFloat(); color = Palette.line
    }
    private val arc = Paint(track).apply {
        color = Palette.primary; strokeCap = Paint.Cap.ROUND
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.ink; textAlign = Paint.Align.CENTER
        textSize = context.dp(38).toFloat()
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textAlign = Paint.Align.CENTER
        textSize = context.dp(12).toFloat()
    }

    fun set(secondsLeft: Int, total: Int) {
        fraction = if (total > 0) 1f - secondsLeft.toFloat() / total else 0f
        center = "%d:%02d".format(secondsLeft / 60, secondsLeft % 60)
        contentDescription = "$secondsLeft seconds left"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val radius = min(width, height) / 2f - track.strokeWidth
        val x = width / 2f
        val y = height / 2f
        box.set(x - radius, y - radius, x + radius, y + radius)
        canvas.drawArc(box, 0f, 360f, false, track)
        canvas.drawArc(box, -90f, 360f * fraction.coerceIn(0f, 1f), false, arc)
        canvas.drawText(center, x, y + context.dp(10), big)
        canvas.drawText("remaining", x, y + context.dp(32), small)
    }
}

/** Breathing guide: the circle grows for 4 s (inhale) and shrinks for 6 s (exhale). */
class BreathView(context: Context) : View(context) {
    private var startedAt = 0L
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primarySoft }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primary }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.ink; textAlign = Paint.Align.CENTER
        textSize = context.dp(20).toFloat()
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun show(on: Boolean) {
        if (on && visibility != VISIBLE) startedAt = SystemClock.elapsedRealtime()
        visibility = if (on) VISIBLE else GONE
        if (on) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val t = ((SystemClock.elapsedRealtime() - startedAt) % 10_000) / 1000.0
        val inhaling = t < 4
        val progress = if (inhaling) t / 4 else 1 - (t - 4) / 6
        val eased = (1 - cos(progress * PI)) / 2
        val largest = min(width / 2f, (height - context.dp(40)) / 2f)
        val radius = (largest * (0.45 + 0.55 * eased)).toFloat()
        val y = largest
        canvas.drawCircle(width / 2f, y, largest, fill)
        canvas.drawCircle(width / 2f, y, radius * 0.72f, inner)
        canvas.drawText(if (inhaling) "Breathe in" else "Breathe out",
            width / 2f, height - context.dp(10).toFloat(), words)
        if (visibility == VISIBLE) postInvalidateOnAnimation()
    }
}

/** Placeholder profile photo: a simple person outline in a circle. */
class AvatarView(context: Context) : View(context) {
    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primarySoft }
    private val person = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primary }
    private val circle = android.graphics.Path()

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = min(width, height) / 2f
        canvas.drawCircle(x, y, r, back)
        circle.reset()
        circle.addCircle(x, y, r, android.graphics.Path.Direction.CW)
        canvas.save()
        canvas.clipPath(circle)
        canvas.drawCircle(x, y - r * 0.22f, r * 0.30f, person)
        canvas.drawOval(x - r * 0.62f, y + r * 0.22f, x + r * 0.62f, y + r * 1.30f, person)
        canvas.restore()
    }
}

/** One saved test: its real readings, with the median before and the final value after. */
class DropChart(context: Context, series: org.json.JSONArray,
                private val before: Double, private val after: Double) : View(context) {
    private class Point(val t: Float, val hr: Int, val phase: String)
    private val points = (0 until series.length()).map {
        val p = series.getJSONObject(it)
        Point(p.getDouble("t").toFloat(), p.getInt("hr"), p.getString("phase"))
    }
    private val shade = Paint().apply { color = Palette.primarySoft }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = context.dp(2).toFloat() }
    private val level = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat()
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = context.dp(11).toFloat() }

    init {
        contentDescription = "Heart rate graph: $before before, $after after"
    }

    private fun colour(phase: String) = when (phase) {
        "after" -> Palette.success
        "activity" -> Palette.primary
        else -> Palette.muted
    }

    override fun onDraw(canvas: Canvas) {
        if (points.isEmpty()) return
        val top = context.dp(22).toFloat()
        val bottom = height - context.dp(22).toFloat()
        val side = context.dp(5).toFloat()
        val first = points.minOf { it.t }
        val span = maxOf(1f, points.maxOf { it.t } - first)
        val low = minOf(points.minOf { it.hr }.toDouble(), after) - 4
        val high = maxOf(points.maxOf { it.hr }.toDouble(), before) + 4
        fun x(t: Float) = side + (width - 2 * side) * (t - first) / span
        fun y(v: Double) = (bottom - (v - low) / (high - low) * (bottom - top)).toFloat()

        val active = points.filter { it.phase == "activity" }
        if (active.isNotEmpty()) {
            canvas.drawRect(x(active.first().t), top, x(active.last().t), bottom, shade)
        }
        for ((i, p) in points.withIndex()) {
            line.color = colour(p.phase)
            // Lines join readings within one section only, never across a gap.
            val last = points.getOrNull(i - 1)
            if (last != null && last.phase == p.phase && p.t - last.t <= 75) {
                canvas.drawLine(x(last.t), y(last.hr.toDouble()), x(p.t), y(p.hr.toDouble()), line)
            }
            canvas.drawCircle(x(p.t), y(p.hr.toDouble()), context.dp(3).toFloat(), line)
        }
        fun flat(phase: String, value: Double, name: String) {
            val part = points.filter { it.phase == phase }
            if (part.isEmpty()) return
            level.color = colour(phase)
            canvas.drawLine(x(part.first().t), y(value), x(part.last().t), y(value), level)
            words.color = colour(phase)
            words.textAlign = if (phase == "after") Paint.Align.RIGHT else Paint.Align.LEFT
            val at = if (phase == "after") width - side else side
            canvas.drawText("$name $value", at, top - context.dp(8), words)
        }
        flat("before", before, "Before")
        flat("after", after, "After")
        words.color = Palette.muted
        words.textAlign = Paint.Align.CENTER
        for ((phase, name) in listOf("before" to "before", "activity" to "activity",
                "after" to "after")) {
            val part = points.filter { it.phase == phase }
            if (part.isNotEmpty()) {
                val middle = (x(part.first().t) + x(part.last().t)) / 2
                canvas.drawText(name, middle.coerceIn(context.dp(22).toFloat(),
                    width - context.dp(22).toFloat()), height - context.dp(5).toFloat(), words)
            }
        }
    }
}

/** A small square card for one number, with a symbol in a tinted circle. */
fun Context.tile(symbol: String, tint: Int, soft: Int, value: String, label: String): LinearLayout {
    val box = card()
    box.setPadding(dp(14), dp(14), dp(14), dp(14))
    val icon = text(symbol, 16f, tint, true)
    icon.gravity = Gravity.CENTER
    icon.background = rounded(soft, 18)
    icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    box.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)).apply { bottomMargin = dp(10) })
    box.addView(text(value, 18f, bold = true))
    box.addView(text(label, 12f, Palette.muted))
    return box
}

/** One tappable settings line with an arrow. */
fun Context.settingRow(symbol: String, title: String, detail: String,
                       action: () -> Unit): LinearLayout {
    val row = LinearLayout(this)
    row.gravity = Gravity.CENTER_VERTICAL
    row.setPadding(dp(4), dp(12), dp(4), dp(12))
    val icon = text(symbol, 15f, Palette.primary, true)
    icon.gravity = Gravity.CENTER
    icon.background = rounded(Palette.primarySoft, 16)
    row.addView(icon, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(14) })
    val words = column()
    words.addView(text(title, 15f, bold = true))
    if (detail.isNotEmpty()) words.addView(text(detail, 12f, Palette.muted))
    row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
    row.addView(text("›", 22f, Palette.muted))
    row.background = pressable(rounded(Palette.surface, 10))
    row.isClickable = true
    row.setOnClickListener { action() }
    return row
}

/** Tests per day for the last 7 days; the darker part had an HR drop. */
class WeekChart(context: Context, private val days: List<String>,
                private val totals: IntArray, private val drops: IntArray) : View(context) {
    private val all = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C7C4F5") }
    private val good = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primary }
    private val empty = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.line }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textSize = context.dp(11).toFloat()
        textAlign = Paint.Align.CENTER
    }

    init {
        contentDescription = days.indices.joinToString {
            "${days[it]}: ${totals[it]} tests, ${drops[it]} with a drop"
        }
    }

    override fun onDraw(canvas: Canvas) {
        val top = context.dp(18).toFloat()
        val bottom = height - context.dp(20).toFloat()
        val slot = width / days.size.toFloat()
        val bar = min(slot * 0.5f, context.dp(22).toFloat())
        val most = maxOf(3, totals.maxOrNull() ?: 0)
        val round = context.dp(4).toFloat()
        for (i in days.indices) {
            val middle = slot * i + slot / 2
            val left = middle - bar / 2
            val right = middle + bar / 2
            canvas.drawText(days[i], middle, height - context.dp(5).toFloat(), words)
            if (totals[i] == 0) {
                canvas.drawRoundRect(left, bottom - round, right, bottom, round, round, empty)
                continue
            }
            val high = bottom - (bottom - top) * totals[i] / most
            canvas.drawRoundRect(left, high, right, bottom, round, round, all)
            if (drops[i] > 0) {
                val part = bottom - (bottom - top) * drops[i] / most
                canvas.drawRoundRect(left, part, right, bottom, round, round, good)
            }
            canvas.drawText("${drops[i]}/${totals[i]}", middle, high - context.dp(5), words)
        }
    }
}
