package com.aronrox.unweave

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Draws one board and turns touches into moves. Rules live in [Puzzle]; hearts and saving live in the activity. */
class BoardView(context: Context, private val theme: Theme) : View(context) {
    var onPulled: (Int) -> Unit = {}
    var onBlocked: (Int) -> Unit = {}
    var onCleared: () -> Unit = {}
    /** Ruler tool: draws every way out. */
    /** The next arrow tapped is taken off, blocked or not. */
    var erasing = false
        set(v) { field = v; invalidate() }
    var onErased: (Int) -> Unit = {}
    var guides = false
        set(v) { field = v; invalidate() }
    var interactive = true
    /** Plays itself, for the home screen. Asked for a board, it hands one back when it is ready. */
    var demo: (((Puzzle) -> Unit) -> Unit)? = null

    private var puzzle: Puzzle? = null
    private var alive = BooleanArray(0)
    private var paths = arrayOf<Path>()
    private var exits = arrayOf<Path>()
    private var tracks = arrayOf<Array<Track?>>()

    private var cs = 1f
    private var ox = 0f
    private var oy = 0f
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f

    private var pressed = -1
    private var hinted = -1
    private var hintEnd = 0
    private var pressedEnd = 0
    private var clearedAt = 0L

    private enum class Kind { LEAVE, BUMP, ERASE }
    private class Move(val arrow: Int, val end: Int, val start: Long, val kind: Kind, val blocker: Int, val reach: Float)

    /** Cells an arrow passes over: its own body, tail first, then the way out. */
    private class Track(val cells: IntArray, val body: Int, val lastDir: Int, val jump: BooleanArray)
    private val moves = ArrayList<Move>()

    private val dp = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stitch = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val scratch = Path()
    private val headPath = Path()

    val zoomed get() = zoom > 1.01f

    fun setPuzzle(p: Puzzle, aliveNow: BooleanArray) {
        puzzle = p
        alive = aliveNow
        moves.clear()
        pressed = -1; hinted = -1; clearedAt = 0L
        zoom = 1f; panX = 0f; panY = 0f
        measureBoard()
        invalidate()
    }

