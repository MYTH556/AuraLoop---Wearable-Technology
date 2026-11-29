package com.auraloop.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.content.res.ColorStateList
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@SuppressLint("SetTextI18n", "MissingPermission")
class MainActivity : Activity(), Band.Listener, ChatScreen.Host {

    private lateinit var chat: ChatScreen

    private lateinit var band: Band
    private val api = Api()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var pages: List<View>
    private lateinit var bandStatus: TextView
    private lateinit var devices: LinearLayout
    private lateinit var hrNow: TextView
    private lateinit var hrStats: TextView
    private lateinit var lastTitle: TextView
    private lateinit var lastDetail: TextView
    private lateinit var batteryText: TextView
    private lateinit var batteryNote: TextView
    private var batteryLevel: Int? = null
    private var batteryAskedAt = 0L
    private var liveAt = 0L
    private lateinit var graph: HrGraph
    private lateinit var serverStatus: TextView
    private lateinit var serverField: EditText
    private lateinit var userField: EditText
    private lateinit var restingField: EditText
    private lateinit var drinkField: EditText
    private lateinit var fluidLimit: Spinner
    private lateinit var compareChoice: Spinner
    private val sliders = LinkedHashMap<String, Pair<SeekBar, () -> Boolean>>()
    private lateinit var phaseTitle: TextView
    private lateinit var sessionText: TextView
    private lateinit var stepper: LinearLayout
    private lateinit var stepLabel: TextView
    private lateinit var ring: RingView
    private lateinit var breath: BreathView
    private lateinit var music: CalmMusic
    private lateinit var musicButton: Button
    private lateinit var coach: BreathCoach
    private lateinit var guideButton: Button
    private lateinit var demoBanner: TextView
    private lateinit var suggestionCard: LinearLayout
    private lateinit var suggestionTitle: TextView
    private lateinit var suggestionWhy: TextView
    private lateinit var suggestionSteps: TextView
    private lateinit var results: LinearLayout
    private lateinit var profileContent: LinearLayout
    private lateinit var profileLine: TextView
    private lateinit var profileName: TextView
    private lateinit var profileId: TextView
    private lateinit var profileMain: LinearLayout
    private lateinit var profileSettings: LinearLayout
    private lateinit var settingsList: LinearLayout
    private lateinit var rateStat: TextView
    private lateinit var triedStat: TextView
    private lateinit var headerTop: View
    private var currentTab = 0
    private var previousTab = 2
    private lateinit var bandChip: TextView
    private lateinit var serverChip: TextView
    private val navItems = ArrayList<TextView>()
    private var bandConnected = false
    private var bandTurnedOff = false
    private var bandDialog: AlertDialog? = null
    private var serverDialog: AlertDialog? = null
    private var serverAttempt = 0
    private var ringPhase = ""
    private var ringTotal = 0
    private var resultsShown = ""
    private lateinit var sessionError: TextView
    private val actions = LinkedHashMap<String, Button>()

    private val found = HashSet<String>()
    private val log = StringBuilder()
    private var count = 0
    private var lastAt = 0L
    private var longestGap = 0L
    private var totalGap = 0L
    private var sent = 0
    private var sendErrors = 0
    private var connectedToServer = false
    private var pollBusy = false
    private var visible = false

    // Auto-restart: ask the band for a new test soon after each reading.
    private var measuring = false
    private var lastHr = -1
    // Starts measuring by itself once the band is ready.
    private val autoStart = Runnable { if (bandConnected && !measuring) startHr() }
    private val restartStop = Runnable {
        if (measuring) {
            log.append("${clock()} auto restart\n")
            band.measure(false)
            handler.postDelayed(restartStart, 3_000)
        }
    }
    private val restartStart: Runnable = Runnable {
        if (measuring) {
            band.measure(true)
            // If no reading arrives, try again.
            scheduleRestart(75_000)
        }
    }

    private val STEPS = 7
    private val CHAT = 4
    private val experiments =
        listOf("paced_breathing", "music", "pmr", "hydration", "change_environment")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        band = Band(this, this)
        music = CalmMusic(this) { musicButton.text = it }
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        coach = BreathCoach(this) { unwell() }

        window.statusBarColor = Palette.background
        window.navigationBarColor = Palette.surface
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR

