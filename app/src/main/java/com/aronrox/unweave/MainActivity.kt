package com.aronrox.unweave

import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var sfx: Sfx
    private lateinit var theme: Theme
    private lateinit var k: Kit
    private lateinit var root: FrameLayout
    private val worker = Executors.newSingleThreadExecutor()

    internal var route = "main"
    internal var board: BoardView? = null
    private var game: Game? = null
    private var day: LocalDate = LocalDate.now()
    private var month: YearMonth = YearMonth.now()
    private var resumedAt = 0L
    /** The level after this one, built while this one is being played. Only the worker touches it. */
    private var ready: Pair<String, Puzzle>? = null

    private val monthName = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val dayName = DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        sfx = Sfx(this)
        store.visit()
        root = FrameLayout(this)
        root.setOnApplyWindowInsetsListener { v, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else @Suppress("DEPRECATION")
                v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        setContentView(root)
        applyTheme()
        state?.getString("day")?.let { day = LocalDate.parse(it); month = YearMonth.from(day) }
        go(state?.getString("route") ?: "main")
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("route", route); out.putString("day", day.toString()) }
    override fun onResume() { super.onResume(); resumedAt = SystemClock.elapsedRealtime() }
    override fun onPause() { super.onPause(); store.add("seconds", (SystemClock.elapsedRealtime() - resumedAt) / 1000) }
    override fun onDestroy() { sfx.release(); worker.shutdownNow(); super.onDestroy() }

    private fun applyTheme() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        theme = Theme(if (store.look == 0) night else store.look >= 2, store.on("one_colour", false), store.look == 3)
        k = Kit(this, theme)
        root.setBackgroundColor(theme.bg)
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (theme.dark) 0 else light, light)
        } else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = if (theme.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        if (Build.VERSION.SDK_INT < 35) @Suppress("DEPRECATION") { window.statusBarColor = theme.bg; window.navigationBarColor = theme.bg }
    }

    // Moving between screens. A route is a name, or game/<level> or game/d<epoch day>.

    internal fun go(to: String) {
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        route = to
        board = null; game = null
        if (to.startsWith("game/") && store.on("awake", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root.removeAllViews()
        root.addView(when {
            to.startsWith("game/") -> gameScreen(to.substringAfter('/'))
            to == "daily" -> tabbed(dailyScreen())
            to == "me" -> tabbed(meScreen())
            to == "awards" -> page("Awards", awards())
            to == "achievements" -> page("Achievements", achievements())
            to == "name" -> page("Your name", nameScreen())
            to == "settings" -> page("Settings", settings())
            to == "help" -> page("How to play", help())
            to == "about" -> page("About", prose("Unweave 1.4", "An arrow-escape puzzle by Aronrox25.", "Every level is built on your phone and checked so that it can always be cleared.", "Typeface: Familjen Grotesk, under the SIL Open Font License."))
            to == "privacy" -> page("Privacy", prose("Nothing leaves your phone", "Unweave has no ads, no accounts and no tracking. It doesn't ask for internet access, so it can't send anything anywhere.", "Your progress, settings and name are saved on this phone. If Android backup is on, they're included in your own backup. Uninstalling the game removes them."))
            else -> tabbed(mainScreen())
        })
        updateBack()
    }

    private fun parent(): String? = when {
        route == "main" -> null
        route.startsWith("game/d") -> "daily"
        route.startsWith("game/") || route == "daily" || route == "me" -> "main"
        else -> "me"
    }

    private var backCallback: Any? = null
    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val d = onBackInvokedDispatcher
        (backCallback as OnBackInvokedCallback?)?.let { d.unregisterOnBackInvokedCallback(it) }
        backCallback = null
        if (parent() != null) backCallback = OnBackInvokedCallback { parent()?.let { go(it) } }.also {
            d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
        }
    }

    @Deprecated("Used below Android 13")
    override fun onBackPressed() { val p = parent(); if (p != null) go(p) else @Suppress("DEPRECATION") super.onBackPressed() }

    private fun tabbed(content: View): View {
        fun tab(label: String, icon: Int, to: String) = k.col(k.icon(icon, if (route == to) theme.accent else theme.muted, 26),
            k.text(label, 13f, if (route == to) theme.accent else theme.muted, if (route == to) k.bold else k.medium, true)).apply {
            gravity = Gravity.CENTER
            background = k.ripple(null, 16)
            isSelected = route == to
            isFocusable = true
            contentDescription = "$label tab"
            setOnClickListener { if (route != to) go(to) }
        }.lp(0, k.dp(62), 1f)
        return k.col(content.lp(FILL, 0, 1f),
            k.text("Made By Aronrox \u2764\uFE0F", 13f, theme.muted, center = true).lp(FILL, WRAP, t = k.dp(4), b = k.dp(6)),
            View(this).apply { setBackgroundColor(theme.rule) }.lp(FILL, k.dp(1)),
            k.row(tab("Main", R.drawable.ic_home, "main"), tab("Daily", R.drawable.ic_daily, "daily"), tab("Me", R.drawable.ic_me, "me")))
    }

    private fun page(title: String, content: View): View = k.col(
        k.row(k.iconButton(R.drawable.ic_back, "Back") { go("me") }, k.text(title, 20f, face = k.bold, center = true).lp(0, WRAP, 1f), k.gap().lp(k.dp(48), 1)).apply { setPadding(k.dp(8), k.dp(4), k.dp(8), k.dp(4)) },
        ScrollView(this).apply { addView(content); isFillViewport = true }.lp(FILL, 0, 1f))

    // Main

    private fun mainScreen(): View {
        val today = LocalDate.now()
        val n = store.level
        val seed = intArrayOf(LocalDate.now().dayOfYear)
        val demo = BoardView(this, theme).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            demo = { show ->
                val spec = Spec(9, 9, 7, 1 + seed[0]++ % Shapes.COUNT, "", seed[0] * 31L, 2)
                worker.execute { val p = Levels.build(spec); runOnUiThread { if (!isDestroyed) show(p) } }
            }
        }
        val card = k.row(
            SamplerView(this, theme, today.monthValue, store.daysDone(YearMonth.now()) / today.lengthOfMonth().toFloat()).lp(k.dp(48), k.dp(48), r = k.dp(14)),
            k.col(k.text("Daily puzzle", 14f, theme.muted), k.text(dayName.format(today), 19f, face = k.bold)).lp(0, WRAP, 1f),
            k.text(if (store.dayDone(today)) "Done" else "Play", 16f, theme.accent, k.bold)
        ).apply {
            setPadding(k.dp(16), k.dp(14), k.dp(20), k.dp(14))
            background = k.ripple(k.shape(theme.card, 18), 18)
            isFocusable = true
            setOnClickListener { day = today; month = YearMonth.now(); go(if (store.dayDone(today)) "daily" else "game/d${today.toEpochDay()}") }
        }
        return k.col(card, demo.lp(FILL, 0, 1f, t = k.dp(8), b = k.dp(4)),
            k.text("Unweave", 46f, face = k.bold, center = true).apply { letterSpacing = -.03f }.lp(FILL, WRAP, b = k.dp(20)),
            k.patch(if (n == 1 && !store.started("1")) "Start" else "Continue", "Level $n") { go("game/$n") }.lp(FILL, WRAP),
            k.plain("Restart level") { store.clear("$n"); go("game/$n") }.apply { visibility = if (store.started("$n")) View.VISIBLE else View.GONE }.lp(FILL, WRAP, t = k.dp(12))
        ).apply { setPadding(k.dp(24), k.dp(16), k.dp(24), k.dp(20)) }
    }

    // Daily

    private fun dailyScreen(): View {
        val today = LocalDate.now()
        val done = store.daysDone(month)
        fun turn(by: Long) { month = month.plusMonths(by); day = if (month == YearMonth.now()) today else month.atDay(1); go("daily") }
        fun arrow(res: Int, label: String, by: Long, ok: Boolean) = k.iconButton(res, label) { turn(by) }.apply { if (!ok) visibility = View.INVISIBLE }
        val grid = k.col()
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val head = k.row()
        for (i in 0L..6L) head.addView(k.text(first.plus(i).getDisplayName(TextStyle.NARROW, Locale.ENGLISH), 13f, theme.muted, center = true).lp(0, WRAP, 1f))
        grid.addView(head)
        val lead = Math.floorMod(month.atDay(1).dayOfWeek.value - first.value, 7)
        val rows = (lead + month.lengthOfMonth() + 6) / 7
        for (r in 0 until rows) {
            val row = k.row()
            for (c in 0..6) {
                val n = r * 7 + c - lead + 1
                val cell = FrameLayout(this)
                if (n in 1..month.lengthOfMonth()) {
                    val d = month.atDay(n)
                    val open = d <= today
                    val sel = d == day
                    val v: View = if (store.dayDone(d))
                        k.icon(R.drawable.ic_check, if (sel) theme.onAccent else theme.dyes[2]).apply { val p = k.dp(9); setPadding(p, p, p, p) }
                    else k.text("$n", 16f, if (sel) theme.onAccent else if (open) theme.ink else theme.muted, if (sel || d == today) k.bold else k.medium, true)
                    if (!open) v.alpha = .55f
                    v.contentDescription = dayName.format(d) + if (store.dayDone(d)) ", done" else if (!open) ", not open yet" else ""
                    v.background = if (sel) k.shape(theme.accent, 21) else if (d == today) k.shape(0, 21, theme.accent) else null
                    if (open) v.setOnClickListener { day = d; go("daily") }
                    cell.addView(v, FrameLayout.LayoutParams(k.dp(42), k.dp(42), Gravity.CENTER))
                }
                row.addView(cell.lp(0, k.dp(47), 1f))
            }
            grid.addView(row)
        }
        val id = "d${day.toEpochDay()}"
        val verb = if (store.started(id)) "Continue" else if (store.dayDone(day)) "Play again" else "Play"
        return ScrollView(this).apply {
            isFillViewport = true
            addView(k.col(
                k.text("Daily puzzles", 20f, face = k.bold, center = true).lp(FILL, WRAP, b = k.dp(12)),
                SamplerView(this@MainActivity, theme, month.monthValue, done / month.lengthOfMonth().toFloat()).lp(FILL, 0, 1f).apply { minimumHeight = k.dp(120) },
                k.row(arrow(R.drawable.ic_back, "Previous month", -1, month > store.firstMonth),
                    k.col(k.text(monthName.format(month), 19f, face = k.bold, center = true), k.text("$done of ${month.lengthOfMonth()} days", 14f, theme.muted, center = true)).lp(0, WRAP, 1f),
                    arrow(R.drawable.ic_next, "Next month", 1, month < YearMonth.now())).lp(FILL, WRAP, t = k.dp(12), b = k.dp(8)),
                grid,
                k.patch(verb, dayName.format(day)) { go("game/$id") }.lp(FILL, WRAP, t = k.dp(14))
            ).apply { setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(20)) })
        }
    }

    // Me

    private fun meScreen(): View {
        fun item(icon: Int, dye: Int, label: String, note: String, to: String) = k.row(
            k.icon(icon, theme.dyes[dye], 26), k.text(label, 18f).lp(0, WRAP, 1f, l = k.dp(16)),
            k.text(note, 15f, theme.muted).lp(WRAP, WRAP, r = k.dp(8)), k.icon(R.drawable.ic_next, theme.muted, 18)
        ).apply {
            minimumHeight = k.dp(60); setPadding(k.dp(18), 0, k.dp(14), 0)
            background = k.ripple(null, 18); isFocusable = true
            setOnClickListener { go(to) }
        }
        fun group(vararg v: View) = k.col(*v).apply { background = k.shape(theme.card, 18) }.lp(FILL, WRAP, b = k.dp(16))
        val goals = Goals.all(store)
        val full = store.months().count { store.daysDone(it) == it.lengthOfMonth() }
        return ScrollView(this).apply {
            addView(k.col(k.text("Me", 20f, face = k.bold, center = true).lp(FILL, WRAP, b = k.dp(16)),
                group(item(R.drawable.ic_me, 0, store.name.ifEmpty { "Add your name" }, if (store.name.isEmpty()) "" else "Edit", "name")),
                group(item(R.drawable.ic_daily, 1, "Awards", "$full", "awards"), item(R.drawable.ic_award, 3, "Achievements", "${goals.count { it.done }} of ${goals.size}", "achievements")),
                group(item(R.drawable.ic_settings, 0, "Settings", "", "settings")),
                group(item(R.drawable.ic_help, 2, "How to play", "", "help"), item(R.drawable.ic_info, 0, "About", "", "about"), item(R.drawable.ic_shield, 1, "Privacy", "", "privacy"))
            ).apply { setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(16)) })
        }
    }

    private fun nameScreen(): View {
        val field = EditText(this).apply {
            setText(store.name); setSelection(text.length)
            hint = "Type your name"
            textSize = 20f; typeface = k.medium
            setTextColor(theme.ink); setHintTextColor(theme.muted)
            background = k.shape(theme.card, 16, theme.rule)
            setPadding(k.dp(18), k.dp(16), k.dp(18), k.dp(16))
            filters = arrayOf(InputFilter.LengthFilter(20))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        fun save() { store.name = field.text.toString().trim(); go("me") }
        field.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) save() } }
        field.post { field.requestFocus(); getSystemService(InputMethodManager::class.java).showSoftInput(field, 0) }
        return k.col(field.lp(FILL, WRAP, t = k.dp(8)),
            k.text("Shown in Me and when you clear a puzzle. It stays on this phone. Leave it empty to remove it.", 15f, theme.muted).lp(FILL, WRAP, l = k.dp(4), t = k.dp(10), r = k.dp(4), b = k.dp(18)),
            k.patch("Save name") { save() }.lp(FILL, WRAP)
        ).apply { setPadding(k.dp(20), 0, k.dp(20), k.dp(24)) }
    }

    private fun awards(): View {
        val out = k.col().apply { setPadding(k.dp(16), k.dp(8), k.dp(16), k.dp(24)) }
        out.addView(k.text("Finish a day's puzzle to add stitches. Finish every day to complete the month.", 15f, theme.muted).lp(FILL, WRAP, l = k.dp(4), r = k.dp(4), b = k.dp(8)))
        for ((year, months) in store.months().groupBy { it.year }) {
            out.addView(k.text("$year", 24f, face = k.bold).lp(FILL, WRAP, l = k.dp(4), t = k.dp(12), b = k.dp(8)))
            for (three in months.chunked(3)) {
                val row = k.row()
                for (i in 0..2) row.addView(three.getOrNull(i)?.let { m ->
                    val n = store.daysDone(m)
                    k.col(SamplerView(this, theme, m.monthValue, n / m.lengthOfMonth().toFloat()).lp(FILL, k.dp(92)),
                        k.text(m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH), 15f, face = k.bold, center = true).lp(FILL, WRAP, t = k.dp(8)),
                        k.text("$n of ${m.lengthOfMonth()}", 14f, theme.muted, center = true)).apply {
                        setPadding(0, k.dp(10), 0, k.dp(10)); background = k.ripple(null, 16)
                        setOnClickListener { month = m; day = if (m == YearMonth.now()) LocalDate.now() else m.atDay(1); go("daily") }
                    }
                }.let { it ?: k.gap() }.lp(0, WRAP, 1f))
                out.addView(row)
            }
        }
        return out
    }

    private fun achievements(): View {
        val out = k.col().apply { setPadding(k.dp(20), 0, k.dp(20), k.dp(24)) }
        val (done, open) = Goals.all(store).partition { it.done }
        fun section(title: String, l: List<Goal>) {
            if (l.isEmpty()) return
            out.addView(k.text(title, 15f, theme.muted, k.bold).lp(FILL, WRAP, t = k.dp(16), b = k.dp(4)))
            for (g in l) {
                val part = minOf(1f, g.now.toFloat() / g.target)
                val ring = FrameLayout(this)
                ring.addView(RingView(this, theme, part), FrameLayout.LayoutParams(k.dp(54), k.dp(54)))
                ring.addView(if (g.done) k.icon(R.drawable.ic_check, theme.dyes[2]) else k.text("${(part * 100).toInt()}%", 13f), FrameLayout.LayoutParams(if (g.done) k.dp(24) else WRAP, if (g.done) k.dp(24) else WRAP, Gravity.CENTER))
                out.addView(k.row(ring, k.col(k.text(g.name, 17f, face = k.bold), k.text(g.what, 15f, theme.muted)).lp(0, WRAP, 1f, l = k.dp(16))).lp(FILL, WRAP, t = k.dp(8), b = k.dp(8)))
            }
        }
        section("In progress", open.sortedByDescending { it.now.toFloat() / it.target })
        section("Done", done)
        return out
    }

    private fun settings(): View {
        fun toggle(label: String, note: String, key: String, def: Boolean, then: () -> Unit = {}) = k.row(
            k.col(k.text(label, 18f), k.text(note, 14f, theme.muted)).lp(0, WRAP, 1f, r = k.dp(12)),
            @Suppress("UseSwitchCompatOrMaterialCode") Switch(this).apply {
                isChecked = store.on(key, def); contentDescription = label
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = android.content.res.ColorStateList(states, intArrayOf(theme.accent, theme.muted))
                trackTintList = android.content.res.ColorStateList(states, intArrayOf(theme.accent, theme.muted))
                setOnCheckedChangeListener { _, v -> store.set(key, v); then() }
            }).apply { minimumHeight = k.dp(72) }
        val looks = k.col()
        listOf("Phone setting", "Light", "Dark", "AMOLED black").chunked(2).forEachIndexed { r, pair ->
            val row = k.row()
            pair.forEachIndexed { c, s ->
                val i = r * 2 + c
                val on = store.look == i
                row.addView(k.text(s, 16f, if (on) theme.onAccent else theme.ink, k.bold, true).apply {
                    background = k.ripple(k.shape(if (on) theme.accent else theme.card, 14), 14)
                    isSelected = on; isFocusable = true
                    setOnClickListener { store.look = i; applyTheme(); go("settings") }
                }.lp(0, k.dp(50), 1f, l = if (c > 0) k.dp(8) else 0))
            }
            looks.addView(row.lp(FILL, WRAP, t = if (r > 0) k.dp(8) else 0))
        }
        return k.col(k.text("Theme", 18f).lp(FILL, WRAP, t = k.dp(8), b = k.dp(10)), looks.lp(FILL, WRAP, b = k.dp(10)),
            toggle("One arrow colour", "Off: each direction has its own colour", "one_colour", false) { applyTheme(); go("settings") },
            toggle("Sound", "Plucks, bumps and the finish chord", "sound", true),
            toggle("Vibration", "A tap for each arrow, a buzz for a blocked one", "haptics", true),
            toggle("Keep screen on", "While a puzzle is open", "awake", false)
        ).apply { setPadding(k.dp(20), 0, k.dp(20), k.dp(24)) }
    }

    private fun prose(title: String, vararg paras: String) = k.col(k.text(title, 24f, face = k.bold).lp(FILL, WRAP, t = k.dp(8), b = k.dp(12))).apply {
        setPadding(k.dp(24), 0, k.dp(24), k.dp(24))
        paras.forEach { addView(k.text(it, 17f).apply { setLineSpacing(0f, 1.2f) }.lp(FILL, WRAP, b = k.dp(14))) }
    }

    private fun help() = prose("Clear every arrow",
        "Tap an arrow and it slides off the way it points. It needs a clear path all the way to the edge.",
        "Tap one that's blocked and you lose a heart. Tapping empty space costs nothing.",
        "The arrow under your finger grows before it moves. Slide your finger away to change your mind.",
        "Hint shows an arrow that can leave now. Use it as often as you like.",
        "Erase takes off any arrow you tap next, even a blocked one. It never runs out either.",
        "Paths draws a line from every arrow to the edge, so you can see what is in the way.",
        "Pinch to zoom in on big boards, then drag to move around.",
        "Later levels add new pieces:",
        *Twist.entries.map { it.tip }.toTypedArray())

    // Game

    private inner class Game(val id: String, val puzzle: Puzzle, val alive: BooleanArray, var hearts: Int, val count: TextView, val heartRow: LinearLayout, val shell: FrameLayout, val bar: View) {
        val daily = id.startsWith("d")
        var run = 0
        var refilled = false
        val part get() = alive.count { !it } / alive.size.toFloat()
        fun show() {
            count.text = alive.count { it }.toString()
            count.contentDescription = "${count.text} arrows left"
            bar.pivotX = 0f; bar.scaleX = part
            heartRow.contentDescription = "$hearts hearts left"
            for (i in 0..2) (heartRow.getChildAt(i) as ImageView).setColorFilter(if (i < hearts) theme.dyes[1] else theme.rule)
        }
    }

    private fun gameScreen(id: String): View {
        val daily = id.startsWith("d")
        val date = if (daily) LocalDate.ofEpochDay(id.drop(1).toLong()) else null
        val spec = if (date != null) Levels.daily(date.toEpochDay()) else Levels.spec(id.toInt())
        if (date != null) { day = date; month = YearMonth.from(date) }
        fun chip(v: View) = FrameLayout(this).apply { addView(v); background = k.shape(theme.card, 12); setPadding(k.dp(12), k.dp(7), k.dp(12), k.dp(7)) }
        val count = k.text("", 16f, theme.ink, k.bold)
        val hearts = k.row().apply { gravity = Gravity.CENTER; repeat(3) { addView(k.icon(R.drawable.ic_heart, theme.rule, 26).lp(k.dp(26), k.dp(26), l = k.dp(4), r = k.dp(4))) } }
        val bar = View(this).apply { background = k.shape(theme.dyes[2], 2); pivotX = 0f; scaleX = 0f }
        val view = BoardView(this, theme)
        val shell = FrameLayout(this)
        fun tool(icon: Int, label: String, click: (View) -> Unit) = k.row(k.icon(icon, theme.ink, 24), k.text(label, 16f, face = k.bold).lp(WRAP, WRAP, l = k.dp(7))).apply {
            gravity = Gravity.CENTER; background = k.ripple(k.shape(theme.card, 16), 16); clipToOutline = true; isFocusable = true
            setOnClickListener { click(this) }
        }
        fun mark(v: View, on: Boolean) { v.isSelected = on; v.background = k.ripple(k.shape(theme.card, 16, if (on) theme.accent else 0), 16) }
        val eraser = tool(R.drawable.ic_erase, "Erase") { v -> if (game != null && game!!.hearts > 0) { view.erasing = !view.erasing; mark(v, view.erasing) } }
        val tip = when (id) {
            "1" -> "Tap an arrow to slide it off. It needs a clear path to the edge."
            "2" -> "Stuck? Hint is always free, as many times as you like."
            "3" -> "Erase takes off any arrow, even a blocked one."
            "10" -> "Pinch to zoom in on bigger boards."
            else -> Twist.entries.firstOrNull { "${it.from}" == id }?.tip ?: ""
        }
        shell.addView(k.col(
            k.row(k.iconButton(R.drawable.ic_back, "Back") { go(parent() ?: "main") },
                k.text(if (date != null) dayName.format(date) else "Level $id", 20f, face = k.bold, center = true).lp(0, WRAP, 1f),
                k.iconButton(R.drawable.ic_restart, "Restart") { askRestart() }).apply { setPadding(k.dp(8), k.dp(4), k.dp(8), 0) },
            k.row(FrameLayout(this).apply { addView(chip(k.row(k.icon(R.drawable.ic_arrow, theme.muted, 18), count.lp(WRAP, WRAP, l = k.dp(6)))), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL)) }.lp(0, WRAP, 1f),
                hearts,
                FrameLayout(this).apply { addView(chip(k.text(spec.tag, 16f, when (spec.tag) { "Hard" -> theme.dyes[3]; "Expert" -> theme.dyes[1]; "Master" -> theme.accent; else -> theme.muted }, k.bold)), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL)) }.lp(0, WRAP, 1f)
            ).apply { setPadding(k.dp(16), k.dp(4), k.dp(16), k.dp(4)) },
            FrameLayout(this).apply { background = k.shape(theme.rule, 2); addView(bar, FrameLayout.LayoutParams(FILL, FILL)) }.lp(FILL, k.dp(4), l = k.dp(16), t = k.dp(8), r = k.dp(16)),
            k.text(tip, 16f, theme.muted, center = true).apply { if (tip.isEmpty()) visibility = View.GONE; setPadding(k.dp(32), k.dp(12), k.dp(32), 0) },
            view.lp(FILL, 0, 1f),
            k.row(tool(R.drawable.ic_hint, "Hint") { if (game != null && game!!.hearts > 0) view.hint() }.lp(0, k.dp(58), 1f, r = k.dp(8)),
                eraser.lp(0, k.dp(58), 1f, r = k.dp(8)),
                tool(R.drawable.ic_ruler, "Paths") { v ->
                    view.guides = !view.guides
                    mark(v, view.guides)
                }.lp(0, k.dp(58), 1f)).apply { setPadding(k.dp(16), k.dp(8), k.dp(16), k.dp(20)); tag = "tools" }
        ).apply { tag = "content" }, FrameLayout.LayoutParams(FILL, FILL))
        board = view
        val here = route
        worker.execute {
            val p = ready?.takeIf { it.first == id }?.second ?: Levels.build(spec)
            runOnUiThread { if (!isDestroyed && route == here && board === view) begin(id, p, view, count, hearts, shell, bar) { mark(eraser, false) } }
        }
        return shell
    }

    private fun begin(id: String, p: Puzzle, view: BoardView, count: TextView, hearts: LinearLayout, shell: FrameLayout, bar: View, eraserOff: () -> Unit) {
        val saved = store.load(id, p.arrows.size)
        val alive = saved?.alive ?: BooleanArray(p.arrows.size) { true }
        val g = Game(id, p, alive, saved?.hearts ?: 3, count, hearts, shell, bar)
        g.refilled = saved?.refilled ?: false
        game = g
        g.show()
        view.onErased = {
            eraserOff()
            buzz(view, false)
            g.show()
            if (alive.none { it }) finish(g) else store.save(id, alive, g.hearts, g.refilled)
        }
        view.onPulled = { i ->
            g.run++
            store.add("arrows", if (p.arrows[i].mate >= 0) 2 else 1)
            if (store.on("sound")) sfx.pull(g.run)
            buzz(view, false)
            g.show()
            // Progress is banked on the last tap, so closing the game mid-celebration loses nothing.
            if (alive.none { it }) finish(g) else store.save(id, alive, g.hearts, g.refilled)
        }
        view.onBlocked = {
            g.run = 0
            g.hearts--
            if (store.on("sound")) sfx.bump()
            buzz(view, true)
            g.show()
            store.save(id, alive, g.hearts, g.refilled)
            if (g.hearts <= 0) { view.interactive = false; view.postDelayed({ if (game === g) outOfHearts(g, view) }, 450) }
        }
        view.onCleared = { if (game === g) cleared(g) }
        view.setPuzzle(p, alive)
        if (!g.daily) worker.execute { val next = id.toInt() + 1; if (ready?.first != "$next") ready = "$next" to Levels.build(Levels.spec(next)) }
        if (g.hearts <= 0) { view.interactive = false; outOfHearts(g, view) }
    }

    private fun buzz(v: View, blocked: Boolean) {
        if (!store.on("haptics")) return
        v.performHapticFeedback(when {
            !blocked -> HapticFeedbackConstants.VIRTUAL_KEY
            Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.REJECT
            else -> HapticFeedbackConstants.LONG_PRESS
        })
    }

    private fun finish(g: Game) {
        store.clear(g.id)
        if (g.hearts == 3 && !g.refilled) store.add("clean")
        if (g.daily) store.finishDay(LocalDate.ofEpochDay(g.id.drop(1).toLong())) else if (g.id.toInt() == store.level) store.level++
        if (store.on("sound")) board?.postDelayed({ sfx.win() }, 350)
    }

    private fun panel(shell: FrameLayout, title: String, body: String, vararg buttons: View) {
        shell.findViewWithTag<View>("panel")?.let { shell.removeView(it) }
        val v = k.col(k.text(title, 28f, face = k.bold, center = true), k.text(body, 17f, theme.muted, center = true).lp(FILL, WRAP, t = k.dp(6), b = k.dp(18))).apply {
            tag = "panel"; isClickable = true
            background = k.shape(theme.card, 28)
            setPadding(k.dp(24), k.dp(24), k.dp(24), k.dp(24))
            buttons.forEachIndexed { i, b -> addView(b.lp(FILL, WRAP, t = if (i > 0) k.dp(10) else 0)) }
        }
        shell.addView(v, FrameLayout.LayoutParams(FILL, WRAP, Gravity.BOTTOM).apply { setMargins(k.dp(12), 0, k.dp(12), k.dp(12)) })
        v.translationY = k.dp(320).toFloat()
        v.animate().translationY(0f).setDuration(260).start()
    }

    private fun closePanel(shell: FrameLayout) { shell.findViewWithTag<View>("panel")?.let { shell.removeView(it) } }

    private fun cleared(g: Game) {
        // Lift the finished picture clear of the panel.
        g.shell.findViewWithTag<View>("tools")?.visibility = View.GONE
        g.shell.post { g.shell.findViewWithTag<View>("content")?.setPadding(0, 0, 0, (g.shell.findViewWithTag<View>("panel")?.height ?: 0) + k.dp(12)) }
        val praise = if (store.name.isEmpty()) "" else "Well done, ${store.name}! "
        val hearts = praise + if (g.refilled) "Hearts refilled along the way." else when (g.hearts) { 3 -> "No hearts lost."; 2 -> "One heart lost."; else -> "Cleared on your last heart." }
        if (g.daily) {
            val d = LocalDate.ofEpochDay(g.id.drop(1).toLong())
            val m = YearMonth.from(d)
            val n = store.daysDone(m)
            panel(g.shell, "${dayName.format(d)} done", if (n == m.lengthOfMonth()) praise + "That completes the month's sampler." else "$hearts $n of ${m.lengthOfMonth()} days this month.", k.patch("Back to calendar") { go("daily") })
        } else {
            val next = g.id.toInt() + 1
            panel(g.shell, "Level ${g.id} cleared", hearts, k.patch("Next", "Level $next") { go("game/$next") })
        }
        confetti(g.shell)
    }

    /** Skipped when the phone is set to remove animations. */
    private fun confetti(shell: FrameLayout) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        lateinit var v: ConfettiView
        v = ConfettiView(this, theme, SystemClock.uptimeMillis()) { shell.removeView(v) }
        v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        shell.addView(v, FrameLayout.LayoutParams(FILL, FILL))
    }

    private fun outOfHearts(g: Game, view: BoardView) = panel(g.shell, "Out of hearts", "You've cleared ${(g.part * 100).toInt()}%. Refill them and carry on from here, or start the level again.",
        k.patch("Refill hearts") { g.hearts = 3; g.refilled = true; g.show(); store.save(g.id, g.alive, 3, true); view.interactive = true; closePanel(g.shell) },
        k.plain("Start again") { store.clear(g.id); go(route) })

    private fun askRestart() {
        val g = game ?: return
        if (g.hearts <= 0 || g.alive.none { it }) return
        if (g.alive.all { it } && g.hearts == 3) return
        panel(g.shell, "Start this level again?", "All the arrows and hearts come back.",
            k.patch("Start again") { store.clear(g.id); go(route) }, k.plain("Keep playing") { closePanel(g.shell) })
    }
}
