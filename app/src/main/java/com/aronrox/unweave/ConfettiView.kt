package com.aronrox.unweave

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Thread ends, cross-stitches and fabric squares thrown from both sides. Touches pass straight through. */
class ConfettiView(context: Context, theme: Theme, seed: Long, private val onEnd: () -> Unit) : View(context) {
    private class Bit(val left: Boolean, val vx: Float, val vy: Float, val fall: Float, val delay: Float,
                      val size: Float, val spin: Float, val turn: Float, val sway: Float, val kind: Int, val colour: Int)

    private val dp = resources.displayMetrics.density
    private val start = SystemClock.uptimeMillis()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val curl = Path()
    private val bits: List<Bit>
    private var ended = false

    init {
        val r = Rng(seed)
        fun f(a: Float, b: Float) = a + (b - a) * r.int(1000) / 1000f
        bits = List(150) {
            val angle = f(38f, 86f) * PI.toFloat() / 180
            val speed = f(.7f, 2.9f)
            Bit(it % 2 == 0, cos(angle) * speed, -sin(angle) * speed * 1.25f, f(.16f, .34f), f(0f, .28f),
                f(4.5f, 8f) * dp, f(-420f, 420f), f(3f, 9f), f(6f, 18f) * dp, r.int(3), theme.dyes[r.int(4)])
        }
    }

    override fun onDraw(c: Canvas) {
        val now = (SystemClock.uptimeMillis() - start) / 1000f
        if (now > LIFE) { if (!ended) { ended = true; post { onEnd() } }; return }
        // Speeds are in shares of the view, so the burst fills any screen the same way.
        for (b in bits) {
            val t = now - b.delay
            if (t < 0) continue
            val glide = (1 - exp(-DRAG * t)) / DRAG
            val x = (if (b.left) 0f else width.toFloat()) + (if (b.left) 1 else -1) * b.vx * glide * width + sin(t * 3 + b.turn) * b.sway * min(1f, t)
            val y = height * (.62f + (b.vy - b.fall) * glide + b.fall * t)
            if (y > height + b.size * 2) continue
            p.color = b.colour
            p.alpha = (255 * ((LIFE - now) / .7f).coerceIn(0f, 1f)).toInt()
            c.save()
            c.translate(x, y)
            c.rotate(b.spin * t)
            c.scale(1f, cos(t * b.turn))
            val s = b.size
            when (b.kind) {
                0 -> { p.style = Paint.Style.FILL; c.drawRoundRect(-s * .6f, -s * .6f, s * .6f, s * .6f, s * .15f, s * .15f, p) }
                1 -> { p.style = Paint.Style.STROKE; p.strokeWidth = s * .36f; c.drawLine(-s * .5f, -s * .5f, s * .5f, s * .5f, p); c.drawLine(-s * .5f, s * .5f, s * .5f, -s * .5f, p) }
                else -> {
                    p.style = Paint.Style.STROKE; p.strokeWidth = s * .36f
                    curl.rewind()
                    curl.moveTo(-s * 1.3f, 0f); curl.quadTo(-s * .65f, -s, 0f, 0f); curl.quadTo(s * .65f, s, s * 1.3f, 0f)
                    c.drawPath(curl, p)
                }
            }
            c.restore()
        }
        postInvalidateOnAnimation()
    }

    private companion object { const val LIFE = 3.6f; const val DRAG = 2.6f }
}