        val root = column()
        root.fitsSystemWindows = true
        root.setBackgroundColor(Palette.background)
        buildPopupViews()
        root.addView(header())
        val others = listOf(bandPage(), setupPage(), sessionPage())
        val profile = profilePage()  // built after userField exists
        chat = ChatScreen(this, api, this)
        pages = others + profile + chat.view
        pages.forEach {
            root.addView(it, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(bottomBar())
        setContentView(root)
        show(0)
        showConnections()
        askPermissions()
    }

    // ---------- Screens ----------
    private fun header(): View {
        val head = column()
        head.setPadding(dp(20), dp(12), dp(20), dp(8))
        val bubbles = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bandChip = bubble { bandTapped() }
        serverChip = bubble { serverTapped() }
        bubbles.addView(bandChip)
        bubbles.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bubbles.addView(serverChip)
        head.addView(bubbles, below(this, 10))
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val names = column()
        names.addView(text("AuraLoop", 24f, bold = true))
        names.addView(text("Wellness prototype, not a medical diagnosis", 12f, Palette.muted))
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(top, below(this, 10))
        headerTop = top

        head.addView(button("I feel unwell - STOP", Style.DANGER) { unwell() })
        return head
    }

    private fun bottomBar(): View {
        val bar = LinearLayout(this)
        bar.setBackgroundColor(Palette.surface)
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        listOf("Live", "Check-in", "Session", "Profile").forEachIndexed { i, name ->
            val item = text(name, 14f, Palette.muted, true)
            item.gravity = Gravity.CENTER
            item.setPadding(0, dp(13), 0, dp(13))
            item.isClickable = true
            item.setOnClickListener { show(if (i == 1) CHAT else i) }
            navItems.add(item)
            bar.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return bar
    }

    private fun showConnections() {
        fun set(view: TextView, label: String, on: Boolean) {
            view.text = "● $label"
            view.setTextColor(if (on) Palette.success else Palette.muted)
            view.background = rounded(if (on) Palette.successSoft else Palette.surface, 24,
                if (on) Palette.success else Palette.line)
            view.contentDescription =
                "$label ${if (on) "connected, tap to disconnect" else "not connected, tap to connect"}"
        }
        set(bandChip, "Band", bandConnected)
        set(serverChip, "Server", connectedToServer)
        if (::batteryText.isInitialized) showBattery()
    }

    private fun bubble(tap: () -> Unit) = text("", 15f, Palette.muted, true).apply {
        gravity = Gravity.CENTER
        minWidth = dp(110)
        setPadding(dp(18), dp(12), dp(18), dp(12))
        elevation = dp(2).toFloat()
        isClickable = true
        setOnClickListener { tap() }
    }

    // ---------- Connection pop-ups ----------
    private fun buildPopupViews() {
        val prefs = getSharedPreferences("aura", Context.MODE_PRIVATE)
        bandStatus = text("Not connected yet", 14f, Palette.muted)
        devices = column()
        serverField = field(prefs.getString("server", "") ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "192.168.1.5:8000")
        serverStatus = text("Not connected", 13f, Palette.muted)
    }

    private fun popupBody(vararg views: View): View {
        val body = column()
        body.setPadding(dp(22), dp(10), dp(22), dp(4))
        views.forEach {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            body.addView(it, below(this, 10))
        }
        return scroll(body)
    }

    private fun bandTapped() {
        if (!bandConnected) return openBandPopup()
        stopRestarts()
        band.measure(false)
        band.disconnect()
        bandTurnedOff = true
        bandConnected = false
        bandStatus.text = "Disconnected"
        showConnections()
        toast("Band disconnected")
    }

    private fun openBandPopup() {
        if (bandDialog?.isShowing == true) return
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nearby bands")
            .setView(popupBody(bandStatus, devices))
            .setPositiveButton("Scan again", null)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
        // Set after show() so that scanning again does not close the pop-up.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { scanForBands() }
        bandDialog = dialog
        if (!bandConnected) scanForBands()
    }

    private fun scanForBands() {
        if (!askPermissions()) {
            bandStatus.text = "Allow the permissions, then tap Scan again."
            return
        }
        bandTurnedOff = false
        found.clear(); devices.removeAllViews(); band.scan()
    }

    private fun serverTapped() {
        if (!connectedToServer) return openServerPopup()
        serverAttempt++
        connectedToServer = false
        serverStatus.text = "Not connected"
        showConnections()
        refreshLive()
        toast("Server disconnected")
    }

    private fun openServerPopup() {
        if (serverDialog?.isShowing == true) return
        if (!connectedToServer) serverStatus.text = "Not connected"
        val dialog = AlertDialog.Builder(this)
            .setTitle("Connect to server")
            .setMessage("Enter the laptop's IP address and port.")
            .setView(popupBody(serverField, serverStatus))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
        // Stays open until the connection works, so errors can be read.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { connectServer() }
        serverDialog = dialog
    }

    private fun bandPage(): View {
        val page = page()

        // The heart rate card takes whatever height is left, so nothing scrolls.
        val live = card()
        live.addView(text("HEART RATE", 12f, Palette.muted, true))
        hrNow = text("-- bpm", 48f).apply {
            typeface = android.graphics.Typeface.create("sans-serif-light",
                android.graphics.Typeface.NORMAL)
        }
        live.addView(hrNow)
        graph = HrGraph(this)
        graph.minimumHeight = dp(110)
        live.addView(graph, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(6); bottomMargin = dp(8) })
        hrStats = text("Connect your band. Readings start automatically.", 12f, Palette.muted)
        live.addView(hrStats)
        page.addView(live, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            bottomMargin = dp(10) })

        val bottom = LinearLayout(this)
        val last = card()
        last.setPadding(dp(14), dp(12), dp(14), dp(12))
        last.addView(text("LAST ACTIVITY", 11f, Palette.muted, true))
        lastTitle = text("--", 15f, bold = true)
        lastDetail = text("Tap Server to load it", 12f, Palette.muted)
        last.addView(lastTitle)
        last.addView(lastDetail)
        bottom.addView(last, LinearLayout.LayoutParams(0, -1, 1.7f).apply {
            rightMargin = dp(10) })
        val battery = card()
        battery.setPadding(dp(14), dp(12), dp(14), dp(12))
        battery.addView(text("BAND BATTERY", 11f, Palette.muted, true))
        batteryText = text("--", 26f, bold = true)
        batteryNote = text("Not connected", 12f, Palette.muted)
        battery.addView(batteryText)
        battery.addView(batteryNote)
        bottom.addView(battery, LinearLayout.LayoutParams(0, -1, 1f))
        page.addView(bottom, LinearLayout.LayoutParams(-1, -2))

        // Fills the screen; very small screens can still scroll instead of cutting off.
        return ScrollView(this).apply {
            isFillViewport = true
            addView(page)
        }
    }

    /** Resting heart rate and the last tested activity, from the backend. */
    private fun refreshLive() {
        liveAt = SystemClock.elapsedRealtime()
        val user = userField.text.toString().trim()
        if (!connectedToServer || !Regex("[A-Za-z0-9_-]{1,40}").matches(user)) {
            graph.resting = null
            lastTitle.text = "--"
            lastDetail.text = "Tap Server to load it"
            return
        }
        api.get("/profile/$user") { reply, _ ->
            if (reply == null || !connectedToServer ||
                user != userField.text.toString().trim()) return@get
            graph.resting = if (reply.isNull("usual_hr")) null
                            else reply.optDouble("usual_hr")
            val test = reply.optJSONArray("recent")?.optJSONObject(0)
            if (test == null) {
                lastTitle.text = "None yet"
                lastDetail.text = "Finish a session to see it"
            } else {
                val day = SimpleDateFormat("d MMM, HH:mm", Locale.US)
                    .format(Date((test.optDouble("time") * 1000).toLong()))
                lastTitle.text = pretty(test.optString("session"))
                lastDetail.text = "${bpm(test.optDouble("before_hr"))} → " +
                        "${bpm(test.optDouble("after_hr"))} bpm\n" +
                        "${outcomeWords(test.optString("outcome"))}\n$day"
            }
        }
    }

    private fun bpm(value: Double) = Math.round(value).toString()