    /** Points at a removable arrow and returns it. */
    fun hint(): Int {
        val p = puzzle ?: return -1
        if (hinted < 0 || !alive[hinted]) hinted = p.hint(alive)
        if (hinted >= 0) hintEnd = p.wayOut(hinted, alive)
        if (hinted >= 0 && zoomed) {
            val head = p.arrows[hinted].cells.let { if (hintEnd == 0) it.last() else it[0] }
            val fx = panX; val fy = panY
            val tx = width / 2f - (ox + (head % p.w + .5f) * cs) * zoom
            val ty = height / 2f - (oy + (head / p.w + .5f) * cs) * zoom
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280
                addUpdateListener { val f = it.animatedValue as Float; panX = fx + (tx - fx) * f; panY = fy + (ty - fy) * f; clampPan(); invalidate() }
                start()
            }
        }
        invalidate()
        return hinted
    }

    // Layout

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { zoom = 1f; panX = 0f; panY = 0f; measureBoard() }

    private fun measureBoard() {
        val p = puzzle ?: return
        if (width == 0 || height == 0) return
        val pad = 14 * dp
        cs = min(min((width - 2 * pad) / p.w, (height - 2 * pad) / p.h), 40 * dp)
        ox = (width - cs * p.w) / 2
        oy = (height - cs * p.h) / 2
        tracks = Array(p.arrows.size) { i -> Array(2) { end -> if (end == 1 && !p.arrows[i].twoWay) null else track(p, i, end) } }
        paths = Array(p.arrows.size) { Path().also { path -> trace(p, tracks[it][0]!!, 0f, p.arrows[it].cells.size - 1f, path) } }
        exits = Array(p.arrows.size) { i -> Path().also { path ->
            for (t in tracks[i]) if (t != null) trace(p, t, t.body - .6f, t.cells.size - .5f, scratch).also { path.addPath(scratch) }
        } }
    }

    private fun track(p: Puzzle, i: Int, end: Int): Track {
        val a = p.arrows[i]
        val r = p.route(i, end)
        val cells = (if (end == 0) a.cells else a.cells.reversedArray()) + r.cells
        return Track(cells, a.cells.size, r.lastDir, BooleanArray(cells.size) { it + 1 < cells.size && p.field.portal[cells[it]] == cells[it + 1] })
    }

    private fun clampPan() {
        panX = panX.coerceIn(width - width * zoom, 0f)
        panY = panY.coerceIn(height - height * zoom, 0f)
    }

    // Geometry. Distance along a track is in cells from the arrow's tail; past the last cell it runs straight on.

    private fun col(p: Puzzle, t: Track, d: Float) = ox + (at(p, t, d, true) + .5f) * cs
    private fun row(p: Puzzle, t: Track, d: Float) = oy + (at(p, t, d, false) + .5f) * cs

    private fun at(p: Puzzle, t: Track, d: Float, horizontal: Boolean): Float {
        val last = t.cells.size - 1
        fun v(i: Int) = (if (horizontal) t.cells[i] % p.w else t.cells[i] / p.w).toFloat()
        if (d >= last) return v(last) + (d - last) * (if (horizontal) DX[t.lastDir] else DY[t.lastDir])
        val i = floor(d).toInt()
        if (t.jump[i]) return v(if (d - i < .001f) i else i + 1)
        return v(i) + (v(i + 1) - v(i)) * (d - i)
    }

    /** Heading at [d]; inside a ring it is the heading on the far side. */
    private fun heading(p: Puzzle, t: Track, d: Float): Int {
        var i = floor(d - .001f).toInt().coerceAtLeast(0)
        while (i < t.cells.size - 1 && t.jump[i]) i++
        if (i >= t.cells.size - 1) return t.lastDir
        return (0..3).first { p.field.step(t.cells[i], it) == t.cells[i + 1] }
    }

    private val xs = FloatArray(256)
    private val ys = FloatArray(256)

    /** Line along the track between two distances, broken where it passes through a ring. */
    private fun trace(p: Puzzle, t: Track, from: Float, to: Float, out: Path) {
        out.rewind()
        var n = 0
        fun add(d: Float) { if (n < xs.size) { xs[n] = col(p, t, d); ys[n] = row(p, t, d); n++ } }
        fun flush() { if (n > 1) smooth(n, out); n = 0 }
        var d = from
        while (d < to) {
            val i = floor(d + .0001f).toInt()
            val next = min(to, i + 1f)
            if (i < t.cells.size - 1 && t.jump[i]) flush() else { if (n == 0) add(d); add(next) }
            d = if (next <= d) i + 1f else next
        }
        flush()
    }

    private fun smooth(n: Int, out: Path) {
        out.moveTo(xs[0], ys[0])
        for (j in 1 until n - 1) {
            val ax = xs[j] - xs[j - 1]; val ay = ys[j] - ys[j - 1]
            val bx = xs[j + 1] - xs[j]; val by = ys[j + 1] - ys[j]
            val la = hypot(ax, ay); val lb = hypot(bx, by)
            if (la < .01f || lb < .01f || abs(ax * by - ay * bx) < .01f * la * lb) { out.lineTo(xs[j], ys[j]); continue }
            val r = min(cs * .42f, min(la, lb) * .5f)
            out.lineTo(xs[j] - ax / la * r, ys[j] - ay / la * r)
            out.quadTo(xs[j], ys[j], xs[j] + bx / lb * r, ys[j] + by / lb * r)
        }
        out.lineTo(xs[n - 1], ys[n - 1])
    }

    // Drawing

    private fun colour(p: Puzzle, i: Int): Int {
        val a = p.arrows[i]
        return if (a.lock >= 0 && alive[a.lock]) theme.muted else if (a.twoWay) theme.ink else theme.thread[a.dir]
    }

    private fun drawArrow(c: Canvas, p: Puzzle, i: Int, s: Float, color: Int, bold: Float = 1f, end: Int = 0) {
        val t = tracks[i][end] ?: return
        val tip = s + t.body - 1
        line.color = color
        line.strokeWidth = cs * .27f * bold
        val path = if (s == 0f) paths[i] else scratch.also { trace(p, t, s, tip, it) }
        c.drawPath(path, line)
        head(c, col(p, t, tip), row(p, t, tip), heading(p, t, tip), color, bold)
        if (p.arrows[i].twoWay) {
            val d = (heading(p, t, s + .01f) + 2) % 4
            head(c, col(p, t, s), row(p, t, s), d, color, bold)
        }
    }

    private fun head(c: Canvas, hx: Float, hy: Float, dir: Int, color: Int, bold: Float) {
        val dx = DX[dir] * cs; val dy = DY[dir] * cs
        val half = .33f * bold
        headPath.rewind()
        headPath.moveTo(hx + dx * .40f, hy + dy * .40f)
        headPath.lineTo(hx - dx * .10f - dy * half, hy - dy * .10f + dx * half)
        headPath.lineTo(hx - dx * .10f + dy * half, hy - dy * .10f - dx * half)
        headPath.close()
        fill.color = color
        c.drawPath(headPath, fill)
        // Rounds the head's corners.
        line.color = color
        line.strokeWidth = cs * .10f
        c.drawPath(headPath, line)
    }

    private fun cx(p: Puzzle, cell: Int) = ox + (cell % p.w + .5f) * cs
    private fun cy(p: Puzzle, cell: Int) = oy + (cell / p.w + .5f) * cs

    /** Turn tiles and rings, under the arrows. */
    private fun drawTiles(c: Canvas, p: Puzzle) {
        var ring = 0
        for (cell in p.owner.indices) {
            val x = cx(p, cell); val y = cy(p, cell)
            val d = p.field.turn[cell]
            if (d >= 0) {
                val q = cs * .42f
                fill.color = theme.rule
                c.drawRoundRect(x - q, y - q, x + q, y + q, cs * .14f, cs * .14f, fill)
                val ux = DX[d] * cs; val uy = DY[d] * cs
                headPath.rewind()
                headPath.moveTo(x - ux * .1f - uy * .2f, y - uy * .1f + ux * .2f)
                headPath.lineTo(x + ux * .14f, y + uy * .14f)
                headPath.lineTo(x - ux * .1f + uy * .2f, y - uy * .1f - ux * .2f)
                line.color = theme.ink; line.strokeWidth = cs * .11f
                c.drawPath(headPath, line)
            }
            val twin = p.field.portal[cell]
            if (twin > cell) {
                line.color = theme.dyes[if (ring++ % 2 == 0) 1 else 2]
                for (q in intArrayOf(cell, twin)) {
                    line.strokeWidth = cs * .12f
                    c.drawCircle(cx(p, q), cy(p, q), cs * .38f, line)
                    line.strokeWidth = cs * .08f
                    c.drawCircle(cx(p, q), cy(p, q), cs * .17f, line)
                }
            }
        }
    }

    /** Keys, padlocks and the cord between tied arrows, on top of everything that is standing still. */
    private fun drawBadges(c: Canvas, p: Puzzle, busy: Set<Int>) {
        for (i in p.arrows.indices) {
            val a = p.arrows[i]
            if (!alive[i] || i in busy) continue
            val x = cx(p, a.cells[(a.cells.size - 1) / 2]); val y = cy(p, a.cells[(a.cells.size - 1) / 2])
            if (a.mate > i && alive[a.mate] && a.mate !in busy) {
                val b = p.arrows[a.mate].cells
                val bx = cx(p, b[(b.size - 1) / 2]); val by = cy(p, b[(b.size - 1) / 2])
                line.color = theme.ink; line.strokeWidth = cs * .08f
                line.pathEffect = DashPathEffect(floatArrayOf(cs * .05f, cs * .22f), 0f)
                c.drawLine(x, y, bx, by, line)
                line.pathEffect = null
                badge(c, x, y); badge(c, bx, by)
                fill.color = theme.ink
                c.drawCircle(x, y, cs * .15f, fill); c.drawCircle(bx, by, cs * .15f, fill)
            }
            if (a.lock >= 0 && alive[a.lock]) {
                badge(c, x, y)
                fill.color = theme.ink
                c.drawRoundRect(x - cs * .19f, y - cs * .05f, x + cs * .19f, y + cs * .23f, cs * .05f, cs * .05f, fill)
                line.color = theme.ink; line.strokeWidth = cs * .07f
                c.drawArc(x - cs * .11f, y - cs * .24f, x + cs * .11f, y + cs * .08f, 180f, 180f, false, line)
            } else if (p.arrows.any { it.lock == i }) {
                badge(c, x, y)
                line.color = theme.dyes[3]; line.strokeWidth = cs * .08f
                c.drawCircle(x - cs * .12f, y, cs * .1f, line)
                c.drawLine(x - cs * .02f, y, x + cs * .24f, y, line)
                c.drawLine(x + cs * .21f, y, x + cs * .21f, y + cs * .11f, line)
            }
        }
    }

    private fun badge(c: Canvas, x: Float, y: Float) {
        fill.color = theme.card
        c.drawCircle(x, y, cs * .4f, fill)
        line.color = theme.ink; line.strokeWidth = cs * .05f
        c.drawCircle(x, y, cs * .4f, line)
    }

    private fun halo(c: Canvas, i: Int, alpha: Int, width: Float) {
        line.color = theme.ink
        line.alpha = alpha
        line.strokeWidth = cs * width
        c.drawPath(paths[i], line)
    }

    override fun onDraw(c: Canvas) {
        val p = puzzle ?: return
        if (paths.size != p.arrows.size) return
        val now = SystemClock.uptimeMillis()
        c.save()
        c.translate(panX, panY)
        c.scale(zoom, zoom)

        // Finished pulls are dropped before drawing so their stitches are complete this frame.
        val offsets = FloatArray(moves.size)
        var k = 0
        while (k < moves.size) {
            val m = moves[k]
            val t = (now - m.start) / 1000f
            if (m.kind == Kind.LEAVE) {
                offsets[k] = 8f * t + 60f * t * t
                if (offsets[k] >= m.reach) { moves.removeAt(k); continue }
            } else if (m.kind == Kind.ERASE) {
                if (t >= m.reach) { moves.removeAt(k); continue }
                offsets[k] = t / m.reach
            } else {
                if (t >= BUMP) { moves.removeAt(k); continue }
                offsets[k] = m.reach * sin(PI.toFloat() * t / BUMP)
            }
            k++
        }

        drawTiles(c, p)
        drawStitches(c, p, now, offsets)

        val busy = HashSet<Int>()
        moves.forEach { busy.add(it.arrow) }
        if (guides) for (i in p.arrows.indices) if (alive[i] && i !in busy) drawExit(c, i, colour(p, i), 120)

        if (pressed >= 0 && alive[pressed]) {
            halo(c, pressed, 46, .92f)
        }
        if (hinted >= 0 && alive[hinted]) {
            val beat = .5f + .5f * sin(now / 170.0).toFloat()
            halo(c, hinted, (34 + 60 * beat).toInt(), .74f + .3f * beat)
        }
        for (i in p.arrows.indices)
            if (alive[i] && i !in busy) drawArrow(c, p, i, 0f, if (erasing && i == pressed) theme.alert else colour(p, i), if (i == pressed) 1.18f else 1f)
        if (guides && pressed >= 0 && alive[pressed]) drawExit(c, pressed, colour(p, pressed), 255)
        // On a two-way arrow, ring the end that matters.
        if (pressed >= 0 && alive[pressed] && p.arrows[pressed].twoWay && !erasing) ringEnd(c, p, pressed, pressedEnd)
        if (hinted >= 0 && alive[hinted] && p.arrows[hinted].twoWay) ringEnd(c, p, hinted, hintEnd)
        drawBadges(c, p, busy)
        for (j in moves.indices) {
            val m = moves[j]
            when (m.kind) {
                Kind.BUMP -> {
                    if (m.blocker >= 0 && alive[m.blocker] && m.blocker !in busy) { halo(c, m.blocker, 80, .8f); drawArrow(c, p, m.blocker, 0f, colour(p, m.blocker)) }
                    drawArrow(c, p, m.arrow, offsets[j], theme.alert, 1.15f, m.end)
                }
                Kind.LEAVE -> drawArrow(c, p, m.arrow, offsets[j], colour(p, m.arrow), 1f, m.end)
                Kind.ERASE -> drawArrow(c, p, m.arrow, 0f, colour(p, m.arrow), 1f - offsets[j])
            }
        }
        c.restore()

        if (clearedAt == 0L && moves.isEmpty() && alive.none { it }) {
            clearedAt = now
            postDelayed({ if (clearedAt != 0L) onCleared() }, if (demo != null) 1300 else 750)
        }
        if (moves.isNotEmpty() || (hinted >= 0 && alive[hinted]) || (clearedAt != 0L && now - clearedAt < 900)) postInvalidateOnAnimation()
    }

    /** Each pulled arrow leaves a row of cross-stitches in its own colour, so a cleared board is a finished picture. */
    private fun drawStitches(c: Canvas, p: Puzzle, now: Long, offsets: FloatArray) {
        val r = cs * .17f
        stitch.strokeWidth = cs * .085f
        fun mark(cell: Int, color: Int, alpha: Int, grow: Float) {
            val x = ox + (cell % p.w + .5f) * cs; val y = oy + (cell / p.w + .5f) * cs
            stitch.color = color; stitch.alpha = alpha
            val q = r * grow
            c.drawLine(x - q, y - q, x + q, y + q, stitch)
            c.drawLine(x - q, y + q, x + q, y - q, stitch)
        }
        for (cell in p.owner.indices) {
            val o = p.owner[cell]
            if (o < 0 || alive[o]) continue
            val j = moves.indexOfFirst { it.arrow == o }
            if (j >= 0) {
                val m = moves[j]
                if (m.kind == Kind.LEAVE && offsets[j] < (tracks[o][m.end] ?: continue).cells.indexOf(cell) + .4f) continue
            }
            var glow = 0f
            if (clearedAt != 0L) {
                val dist = hypot(cell % p.w - p.w / 2f, cell / p.w - p.h / 2f) / max(p.w, p.h)
                glow = ((now - clearedAt) / 1000f * 2.2f - dist).coerceIn(0f, 1f)
            }
            mark(cell, theme.dyes[p.arrows[o].dir], (105 + 150 * glow).toInt(), 1f + .55f * glow)
        }
    }

    /** The whole way out, bends and rings included. */
    private fun drawExit(c: Canvas, i: Int, color: Int, alpha: Int) {
        line.color = color
        line.alpha = alpha
        line.strokeWidth = cs * .07f
        c.drawPath(exits[i], line)
    }

    private fun ringEnd(c: Canvas, p: Puzzle, i: Int, end: Int) {
        val cells = p.arrows[i].cells
        val cell = if (end == 0) cells.last() else cells[0]
        line.color = theme.accent; line.strokeWidth = cs * .1f
        c.drawCircle(cx(p, cell), cy(p, cell), cs * .62f, line)
    }

    // Touch. The arrow under the finger lights up on contact and only moves on release, so a slip can be
    // cancelled by sliding away. Empty space never costs a heart.

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var multi = false

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val z = (zoom * d.scaleFactor).coerceIn(1f, max(3f, 42 * dp / cs))
            val f = z / zoom
            panX = d.focusX - (d.focusX - panX) * f
            panY = d.focusY - (d.focusY - panY) * f
            zoom = z
            clampPan(); invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    fun arrowAt(sx: Float, sy: Float): Int {
        val p = puzzle ?: return -1
        val gx = ((sx - panX) / zoom - ox) / cs - .5f
        val gy = ((sy - panY) / zoom - oy) / cs - .5f
        var best = -1; var bd = Float.MAX_VALUE
        var bestAt = 0; var secondAt = 0
        var second = -1; var sd = Float.MAX_VALUE
        for (i in p.arrows.indices) {
            if (!alive[i] || moves.any { it.arrow == i }) continue
            val cells = p.arrows[i].cells
            var d = Float.MAX_VALUE; var at = 0
            for (k in 0 until cells.size - 1) {
                val x0 = min(cells[k] % p.w, cells[k + 1] % p.w).toFloat(); val x1 = max(cells[k] % p.w, cells[k + 1] % p.w).toFloat()
                val y0 = min(cells[k] / p.w, cells[k + 1] / p.w).toFloat(); val y1 = max(cells[k] / p.w, cells[k + 1] / p.w).toFloat()
                val e = hypot(gx - gx.coerceIn(x0, x1), gy - gy.coerceIn(y0, y1))
                if (e < d) { d = e; at = k }
            }
            if (d < bd) { second = best; sd = bd; secondAt = bestAt; best = i; bd = d; bestAt = at } else if (d < sd) { second = i; sd = d; secondAt = at }
        }
        if (bd > max(.7f, 14 * dp / (cs * zoom))) return -1
        // Finger landed between two arrows: give the player the one that can actually leave.
        if (!erasing && second >= 0 && sd - bd < .16f && p.wayOut(best, alive) < 0 && p.wayOut(second, alive) >= 0) { best = second; bestAt = secondAt }
        pressedEnd = if (p.arrows[best].twoWay && bestAt < (p.arrows[best].cells.size - 1) / 2f) 1 else 0
        return best
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive || puzzle == null) return false
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                dragging = false; multi = false
                pressed = arrowAt(e.x, e.y)
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> { multi = true; pressed = -1; invalidate() }
            MotionEvent.ACTION_POINTER_UP -> {
                val keep = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(keep); lastY = e.getY(keep)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !multi && hypot(e.x - downX, e.y - downY) > slop * 1.5f) {
                    dragging = true; pressed = -1; lastX = e.x; lastY = e.y; invalidate()
                }
                if ((dragging || multi) && e.pointerCount == 1 && zoomed) {
                    panX += e.x - lastX; panY += e.y - lastY
                    clampPan(); invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val i = pressed
                pressed = -1
                if (i >= 0 && !dragging && !multi) { performClick(); if (erasing) erase(i) else tap(i, pressedEnd) }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    fun tap(i: Int, end: Int = 0) {
        val p = puzzle ?: return
        if (!alive[i]) return
        val now = SystemClock.uptimeMillis()
        val b = p.blocker(i, alive, end)
        val mate = p.arrows[i].mate.takeIf { it >= 0 && alive[it] }
        if (b < 0) {
            for ((k, e) in listOfNotNull(i to end, mate?.let { it to 0 })) {
                alive[k] = false
                if (hinted == k) hinted = -1
                val t = tracks[k][e]!!
                // Far enough for the whole body to clear the board and the space around it.
                if (ValueAnimator.areAnimatorsEnabled()) moves.add(Move(k, e, now, Kind.LEAVE, -1, t.cells.size + max(ox, oy) / cs + 2))
            }
            onPulled(i)
        } else {
            for ((k, e) in listOfNotNull(i to end, mate?.let { it to 0 }))
                moves.add(Move(k, e, now, Kind.BUMP, b, p.freeAhead(k, alive, e) + .3f))
            onBlocked(i)
        }
        invalidate()
    }

    private fun erase(i: Int) {
        if (!alive[i]) return
        alive[i] = false
        if (hinted == i) hinted = -1
        moves.add(Move(i, 0, SystemClock.uptimeMillis(), Kind.ERASE, -1, .22f))
        erasing = false
        onErased(i)
    }

    // Self-playing board on the home screen

    private val demoStep = object : Runnable {
        override fun run() {
            postDelayed(this, 620)
            val p = puzzle ?: return
            val free = p.arrows.indices.filter { alive[it] && p.blocker(it, alive) < 0 }
            if (free.isNotEmpty()) tap(free[(SystemClock.uptimeMillis() / 7 % free.size).toInt()])
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val next = demo ?: return
        interactive = false
        fun load() = next { p -> setPuzzle(p, BooleanArray(p.arrows.size) { true }) }
        onCleared = { load() }
        load()
        postDelayed(demoStep, 900)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(demoStep)
        clearedAt = 0L
        super.onDetachedFromWindow()
    }

    private companion object { const val BUMP = .34f }
}
