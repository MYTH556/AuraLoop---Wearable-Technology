package com.auraloop.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/** Conversational check-in. The backend runs the conversation and scores it. */
@SuppressLint("SetTextI18n")
class ChatScreen(private val activity: Activity, private val api: Api,
                 private val host: Host) {

    interface Host {
        fun serverConnected(): Boolean
        fun profileId(): String?
        fun stopForSafety(message: String)
        fun startFromChat(intake: JSONObject, started: () -> Unit)
        fun openForm()
        fun stopMessage(message: String)
    }

    private val names = linkedMapOf(
        "stress_level" to "Stress",
        "mind_tired_level" to "Mind tired or racing",
        "muscle_tension_level" to "Muscle tension",
        "thirst_level" to "Thirst",
        "hours_since_drink" to "Hours since last drink",
        "environment_discomfort_level" to "Uncomfortable surroundings")

    private var history = JSONArray()
    private var state = JSONObject()
    private var conversation = 0     // replies from an older chat are ignored
    private var started = false
    private var busy = false
    private var blocked = false
    private var starting = false
    private var fluidChoice = 0

    val view: LinearLayout = activity.column()
    private val mode = activity.text("", 12f, Palette.muted)
    private val messages = activity.column()
    private val choices = activity.column()
    private val summary = activity.column()
    private val scroller = ScrollView(activity)
    private val input = activity.field("",
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, "Type your answer")
    private val inputRow = LinearLayout(activity)

    init {
        with(activity) {
            view.setPadding(dp(16), dp(2), dp(16), dp(8))
            val top = LinearLayout(this)
            top.gravity = Gravity.CENTER_VERTICAL
            val titles = column()
            titles.addView(text("Check-in chat", 18f, bold = true))
            titles.addView(mode)
            top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(button("Form", Style.QUIET) { host.openForm() },
                LinearLayout.LayoutParams(-2, -2))
            top.addView(button("Restart", Style.QUIET) { reset() },
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            view.addView(top, below(this, 6))

            val body = column()
            body.addView(messages)
            body.addView(choices)
            body.addView(summary)
            scroller.addView(body)
            view.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))

            input.filters = arrayOf(InputFilter.LengthFilter(500))
            inputRow.gravity = Gravity.CENTER_VERTICAL
            inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply {
                rightMargin = dp(8) })
            inputRow.addView(button("Send") { send(input.text.toString(), true) },
                LinearLayout.LayoutParams(dp(78), -2))
            view.addView(inputRow)
        }
    }

    fun reset() {
        conversation++
        history = JSONArray()
        state = JSONObject()
        started = false; busy = false; blocked = false; starting = false; fluidChoice = 0
        messages.removeAllViews(); choices.removeAllViews(); summary.removeAllViews()
        input.setText("")
        mode.text = "Used as your check-in before a session"
        inputRow.visibility = View.GONE
        showStart()
    }

    private fun showStart() = with(activity) {
        val panel = card("Before we start",
            "What you type goes to Google's Gemini. On its free tier, Google may use it " +
            "to improve its products. Use demo details and don't share names or private " +
            "health information. This is not medical advice.")
        panel.addView(button("I understand, start chat") {
            messages.removeAllViews()
            started = true
            inputRow.visibility = View.VISIBLE
            add("assistant", "Hi! How has your day been, and how are you feeling right now?")
        }, below(this, 8))
        panel.addView(button("Use the form instead", Style.QUIET) { host.openForm() })
        messages.addView(panel, below(this))
    }

    private fun add(role: String, words: String) {
        history.put(JSONObject().put("role", role).put("text", words.take(1000)))
        with(activity) {
            val mine = role == "user"
            val line = text(words, 15f, if (mine) Color.WHITE else Palette.ink)
            line.background = rounded(if (mine) Palette.primary else Palette.surface, 18,
                if (mine) null else Palette.line)
            line.setPadding(dp(14), dp(10), dp(14), dp(10))
            line.maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
            messages.addView(line, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                bottomMargin = dp(8)
            })
        }
        scrollDown()
    }

    private fun scrollDown() {
        scroller.post { scroller.fullScroll(View.FOCUS_DOWN) }
    }

    private fun send(raw: String, typed: Boolean) {
        val words = raw.trim().take(500)
        if (!started || busy || blocked || starting || words.isEmpty()) return
        if (!host.serverConnected()) {
            return host.stopMessage("Tap the Server button at the top to connect first")
        }
        add("user", words)
        if (typed) input.setText("")
        choices.removeAllViews(); summary.removeAllViews()
        val waiting = activity.text("AuraLoop is typing...", 13f, Palette.muted)
        choices.addView(waiting)
        busy = true
        scrollDown()
        val recent = JSONArray()
        // The opening question is always kept, then the latest messages.
        val from = maxOf(1, history.length() - 40)
        recent.put(history.getJSONObject(0))
        for (i in from until history.length()) recent.put(history.getJSONObject(i))
        val mine = conversation
        api.chat(JSONObject().put("messages", recent).put("state", state)) { reply, error ->
            if (mine != conversation) return@chat
            busy = false
            choices.removeAllViews()
            if (reply == null) {
                // Take the unanswered message back, so it can be sent again.
                history.remove(history.length() - 1)
                messages.removeViewAt(messages.childCount - 1)
                if (typed) input.setText(words)
                showFailure(error ?: "No reply")
                return@chat
            }
            val answer = reply.optString("reply")
            state = reply.optJSONObject("state") ?: state
            add("assistant", answer)
            showMode(reply)
            if (!reply.isNull("safety")) {
                blocked = true
                inputRow.visibility = View.GONE
                host.stopForSafety(answer)
                return@chat
            }
            showChoices(reply.optJSONArray("options"))
            showSummary(reply.optBoolean("complete"))
        }
    }

    private fun showMode(reply: JSONObject) {
        when (reply.optString("mode")) {
            "ai" -> { mode.text = "AI conversation"; mode.setTextColor(Palette.success) }
            "guided" -> {
                mode.text = "Guided mode (no AI). ${reply.optString("notice")}"
                mode.setTextColor(Palette.warning)
            }
        }
    }

    private fun showChoices(options: JSONArray?) = with(activity) {
        if (options == null || options.length() == 0) return@with
        var row: LinearLayout? = null
        for (i in 0 until options.length()) {
            if (i % 2 == 0) {
                row = LinearLayout(this)
                choices.addView(row, below(this, 6))
            }
            val label = options.getString(i)
            row!!.addView(button(label, Style.SECONDARY) { send(label, false) },
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (i % 2 == 0) rightMargin = dp(6) })
        }
        if (options.length() % 2 == 1) {
            row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        }
        scrollDown()
    }

    private fun showFailure(error: String) = with(activity) {
        summary.removeAllViews()
        val panel = card("No reply", "$error\nCheck the server, then send again.")
        panel.addView(button("Use the form instead", Style.SECONDARY) { host.openForm() })
        summary.addView(panel, below(this))
        showChoices(lastOptions())
        scrollDown()
    }

    private fun lastOptions(): JSONArray? {
        if (state.isNull("asking")) return null
        return when (state.optString("asking")) {
            "fluid_restricted" -> JSONArray(listOf("No", "Yes", "Not sure"))
            "hours_since_drink" -> JSONArray(listOf("Under 1 hour", "1-2 hours",
                "2-4 hours", "Over 4 hours", "Skip"))
            else -> JSONArray(listOf("Not at all", "A little", "Moderately", "A lot",
                "Extremely", "Skip"))
        }
    }

    private fun object_(key: String) =
        state.optJSONObject(key) ?: JSONObject().also { state.put(key, it) }

    /** Scores so far. Editing and confirming are offered once the chat is done. */
    private fun showSummary(complete: Boolean) {
        summary.removeAllViews()
        val answers = object_("answers")
        val evidence = object_("evidence")
        if (!complete && names.keys.none { answers.has(it) }) return
        with(activity) {
            val panel = card(if (complete) "Check your scores" else "What I've understood",
                if (complete) "These are estimates from your words. Correct them with − and +."
                else "Scores are from 0 to 10. You can correct them at the end.")
            for ((key, label) in names) {
                val hours = key == "hours_since_drink"
                if (!complete && !answers.has(key)) continue
                fun shown(): String = when {
                    !answers.has(key) -> "unknown"
                    hours -> "${answers.optDouble(key)} h"
                    else -> "${answers.optInt(key)}/10"
                }
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                val words = column()
                words.addView(text(label, 14f, bold = true))
                val why: TextView = text(reason(evidence.optString(key)), 12f, Palette.muted)
                words.addView(why)
                row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                val value = text(shown(), 15f, bold = true)
                value.gravity = Gravity.CENTER
                if (complete) {
                    fun change(step: Int) {
                        if (hours) {
                            val now = if (answers.has(key)) answers.optDouble(key) + step else 1.0
                            answers.put(key, now.coerceIn(0.0, 48.0))
                        } else {
                            val now = if (answers.has(key)) answers.optInt(key) + step else 5
                            answers.put(key, now.coerceIn(0, 10))
                        }
                        value.text = shown()
                        why.text = "Set by you"
                        evidence.put(key, "Set by you")
                    }
                    val less = button("−", Style.QUIET) { change(-1) }
                    less.contentDescription = "Lower $label"
                    val more = button("+", Style.QUIET) { change(1) }
                    more.contentDescription = "Raise $label"
                    row.addView(less, LinearLayout.LayoutParams(dp(46), -2))
                    row.addView(value, LinearLayout.LayoutParams(dp(62), -2))
                    row.addView(more, LinearLayout.LayoutParams(dp(46), -2))
                } else row.addView(value)
                panel.addView(row, below(this, 8))
            }
            if (complete) {
                panel.addView(text("Has a doctor limited how much you drink?", 14f))
                val fluid = Spinner(this)
                fluid.adapter = ArrayAdapter(this,
                    android.R.layout.simple_spinner_dropdown_item,
                    listOf("Not sure", "No", "Yes"))
                if (answers.has("fluid_restricted")) {
                    fluidChoice = if (answers.optBoolean("fluid_restricted")) 2 else 1
                }
                fluid.setSelection(fluidChoice)
                fluid.onItemSelectedListener = object :
                    android.widget.AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?,
                                                position: Int, id: Long) { fluidChoice = position }
                    override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
                }
                panel.addView(fluid, below(this, 10))
                panel.addView(button("Confirm and start session") { confirm() })
            }
            summary.addView(panel, below(this))
        }
        scrollDown()
    }

    private fun reason(words: String) = when {
        words.isEmpty() -> "Not answered"
        words.startsWith("Tapped: ") || words.startsWith("Typed: ") ||
            words == "Set by you" -> words
        else -> "You said: \"$words\""
    }

    private fun confirm() {
        if (blocked || busy || starting) return
        val user = host.profileId() ?: return
        val answers = object_("answers")
        val intake = JSONObject().put("user_id", user)
        for (key in names.keys) if (answers.has(key)) intake.put(key, answers.get(key))
        if (intake.length() == 1) {
            return host.stopMessage("Answer or set at least one score first")
        }
        if (fluidChoice == 1) intake.put("fluid_restricted", false)
        if (fluidChoice == 2) intake.put("fluid_restricted", true)
        starting = true
        host.startFromChat(intake) { reset() }
        view.postDelayed({ starting = false }, 5000)
    }

    // Kept last, so every property above is ready before the first reset.
    init {
        reset()
    }
}