    private fun showBattery() {
        if (!bandConnected) batteryLevel = null
        batteryText.text = batteryLevel?.let { "$it%" } ?: "--"
        batteryNote.text = when {
            !bandConnected -> "Not connected"
            batteryLevel == null -> "Waiting for band"
            else -> "Last reported"
        }
    }

    private fun setupPage(): View {
        val prefs = getSharedPreferences("aura", Context.MODE_PRIVATE)
        val page = page()

        page.addView(button("Back to chat check-in", Style.SECONDARY) { show(CHAT) },
            below(this, 10))
        profileLine = text("", 13f, Palette.primary, true)
        page.addView(profileLine, below(this, 8))

        val feel = card("How do you feel now?", "Move only the sliders you want to answer.")
        slider(feel, "stress_level", "Stress")
        slider(feel, "mind_tired_level", "Mind tired or racing")
        slider(feel, "muscle_tension_level", "Muscle tension")
        slider(feel, "thirst_level", "Thirst")
        slider(feel, "environment_discomfort_level", "Uncomfortable surroundings")
        feel.addView(text("Hours since your last drink (optional)", 14f), below(this, 6))
        drinkField = field("",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, "e.g. 2")
        feel.addView(drinkField, below(this))
        feel.addView(text("Has a doctor limited how much you drink?", 14f), below(this, 4))
        fluidLimit = spinner(listOf("Not sure", "No", "Yes"))
        feel.addView(fluidLimit, below(this))
        feel.addView(button("Start session") { startSession(null) })
        page.addView(feel, below(this))

        userField = field(prefs.getString("user", "user1") ?: "user1",
            InputType.TYPE_CLASS_TEXT, "User ID")
        val resting = card("Resting heart rate",
            "Needed once. Type it if you know it, or measure it when calm.")
        restingField = field("", InputType.TYPE_CLASS_NUMBER, "Resting bpm")
        resting.addView(restingField, below(this, 8))
        resting.addView(button("Save typed resting HR", Style.SECONDARY) {
            val hr = restingField.text.toString().toIntOrNull()
            val user = user() ?: return@button
            if (hr == null || hr < 35 || hr > 99) toast("Enter a value from 35 to 99")
            else send("/session/resting?user_id=$user&hr=$hr") { toast("Saved") }
        }, below(this, 8))
        resting.addView(button("Measure it (about 6 min)", Style.QUIET) {
            val user = user() ?: return@button
            if (ensureHr()) send("/session/calibrate?user_id=$user") { render(it); show(2) }
        })
        page.addView(resting, below(this))

        val compare = card("Compare with quiet rest",
            "Sit quietly for as long as one activity takes.")
        compareChoice = spinner(experiments.map { pretty(it) })
        compare.addView(compareChoice, below(this, 8))
        compare.addView(button("Start rest comparison", Style.QUIET) {
            startSession(experiments[compareChoice.selectedItemPosition])
        })
        page.addView(compare, below(this))
        return scroll(page)
    }

    private fun profilePage(): View {
        val page = page()
        profileMain = column()
        profileSettings = column()
        profileSettings.visibility = View.GONE
        page.addView(profileMain)
        page.addView(profileSettings)
        buildProfileMain()
        buildSettings()
        return scroll(page)
    }

    private fun roundButton(symbol: String, label: String, action: () -> Unit) =
        text(symbol, 22f, Palette.primary, true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = pressable(rounded(Palette.surface, 22))
            contentDescription = label
            isClickable = true
            setOnClickListener { action() }
        }

