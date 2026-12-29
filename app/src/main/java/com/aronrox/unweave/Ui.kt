package com.aronrox.unweave

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

private fun hex(s: String) = android.graphics.Color.parseColor(s)

/** Dyed threads on linen by day, on dark cloth by night, or on pure black for OLED screens. Thread order: up, right, down, left. */
class Theme @JvmOverloads constructor(val dark: Boolean, oneColour: Boolean, black: Boolean = false) {
    val bg = hex(if (black) "#000000" else if (dark) "#191A2B" else "#E3EAEC")
    val card = hex(if (black) "#15161F" else if (dark) "#262840" else "#F7FAFA")
    val ink = hex(if (dark) "#ECEEF6" else "#1F2440")
    val muted = hex(if (dark) "#A6ABC4" else "#566077")
    val rule = hex(if (black) "#2E3045" else if (dark) "#3A3D5C" else "#CBD5D9")
    val dyes = (if (dark) listOf("#8C9BFF", "#FF7D9C", "#4FD0BC", "#F2B64A") else listOf("#3442A8", "#B52C55", "#0C7568", "#9A6100")).map(::hex).toIntArray()
    val thread = if (oneColour) IntArray(4) { ink } else dyes
    val accent = dyes[0]
    val onAccent = hex(if (dark) "#191A2B" else "#FFFFFF")
    val alert = hex(if (dark) "#FF5A4F" else "#D9261C")
}

/** Small view-building kit so screens read as a list of what is on them. */
class Kit(val a: Activity, val t: Theme) {
    private val density = a.resources.displayMetrics.density
    val bold: Typeface = a.resources.getFont(R.font.familjen_bold)
    val medium: Typeface = a.resources.getFont(R.font.familjen_medium)
    fun dp(v: Int) = (v * density + .5f).toInt()

    fun text(s: String, size: Float, color: Int = t.ink, face: Typeface = medium, center: Boolean = false) = TextView(a).apply {
        text = s; textSize = size; setTextColor(color); typeface = face
        if (center) gravity = Gravity.CENTER
    }

    fun shape(color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != 0) setStroke(dp(2), stroke)
    }

    fun ripple(base: Drawable?, radius: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf((t.ink and 0xFFFFFF) or 0x33000000), base, shape(-1, radius))

    fun col(vararg v: View) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; v.forEach { addView(it) } }
    fun row(vararg v: View) = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; v.forEach { addView(it) } }
    fun gap() = View(a)

    fun icon(res: Int, color: Int, size: Int = 24) = ImageView(a).apply {
        setImageResource(res); setColorFilter(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun iconButton(res: Int, label: String, color: Int = t.ink, click: () -> Unit) = ImageView(a).apply {
        setImageResource(res); setColorFilter(color); contentDescription = label
        val p = dp(12); setPadding(p, p, p, p)
        background = ripple(null, 24)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        setOnClickListener { click() }
    }

    /** Main action, drawn as a sewn-on patch. */
    fun patch(label: String, sub: String = "", click: () -> Unit): View = object : LinearLayout(a) {
        val sew = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat(); strokeCap = Paint.Cap.ROUND
            color = t.onAccent; alpha = 120
            pathEffect = DashPathEffect(floatArrayOf(dp(6).toFloat(), dp(6).toFloat()), 0f)
        }
        override fun onDraw(c: Canvas) {
            val i = dp(5).toFloat(); val r = dp(11).toFloat()
            c.drawRoundRect(i, i, width - i, height - i, r, r, sew)
        }
    }.apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setWillNotDraw(false)
        minimumHeight = dp(64)
        background = ripple(shape(t.accent, 16), 16)
        clipToOutline = true
        addView(text(label, 19f, t.onAccent, bold, true))
        if (sub.isNotEmpty()) addView(text(sub, 14f, t.onAccent, medium, true))
        contentDescription = if (sub.isEmpty()) label else "$label, $sub"
        isFocusable = true
        setOnClickListener { click() }
    }

    fun plain(label: String, click: () -> Unit) = text(label, 17f, t.ink, bold, true).apply {
        minHeight = dp(54)
        background = ripple(shape(0, 16, t.rule), 16)
        clipToOutline = true
        isFocusable = true
        setOnClickListener { click() }
    }
}

fun View.lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0): View = apply {
    layoutParams = LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }
}
const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** A month's award: a cross-stitch motif that gains stitches with each day finished. */
class SamplerView(c: Context, private val t: Theme, private val month: Int, private val part: Float) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    override fun onDraw(c: Canvas) {
        val n = 15
        val mask = Shapes.mask(month, n, n)
        val order = IntArray(n * n) { it }.also { Rng(month * 77L).shuffle(it) }.filter { mask[it] }
        val done = (order.size * part).toInt().let { if (part > 0f) maxOf(1, it) else 0 }
        val s = min(width, height) / n.toFloat()
        val ox = (width - s * n) / 2; val oy = (height - s * n) / 2
        p.strokeWidth = s * .2f
        order.forEachIndexed { k, cell ->
            val x = ox + (cell % n + .5f) * s; val y = oy + (cell / n + .5f) * s; val r = s * .3f
            val edge = listOf(-1, 1, -n, n).any { d -> val q = cell + d; q !in mask.indices || !mask[q] || (cell % n == 0 && d == -1) || (cell % n == n - 1 && d == 1) }
            p.color = if (k < done) t.dyes[(month + if (edge) 1 else 0) % 4] else t.rule
            c.drawLine(x - r, y - r, x + r, y + r, p)
            c.drawLine(x - r, y + r, x + r, y - r, p)
        }
    }
}

class RingView(c: Context, private val t: Theme, private val part: Float) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    override fun onDraw(c: Canvas) {
        val w = width * .1f
        p.strokeWidth = w; p.color = t.rule
        c.drawOval(w, w, width - w, height - w, p)
        p.color = t.dyes[2]
        if (part > 0) c.drawArc(w, w, width - w, height - w, -90f, 360 * min(1f, part), false, p)
    }
}

class Sfx(c: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
    private val pull = pool.load(c, R.raw.pull, 1)
    private val bump = pool.load(c, R.raw.bump, 1)
    private val win = pool.load(c, R.raw.win, 1)
    private val scale = floatArrayOf(1f, 1.122f, 1.26f, 1.498f, 1.682f) // pentatonic, so any run of pulls sounds in tune
    fun pull(n: Int) = pool.play(pull, .7f, .7f, 1, 0, scale[n % 5])
    fun bump() = pool.play(bump, .9f, .9f, 1, 0, 1f)
    fun win() = pool.play(win, .8f, .8f, 2, 0, 1f)
    fun release() = pool.release()
}
