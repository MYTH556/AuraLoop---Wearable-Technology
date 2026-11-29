package com.auraloop.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min

/** Full-screen follow-along guide for paced breathing: 4 s in, 6 s out. */
class BreathCoach(private val activity: Activity, private val onUnwell: () -> Unit) {
    private var dialog: Dialog? = null
    private var timeLeft: TextView? = null
    private var active = false
    private var closedByUser = false
    private var secondsLeft: Int? = null
    private var voiceOn = true
    private var voiceReady = false
    private var voice: TextToSpeech? = null

    init {
        voice = TextToSpeech(activity.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = voice?.setLanguage(Locale.US)
                voiceReady = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    /** Called with every status from the backend. */
    fun update(breathing: Boolean, phase: String, left: Int?) {
        secondsLeft = left
        if (breathing) {
            active = true
            if (dialog == null && !closedByUser) open()
            showTime()
        } else {
            val finished = active && dialog != null &&
                    (phase == "settle" || phase == "post")
            active = false
            closedByUser = false
            close()
            if (finished) say("Well done. Now sit still and relax.")
        }
    }

    /** The "Open breathing guide" button. */
    fun reopen() {
        closedByUser = false
        if (active && dialog == null) {
            open()
            showTime()
        }
    }

    fun release() {
        close()
        voice?.shutdown()
        voice = null
    }

    private fun close() {
        dialog?.dismiss()
        dialog = null
        timeLeft = null
    }

    private fun leave() {
        closedByUser = true
        voice?.stop()
        close()
    }

    private fun say(words: String) {
        if (voiceOn && voiceReady) voice?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "breath")
    }

    private fun showTime() {
        val left = secondsLeft
        timeLeft?.text = if (left == null) ""
            else "%d:%02d left".format(left / 60, left % 60)
    }

    private fun open() {
        if (activity.isFinishing) return
        val context: Context = activity
        val page = context.column()
        page.fitsSystemWindows = true
        page.setBackgroundColor(Palette.background)
        page.setPadding(context.dp(20), context.dp(16), context.dp(20), context.dp(16))

        fun centred(view: TextView) = view.apply { gravity = Gravity.CENTER }
        page.addView(centred(context.text("Paced breathing", 22f, bold = true)),
            below(context, 4))
        val time = centred(context.text("", 15f, Palette.muted))
        page.addView(time, below(context, 8))
        timeLeft = time

        val hint = centred(context.text("Sit comfortably and rest your hands.", 16f))
        hint.minLines = 2
        val circle = CoachCircle(context) { inhaling, breath ->
            say(if (inhaling) "Breathe in" else "Breathe out")
            hint.text = if (inhaling) IN_HINTS[(breath - 1) % IN_HINTS.size]
                        else OUT_HINTS[(breath - 1) % OUT_HINTS.size]
        }
        page.addView(circle, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(hint, below(context, 6))
        page.addView(centred(context.text(
            "Don't force it. If you feel dizzy, stop and breathe normally.",
            13f, Palette.muted)), below(context, 12))

        lateinit var sound: Button
        sound = context.button(voiceLabel(), Style.SECONDARY) {
            voiceOn = !voiceOn
            if (!voiceOn) voice?.stop()
            sound.text = voiceLabel()
        }
        page.addView(sound, below(context, 8))
        page.addView(context.button("Close guide (timer keeps running)", Style.QUIET) {
            leave()
        }, below(context, 8))
        page.addView(context.button("I feel unwell - STOP", Style.DANGER) {
            leave()
            onUnwell()
        })

        val screen = Dialog(activity, android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        screen.setContentView(page)
        screen.setOnCancelListener { leave() }   // the phone's back button
        screen.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen.window?.statusBarColor = Palette.background
        screen.window?.navigationBarColor = Palette.background
        screen.window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        dialog = screen
        screen.show()
        screen.window?.setLayout(-1, -1)
    }

    private fun voiceLabel() = if (voiceOn) "Voice: on" else "Voice: off"

    private companion object {
        val IN_HINTS = listOf("Breathe in slowly through your nose.",
            "Let your belly rise.", "Keep the breath gentle.")
        val OUT_HINTS = listOf("Breathe out slowly and softly.",
            "Let your shoulders drop.", "Relax your jaw and hands.")
    }
}

/** A circle that grows while you breathe in and shrinks while you breathe out. */
private class CoachCircle(context: Context,
                          private val onPhase: (Boolean, Int) -> Unit) : View(context) {
    private val startedAt = SystemClock.elapsedRealtime()
    private var lastPhase = -1L
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primarySoft }
    private val guide = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.primary; style = Paint.Style.STROKE
        strokeWidth = context.dp(2).toFloat(); alpha = 90
    }
    private val ball = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.primary }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE; textAlign = Paint.Align.CENTER
        textSize = context.dp(44).toFloat()
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.ink; textAlign = Paint.Align.CENTER
        textSize = context.dp(28).toFloat()
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.muted; textAlign = Paint.Align.CENTER
        textSize = context.dp(14).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        val textSpace = context.dp(76)
        val largest = min(width / 2f, (height - textSpace) / 2f).coerceAtLeast(1f)
        val x = width / 2f
        val y = (height - textSpace) / 2f
        val elapsed = SystemClock.elapsedRealtime() - startedAt - 3_000  // 3 s lead-in

        var size = 0.0
        var count = 0
        var word = "Get ready"
        var detail = "Follow the circle"
        if (elapsed < 0) {
            count = ceil(-elapsed / 1000.0).toInt()
        } else {
            val t = (elapsed % 10_000) / 1000.0
            val inhaling = t < 4
            val progress = if (inhaling) t / 4 else 1 - (t - 4) / 6
            size = (1 - cos(progress * PI)) / 2
            count = ceil(if (inhaling) 4 - t else 10 - t).toInt()
                .coerceIn(1, if (inhaling) 4 else 6)
            word = if (inhaling) "Breathe in" else "Breathe out"
            val breath = (elapsed / 10_000).toInt() + 1
            detail = "Breath $breath"
            val phase = (elapsed / 10_000) * 2 + if (inhaling) 0 else 1
            if (phase != lastPhase) {
                lastPhase = phase
                post { if (isAttachedToWindow) onPhase(inhaling, breath) }
            }
        }

        val radius = (largest * (0.42 + 0.54 * size)).toFloat()
        canvas.drawCircle(x, y, largest * 0.96f, halo)
        canvas.drawCircle(x, y, largest * 0.96f, guide)
        canvas.drawCircle(x, y, radius, ball)
        canvas.drawText(count.toString(), x,
            y - (number.ascent() + number.descent()) / 2, number)
        canvas.drawText(word, x, height - context.dp(34).toFloat(), words)
        canvas.drawText(detail, x, height - context.dp(10).toFloat(), small)
        postInvalidateOnAnimation()
    }
}