    private fun buildProfileMain() {
        val banner = LinearLayout(this)
        banner.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(Palette.primary, android.graphics.Color.parseColor("#7C75F0"))
        ).apply { cornerRadius = dp(24).toFloat() }
        banner.setPadding(dp(14), dp(14), dp(14), dp(14))
        banner.addView(roundButton("‹", "Back") { show(previousTab) },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        val title = text("Profile", 17f, android.graphics.Color.WHITE, true)
        title.gravity = Gravity.CENTER
        banner.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f))
        banner.addView(roundButton("⚙", "Settings") { showSettings(true) },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        profileMain.addView(banner, LinearLayout.LayoutParams(-1, dp(128)))

        // The photo overlaps the bottom of the banner.
        val photoRow = LinearLayout(this)
        photoRow.gravity = Gravity.BOTTOM
        val ring = android.widget.FrameLayout(this)
        ring.background = rounded(Palette.surface, 52)
        ring.setPadding(dp(4), dp(4), dp(4), dp(4))
        ring.addView(AvatarView(this))
        photoRow.addView(ring, LinearLayout.LayoutParams(dp(100), dp(100)).apply {
            leftMargin = dp(12) })
        photoRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val edit = button("✎ Edit name", Style.SECONDARY) { editName() }
        edit.textSize = 13f
        photoRow.addView(edit, LinearLayout.LayoutParams(-2, -2).apply {
            rightMargin = dp(4) })
        profileMain.addView(photoRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = -dp(50); bottomMargin = dp(10) })

        val identity = LinearLayout(this)
        identity.gravity = Gravity.CENTER_VERTICAL
        identity.setPadding(dp(4), 0, dp(4), 0)
        val names = column()
        profileName = text("", 21f, bold = true)
        profileId = text("", 13f, Palette.muted)
        names.addView(profileName)
        names.addView(profileId)
        identity.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        fun stat(label: String): TextView {
            val box = column()
            val value = text("–", 18f, bold = true)
            value.gravity = Gravity.CENTER
            val caption = text(label, 12f, Palette.muted)
            caption.gravity = Gravity.CENTER
            box.addView(value)
            box.addView(caption)
            identity.addView(box, LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(16) })
            return value
        }
        rateStat = stat("Drop rate")
        triedStat = stat("Tried")
        profileMain.addView(identity, below(this, 14))
        showName()

        profileContent = column()
        profileMain.addView(profileContent)
        profileMain.addView(button("Export heart rate log", Style.SECONDARY) { shareLog() },
            below(this, 8))
    }

    private fun buildSettings() {
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(roundButton("‹", "Back to profile") { showSettings(false) },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        val title = text("Settings", 18f, bold = true)
        title.gravity = Gravity.CENTER
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(View(this), LinearLayout.LayoutParams(dp(44), 1))
        profileSettings.addView(bar, below(this, 14))
        settingsList = column()
        profileSettings.addView(settingsList)

        val who = card("Switch profile",
            "Each profile ID keeps its own results. Letters, numbers, _ or - only.")
        who.addView(userField, below(this, 8))
        who.addView(button("Open profile") {
            if (user() != null) { showSettings(false); loadProfile(true) }
        })
        profileSettings.addView(who, below(this))
    }

    private fun showSettings(open: Boolean) {
        profileMain.visibility = visibleIf(!open)
        profileSettings.visibility = visibleIf(open)
        if (!open) { showName(); return }
        settingsList.removeAllViews()
        val account = card()
        account.addView(settingRow("✎", "Display name", profileName.text.toString()) {
            editName() })
        account.addView(settingRow("♡", "Resting heart rate",
            "Type or measure it in the check-in form") { show(1) })
        account.addView(settingRow("⇄", "Laptop connection",
            if (connectedToServer) "Connected" else "Not connected") { openServerPopup() })
        account.addView(settingRow("⌁", "Wristband",
            if (bandConnected) "Connected" else "Not connected") { openBandPopup() })
        settingsList.addView(account, below(this))

        val about = card()
        about.addView(settingRow("⚿", "Privacy", "Where your data is kept") {
            info("Privacy", "Profiles have no password. Results are saved on the laptop " +
                    "running AuraLoop. Your display name stays on this phone. Anyone who " +
                    "can reach the backend can open a profile by its ID.")
        })
        about.addView(settingRow("i", "About AuraLoop", "Wellness prototype") {
            info("About AuraLoop", "A wellness prototype, not a medical device or a " +
                    "diagnosis. Heart rate drops seen here don't prove an activity caused them.")
        })
        settingsList.addView(about, below(this))
    }

    private fun info(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("OK", null).show()
    }

    private fun showName() {
        val id = userField.text.toString().trim()
        val saved = getSharedPreferences("aura", Context.MODE_PRIVATE)
            .getString("name_$id", null)
        profileName.text = saved ?: id
        profileId.text = "Profile ID: $id"
    }

    private fun editName() {
        val id = userField.text.toString().trim()
        val input = field(profileName.text.toString(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, "Your name")
        input.filters = arrayOf(android.text.InputFilter.LengthFilter(30))
        val box = column()
        box.setPadding(dp(20), dp(10), dp(20), 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle("Edit name")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                val edit = getSharedPreferences("aura", Context.MODE_PRIVATE).edit()
                if (name.isEmpty()) edit.remove("name_$id") else edit.putString("name_$id", name)
                edit.apply()
                showName()
                if (profileSettings.visibility == View.VISIBLE) showSettings(true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadProfile(tapped: Boolean) {
        val user = if (tapped) user() ?: return else userField.text.toString().trim()
        if (!Regex("[A-Za-z0-9_-]{1,40}").matches(user)) return
        showName()
        rateStat.text = "–"
        triedStat.text = "–"
        if (!connectedToServer) {
            profileContent.removeAllViews()
            profileContent.addView(text("Connect to the backend (Server button) to see your " +
                    "progress.", 14f, Palette.muted))
            return
        }
        getSharedPreferences("aura", Context.MODE_PRIVATE).edit().putString("user", user).apply()
        api.get("/profile/$user") { reply, error ->
            if (user != userField.text.toString().trim()) return@get
            if (reply != null) showProfile(reply)
            else {
                profileContent.removeAllViews()
                profileContent.addView(text(error ?: "Could not load the profile",
                    14f, Palette.danger))
            }
        }
    }

    private fun showProfile(p: JSONObject) {
        profileContent.removeAllViews()
        showOverview(p)
        showWeek(p)
        showSuccesses(p)

        val situations = p.optJSONArray("situations")
        if (situations == null || situations.length() == 0) {
            profileContent.addView(text("No scored tests yet. Finish a session to see " +
                    "what works for you.", 14f, Palette.muted), below(this))
        } else {
            profileContent.addView(text(
                "Confidence summarises past detected HR drops. It is not proof that an " +
                "activity caused them.", 12f, Palette.muted), below(this, 8))
            for (i in 0 until situations.length()) {
                val group = situations.getJSONObject(i)
                val panel = card("When: ${pretty(group.optString("situation"))}")
                group.optJSONObject("top")?.let {
                    panel.addView(chip("Top choice: ${pretty(it.optString("session"))}",
                        Palette.success, Palette.successSoft),
                        LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })
                }
                val scores = group.getJSONArray("scores")
                for (j in 0 until scores.length()) {
                    val row = scores.getJSONObject(j)
                    val percent = Math.round(row.optDouble("confidence") * 100).toInt()
                    val line = LinearLayout(this)
                    line.addView(text(pretty(row.optString("session")), 15f, bold = true),
                        LinearLayout.LayoutParams(0, -2, 1f))
                    line.addView(text("$percent%", 15f, bold = true))
                    panel.addView(line)
                    panel.addView(meter(percent))
                    panel.addView(text("HR dropped after ${row.optInt("helped")} of " +
                            "${row.optInt("tries")} tries", 13f, Palette.muted), below(this, 12))
                }
                profileContent.addView(panel, below(this))
            }
        }

        val recent = p.optJSONArray("recent")
        if (recent != null && recent.length() > 0) {
            val panel = card("All recent tests", "Including tests without a clear drop.")
            val date = SimpleDateFormat("d MMM, h:mm a", Locale.US)
            for (i in 0 until recent.length()) {
                val r = recent.getJSONObject(i)
                val outcome = r.optString("outcome")
                panel.addView(text(pretty(r.optString("session")), 15f, bold = true))
                panel.addView(text("${date.format(Date((r.optDouble("time") * 1000).toLong()))}" +
                        "  ·  ${r.optDouble("before_hr")} → ${r.optDouble("after_hr")} bpm",
                    13f, Palette.muted), below(this, 4))
                panel.addView(chip(outcomeWords(outcome),
                    if (outcome == "drop") Palette.success else Palette.warning,
                    if (outcome == "drop") Palette.successSoft else Palette.warningSoft),
                    LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
            }
            profileContent.addView(panel, below(this))
        }
    }

    private fun showOverview(p: JSONObject) {
        val tests = p.optInt("tests")
        val helped = p.optInt("helped")
        val tried = HashSet<String>()
        var best: JSONObject? = null
        val groups = p.optJSONArray("situations")
        if (groups != null) for (i in 0 until groups.length()) {
            val group = groups.getJSONObject(i)
            val scores = group.getJSONArray("scores")
            for (j in 0 until scores.length()) tried.add(scores.getJSONObject(j).getString("session"))
            val top = group.optJSONObject("top") ?: continue
            if (best == null || top.optDouble("confidence") > best!!.optDouble("confidence")) {
                best = top
            }
        }
        rateStat.text = if (tests > 0) "${Math.round(helped * 100.0 / tests)}%" else "–"
        triedStat.text = "${tried.size}"
        val resting = if (p.isNull("usual_hr")) "Not set" else "${p.optDouble("usual_hr")}"
        val tiles = listOf(
            tile("✓", Palette.primary, Palette.primarySoft, "$tests", "Tests scored"),
            tile("↓", Palette.success, Palette.successSoft, "$helped", "HR drops"),
            tile("★", Palette.warning, Palette.warningSoft,
                best?.let { pretty(it.optString("session")) } ?: "Learning", "Top choice"),
            tile("♡", Palette.danger, Palette.dangerSoft, resting, "Resting bpm"))
        for (pair in tiles.chunked(2)) {
            val row = LinearLayout(this)
            row.isBaselineAligned = false
            pair.forEachIndexed { i, view ->
                row.addView(view, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (i == 0) rightMargin = dp(10) })
            }
            profileContent.addView(row, below(this, 10))
        }
    }

    private fun showWeek(p: JSONObject) {
        val dayName = SimpleDateFormat("EEE", Locale.US)
        val key = SimpleDateFormat("yyyyMMdd", Locale.US)
        val days = ArrayList<String>()
        val keys = ArrayList<String>()
        for (back in 6 downTo 0) {
            val calendar = java.util.Calendar.getInstance()
            calendar.add(java.util.Calendar.DAY_OF_YEAR, -back)
            days.add(dayName.format(calendar.time))
            keys.add(key.format(calendar.time))
        }
        val totals = IntArray(7)
        val drops = IntArray(7)
        val recent = p.optJSONArray("recent")
        if (recent != null) for (i in 0 until recent.length()) {
            val r = recent.getJSONObject(i)
            val day = keys.indexOf(key.format(Date((r.optDouble("time") * 1000).toLong())))
            if (day < 0) continue
            totals[day]++
            if (r.optString("outcome") == "drop") drops[day]++
        }
        val panel = card("Last 7 days",
            "HR drops / saved tests (up to your latest 20). Dark = HR drop, light = other.")
        panel.addView(WeekChart(this, days, totals, drops),
            LinearLayout.LayoutParams(-1, dp(140)))
        profileContent.addView(panel, below(this))
    }

    private fun showSuccesses(p: JSONObject) {
        profileContent.addView(text("Activities followed by an HR drop", 18f, bold = true),
            below(this, 8))
        val rows = p.optJSONArray("successes")
        if (rows == null) {
            profileContent.addView(text("Install backend update 9 to see these.",
                14f, Palette.muted), below(this))
            return
        }
        if (rows.length() == 0) {
            profileContent.addView(text("None saved yet. Successful tests will appear " +
                    "here with their graphs.", 14f, Palette.muted), below(this))
            return
        }
        val date = SimpleDateFormat("d MMM, h:mm a", Locale.US)
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val panel = card(pretty(r.optString("session")))
            panel.addView(text(date.format(Date((r.optDouble("time") * 1000).toLong())) +
                    "  ·  ${pretty(r.optString("situation"))}", 13f, Palette.muted),
                below(this, 8))
            panel.addView(chip("${r.optDouble("change_bpm")} bpm", Palette.success,
                Palette.successSoft),
                LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(10) })
            val series = r.optJSONArray("series")
            if (series != null && series.length() > 0) {
                panel.addView(DropChart(this, series, r.optDouble("before_hr"),
                    r.optDouble("after_hr")), LinearLayout.LayoutParams(-1, dp(170)))
            } else {
                panel.addView(text("No graph was saved for this test.", 13f, Palette.muted))
            }
            profileContent.addView(panel, below(this))
        }
    }

    private fun sessionPage(): View {
        val page = page()
        sessionError = text("", 13f, Palette.danger)
        sessionError.visibility = View.GONE
        page.addView(sessionError, below(this, 8))
        demoBanner = chip("SIMULATION SPEED 10x", Palette.warning, Palette.warningSoft)
        demoBanner.visibility = View.GONE
        page.addView(demoBanner, below(this, 8))

        val now = card()
        stepLabel = text("", 12f, Palette.muted, true)
        now.addView(stepLabel, below(this, 6))
        stepper = LinearLayout(this)
        repeat(STEPS) {
            stepper.addView(View(this), LinearLayout.LayoutParams(0, dp(5), 1f).apply {
                rightMargin = dp(4) })
        }
        now.addView(stepper, below(this))
        phaseTitle = text("Ready when you are", 22f, bold = true)
        now.addView(phaseTitle, below(this, 6))
        sessionText = text("Connect your band and the server, then check in.", 15f, Palette.muted)
        now.addView(sessionText)
        ring = RingView(this)
        now.addView(ring, LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(10) })
        breath = BreathView(this)
        now.addView(breath, LinearLayout.LayoutParams(-1, dp(240)).apply { topMargin = dp(10) })
        ring.visibility = View.GONE
        breath.visibility = View.GONE
        musicButton = button("Pause music", Style.SECONDARY) { music.toggle() }
        musicButton.visibility = View.GONE
        now.addView(musicButton, below(this, 0).apply { topMargin = dp(10) })
        guideButton = button("Open breathing guide", Style.PRIMARY) { coach.reopen() }
        guideButton.visibility = View.GONE
        now.addView(guideButton, below(this, 0).apply { topMargin = dp(10) })
        stepper.visibility = View.GONE
        stepLabel.visibility = View.GONE
        page.addView(now, below(this))

        suggestionCard = card()
        suggestionCard.background = rounded(Palette.primarySoft, 18)
        suggestionCard.addView(text("ACTIVITY", 12f, Palette.primary, true), below(this, 4))
        suggestionTitle = text("", 20f, bold = true)
        suggestionCard.addView(suggestionTitle, below(this, 6))
        suggestionWhy = text("", 13f, Palette.muted)
        suggestionCard.addView(suggestionWhy, below(this, 8))
        suggestionSteps = text("", 15f)
        suggestionCard.addView(suggestionSteps)
        suggestionCard.visibility = View.GONE
        page.addView(suggestionCard, below(this))

        listOf(Triple("accept", "Accept", Style.PRIMARY),
            Triple("decline", "Suggest something else", Style.QUIET),
            Triple("another", "Try another", Style.PRIMARY),
            Triple("continue", "Keep testing the cause", Style.SECONDARY),
            Triple("stop", "Stop session", Style.QUIET)).forEach { (action, name, style) ->
            val b = button(name, style) {
                if (action in listOf("accept", "another", "continue") && !ensureHr()) return@button
                send("/session/$action") { render(it) }
            }
            b.visibility = View.GONE
            actions[action] = b
            page.addView(b, below(this, 8))
        }
        results = column()
        page.addView(results)
        return scroll(page)
    }

    // ---------- Backend ----------
    private fun connectServer() {
        var address = serverField.text.toString().trim().trimEnd('/')
        if (address.isEmpty()) return toast("Enter the laptop address")
        if (!address.startsWith("http")) address = "http://$address"
        api.base = address
        serverStatus.text = "Connecting..."
        val attempt = ++serverAttempt
        api.get("/") { reply, error ->
            if (attempt != serverAttempt) return@get
            connectedToServer = reply != null
            showConnections()
            serverStatus.text = if (reply != null) "Connected: ${reply.optString("message")}"
                                else error ?: "Failed"
            if (connectedToServer) {
                serverDialog?.dismiss()
                refreshLive()
                getSharedPreferences("aura", Context.MODE_PRIVATE).edit()
                    .putString("server", serverField.text.toString())
                    .putString("user", userField.text.toString()).apply()
            }
        }
    }

    private fun user(): String? {
        val id = userField.text.toString().trim()
        if (!Regex("[A-Za-z0-9_-]{1,40}").matches(id)) {
            toast("User ID: use letters, numbers, _ or -")
            return null
        }
        return id
    }

    private fun send(path: String, body: JSONObject? = null, then: (JSONObject) -> Unit) {
        if (!connectedToServer) return toast("Tap the Server button at the top to connect first")
        api.command(path, body) { reply, error ->
            if (reply != null) then(reply) else toast(error ?: "Failed")
        }
    }

    /** Starts measuring if needed, so a session never runs without readings. */
    private fun ensureHr(): Boolean {
        if (measuring) return true
        if (!bandConnected) {
            toast("Tap the Band button at the top to connect first")
            return false
        }
        startHr()
        toast("Heart rate measurement started")
        return true
    }

    private fun startSession(restMatch: String?) {
        if (!connectedToServer) return toast("Connect to the backend first")
        val intake = JSONObject().put("user_id", user() ?: return)
        for ((key, value) in sliders) {
            if (value.second()) intake.put(key, value.first.progress)
        }
        val hours = drinkField.text.toString()
        if (hours.isNotBlank()) {
            val number = hours.toDoubleOrNull()
            if (number == null || number < 0 || number > 48) return toast("Hours must be 0 to 48")
            intake.put("hours_since_drink", number)
        }
        when (fluidLimit.selectedItem.toString()) {
            "No" -> intake.put("fluid_restricted", false)
            "Yes" -> intake.put("fluid_restricted", true)
        }
        if (!ensureHr()) return
        send("/intake", intake) {
            val path = if (restMatch == null) "/session/start"
                       else "/session/compare-rest?match=$restMatch"
            send(path) { reply -> render(reply); show(2) }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (connectedToServer) music.tick() else music.stop()
            // The backend's timers advance when the status is read.
            if (connectedToServer && !pollBusy) {
                pollBusy = true
                api.poll { reply, error ->
                    pollBusy = false
                    sessionError.visibility = visibleIf(reply == null)
                    if (reply != null) render(reply)
                    else sessionError.text = error ?: ""
                }
            }
            val now = SystemClock.elapsedRealtime()
            if (currentTab == 0 && now - liveAt > 10_000) refreshLive()
            val wait = if (batteryLevel == null) 30_000L else 300_000L
            if (currentTab == 0 && bandConnected && now - batteryAskedAt > wait) {
                batteryAskedAt = now
                band.readBattery()
            }
            if (visible) handler.postDelayed(this, 1000)
        }
    }

    private fun pretty(name: String) = when (name) {
        "pmr" -> "Muscle relaxation"
        else -> name.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    private fun outcomeWords(outcome: String) = when (outcome) {
        "drop" -> "HR drop detected"
        "rise" -> "HR rise detected"
        else -> "No clear change"
    }

    private fun render(s: JSONObject) {
        val phase = s.optString("phase")
        val (title, step) = when (phase) {
            "calibrate_settle" -> "Settle in" to -1
            "calibrate" -> "Measuring resting heart rate" to -1
            "baseline_settle" -> "Settle in" to 0
            "baseline" -> "Measuring before" to 1
            "prescribe" -> "Your suggestion" to 2
            "activity" -> "Activity time" to 3
            "settle" -> "Cool down" to 4
            "post" -> "Settle and measure" to 5
            "offer_more" -> "No clear change yet" to 6
            "result" -> "Session complete" to 6
            "stopped" -> "Session stopped" to -1
            else -> "Ready when you are" to -1
        }
        phaseTitle.text = title
        stepper.visibility = visibleIf(step >= 0)
        stepLabel.visibility = visibleIf(step >= 0)
        if (step >= 0) {
            stepLabel.text = "STEP ${step + 1} OF $STEPS"
            for (i in 0 until STEPS) {
                stepper.getChildAt(i).background =
                    rounded(if (i <= step) Palette.primary else Palette.line, 3)
            }
        }

        val message = StringBuilder(s.optString("message"))
        s.optJSONObject("hr_check")?.let {
            message.append("\nBefore: ${it.optDouble("current_hr")} bpm · " +
                    "usual resting: ${it.optDouble("usual_hr")} bpm")
        }
        if (message.isBlank()) message.append("Complete your check-in to begin.")
        sessionText.text = message.toString()
        demoBanner.visibility = visibleIf(s.optBoolean("fast_demo"))

        val timed = !s.isNull("seconds_left")
        if (timed) {
            val left = s.optInt("seconds_left")
            if (phase != ringPhase) { ringPhase = phase; ringTotal = left }
            ringTotal = maxOf(ringTotal, left)
            ring.set(left, ringTotal)
        } else ringPhase = ""
        ring.visibility = visibleIf(timed)

        val suggestion = s.optJSONObject("suggestion")
        val offering = suggestion != null && (phase == "prescribe" || phase == "activity")
        suggestionCard.visibility = visibleIf(offering)
        if (suggestion != null) {
            suggestionTitle.text = suggestion.optString("title")
            suggestionWhy.text = suggestion.optString("why")
            suggestionSteps.text = suggestion.optString("instructions")
        }
        val breathing = phase == "activity" && s.isNull("rest_match") &&
                suggestion?.optString("session") == "paced_breathing"
        coach.update(breathing, phase,
            if (s.isNull("seconds_left")) null else s.optInt("seconds_left"))
        guideButton.visibility = visibleIf(breathing)

        val musicOn = phase == "activity" && s.isNull("rest_match") &&
                suggestion?.optString("session") == "music"
        musicButton.visibility = visibleIf(musicOn)
        music.update(musicOn,
            if (s.isNull("seconds_left")) null else s.optInt("seconds_left"))
        actions["accept"]?.visibility = visibleIf(phase == "prescribe")
        actions["decline"]?.visibility = visibleIf(phase == "prescribe")
        actions["another"]?.visibility = visibleIf(phase == "offer_more")
        actions["continue"]?.visibility = visibleIf(s.optBoolean("can_continue"))
        actions["stop"]?.visibility = visibleIf(phase !in listOf("idle", "result", "stopped"))
        showResults(s)
    }

    private fun showResults(s: JSONObject) {
        // The status arrives every second; rebuild these cards only when they change.
        val signature = listOf("history", "probabilities", "personalization",
            "rest_comparisons").joinToString { s.opt(it)?.toString() ?: "" }
        if (signature == resultsShown) return
        resultsShown = signature
        results.removeAllViews()

        val history = s.optJSONArray("history")
        if (history != null && history.length() > 0) {
            val panel = card("Your tests")
            for (i in history.length() - 1 downTo 0) {
                val h = history.getJSONObject(i)
                val outcome = h.optString("outcome")
                panel.addView(text("${h.optInt("loop")}. ${pretty(h.optString("session"))}",
                    15f, bold = true), below(this, 2))
                panel.addView(text("${h.optDouble("before_hr")} → " +
                        "${h.optDouble("after_hr")} bpm  (needed a " +
                        "${h.optDouble("needed_drop_bpm")} bpm drop)", 13f, Palette.muted),
                    below(this, 6))
                val dropped = outcome == "drop"
                panel.addView(chip(outcomeWords(outcome),
                    if (dropped) Palette.success else Palette.warning,
                    if (dropped) Palette.successSoft else Palette.warningSoft),
                    LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })
            }
            results.addView(panel, below(this))
        }

        s.optJSONObject("probabilities")?.let { p ->
            val panel = card("Possible causes",
                "Estimates from your answers and test results. Not a diagnosis.")
            p.keys().asSequence().toList().sortedByDescending { p.optDouble(it) }.forEach {
                val percent = Math.round(p.optDouble(it) * 100).toInt()
                val row = LinearLayout(this)
                row.addView(text(pretty(it), 14f), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(text("$percent%", 14f, bold = true))
                panel.addView(row)
                panel.addView(meter(percent), below(this, 8))
            }
            results.addView(panel, below(this))
        }

        s.optJSONObject("personalization")?.let { p ->
            val best = p.optJSONObject("personalized")
            val panel = card("What works for you")
            panel.addView(text(
                if (best == null) "Still learning your top activity."
                else "Top choice so far: ${pretty(best.optString("session"))} " +
                     "(HR dropped after ${best.optInt("helped")} of ${best.optInt("tries")} tries)",
                15f))
            results.addView(panel, below(this))
        }

        val rows = s.optJSONArray("rest_comparisons")
        if (rows != null && rows.length() > 0) {
            val panel = card("Compared with quiet rest")
            for (i in 0 until rows.length()) {
                val r = rows.getJSONObject(i)
                panel.addView(text("${pretty(r.optString("session"))}: " +
                        pretty(r.optString("verdict")), 14f), below(this, 4))
            }
            results.addView(panel, below(this))
        }
    }

    // ---------- Chat check-in ----------
    override fun serverConnected() = connectedToServer

    override fun profileId() = user()

    override fun openForm() = show(1)

    override fun stopMessage(message: String) { toast(message) }

    override fun stopForSafety(message: String) {
        if (connectedToServer) api.command("/session/stop") { reply, error ->
            if (reply != null) render(reply) else toast(error ?: "Could not stop the server session")
        }
        AlertDialog.Builder(this)
            .setTitle("Please stop here")
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    override fun startFromChat(intake: JSONObject, started: () -> Unit) {
        if (!connectedToServer) {
            return toast("Tap the Server button at the top to connect first")
        }
        if (!ensureHr()) return
        send("/intake", intake) {
            send("/session/start") { reply -> render(reply); show(2); started() }
        }
    }

    private fun unwell() {
        music.stop()
        if (connectedToServer) api.command("/session/stop") { reply, error ->
            if (reply != null) render(reply) else toast(error ?: "Could not stop the server session")
        }
        AlertDialog.Builder(this)
            .setTitle("Stop the activity now")
            .setMessage("This app cannot assess symptoms. If you have chest pain, fainting or " +
                    "trouble breathing, or symptoms are severe or getting worse, contact " +
                    "emergency services now. Otherwise, speak to a doctor before another session.")
            .setPositiveButton("OK", null)
            .show()
    }

    // ---------- Wristband ----------
    override fun onStatus(text: String) {
        Regex("Band battery (\\d+)%").find(text)?.let {
            batteryLevel = it.groupValues[1].toInt()
        }
        bandStatus.text = text
        if (!bandTurnedOff && (text == "Connected" || text.startsWith("Sync finished")))
            bandConnected = true
        if (text.startsWith("Sync finished") || text.startsWith("Heart rate history sync"))
            bandDialog?.dismiss()
        if (text.startsWith("Disconnected")) bandConnected = false
        showConnections()
        log.append("${clock()} status: $text\n")
        if (text.startsWith("Disconnected")) stopRestarts()
        if (bandConnected && !measuring) {
            // Soon after syncing; otherwise a later fallback if no sync message comes.
            val synced = text.startsWith("Sync finished") ||
                    text.startsWith("Heart rate history sync")
            if (synced || text == "Connected") {
                handler.removeCallbacks(autoStart)
                handler.postDelayed(autoStart, if (synced) 2_000L else 20_000L)
            }
        }
    }

    override fun onFound(device: BluetoothDevice) {
        val name = device.name ?: return
        if (found.add(device.address)) {
            devices.addView(button("Connect: $name (${device.address.takeLast(5)})",
                Style.SECONDARY) { band.connect(device) }, below(this, 8))
        }
    }

    override fun onHr(hr: Int, state: Int?) {
        if (hr <= 0 || hr > 255) {
            log.append("${clock()} ignored hr=$hr\n")
            return
        }
        val now = SystemClock.elapsedRealtime()
        // The band reports each reading twice, a few milliseconds apart.
        if (count > 0 && hr == lastHr && now - lastAt < 2_000) return
        lastHr = hr
        if (measuring) scheduleRestart(1_000)
        val gap = if (count == 0) 0L else now - lastAt
        lastAt = now
        count++
        longestGap = maxOf(longestGap, gap)
        totalGap += gap
        hrNow.text = "$hr bpm"
        if (!bandConnected && !bandTurnedOff) { bandConnected = true; showConnections() }
        graph.add(hr)
        log.append("${clock()} hr=$hr gap_ms=$gap state=${state ?: "unknown"}\n")
        if (log.length > 200_000) log.delete(0, 50_000)
        showStats()
        if (connectedToServer) {
            val sample = JSONObject().put("timestamp", System.currentTimeMillis() / 1000.0)
                .put("hr", hr)
            if (state != null && state in 0..5) sample.put("state", state)
            api.sample(sample) { reply, _ ->
                if (reply != null) sent++ else sendErrors++
                showStats()
            }
        }
    }

    private fun startHr() {
        stopRestarts()
        resetLog()
        log.append("${clock()} auto restart on\n")
        measuring = true
        band.measure(true)
        scheduleRestart(75_000)
    }

    private fun scheduleRestart(delayMs: Long) {
        handler.removeCallbacks(restartStop)
        handler.removeCallbacks(restartStart)
        handler.postDelayed(restartStop, delayMs)
    }

    private fun stopRestarts() {
        measuring = false
        handler.removeCallbacks(autoStart)
        handler.removeCallbacks(restartStop)
        handler.removeCallbacks(restartStart)
    }

    private fun showStats() {
        val average = if (count > 1) totalGap / 1000.0 / (count - 1) else 0.0
        hrStats.text = "Readings: $count  ·  gap ${"%.1f".format(average)} s average, " +
                "${"%.1f".format(longestGap / 1000.0)} s longest\n" +
                "Sent to backend: $sent, failed: $sendErrors"
    }

    private fun resetLog() {
        lastHr = -1; count = 0; longestGap = 0; totalGap = 0; sent = 0; sendErrors = 0
        log.append("${clock()} measurement started\n")
        hrStats.text = "Waiting for readings..."
    }

    private fun shareLog() {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "${hrStats.text}\n\n$log")
        startActivity(Intent.createChooser(intent, "Share HR log"))
    }

    private fun clock() = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())

    // ---------- Permissions and lifecycle ----------
    private fun askPermissions(): Boolean {
        val wanted = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            wanted.add(Manifest.permission.BLUETOOTH_SCAN)
            wanted.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
        return missing.isEmpty()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        music.toForeground()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        visible = false
        music.toBackground()
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        bandDialog?.dismiss()
        serverDialog?.dismiss()
        stopRestarts()
        coach.release()
        music.stop()
        band.release()
        api.close()
        super.onDestroy()
    }

    // ---------- Small view helpers ----------
    private fun show(index: Int) {
        if (index == 1) profileLine.text =
            "Checking in as ${userField.text}  ·  change in Profile"
        if (index == 3) {
            if (currentTab != 3) previousTab = currentTab
            showSettings(false)
            loadProfile(false)
        }
        currentTab = index
        if (index == 0) liveAt = 0L   // refresh on the next tick
        // The profile has its own banner. The STOP button stays on every tab.
        headerTop.visibility = visibleIf(index < 3)
        pages.forEachIndexed { i, page -> page.visibility = visibleIf(i == index) }
        navItems.forEachIndexed { i, item ->
            val selected = i == if (index == CHAT) 1 else index
            item.setTextColor(if (selected) Palette.primary else Palette.muted)
            item.background = if (selected) rounded(Palette.primarySoft, 14) else null
        }
    }

    private fun visibleIf(yes: Boolean) = if (yes) View.VISIBLE else View.GONE

    private fun page() = column().apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }

    private fun scroll(content: View) = ScrollView(this).apply { addView(content) }

    private fun spinner(items: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity,
            android.R.layout.simple_spinner_dropdown_item, items)
        background?.setTint(Palette.muted)
        minimumHeight = dp(44)
    }

    /** A 0-10 slider that stays "not answered" until the user touches it. */
    private fun slider(page: LinearLayout, key: String, name: String) {
        var answered = false
        val title = text("$name: not answered", 14f)
        val bar = SeekBar(this).apply {
            max = 10
            progressTintList = ColorStateList.valueOf(Palette.primary)
            thumbTintList = ColorStateList.valueOf(Palette.primary)
            contentDescription = name
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) { answered = true; title.text = "$name: $value / 10" }
            }
            override fun onStartTrackingTouch(s: SeekBar?) {
                answered = true; title.text = "$name: ${bar.progress} / 10"
            }
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        page.addView(title)
        page.addView(bar)
        sliders[key] = bar to { answered }
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
    }
}
