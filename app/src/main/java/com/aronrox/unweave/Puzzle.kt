package com.aronrox.unweave

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** SplitMix64. Own generator so a level number gives the same board on every device and app version. */
class Rng(seed: Long) {
    private var s = seed
    fun next(): Long {
        s += -0x61c8864680b583ebL
        var z = s
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }
    fun int(n: Int): Int = ((next() ushr 1) % n).toInt()
    fun shuffle(a: IntArray) {
        for (i in a.size - 1 downTo 1) { val j = int(i + 1); val t = a[i]; a[i] = a[j]; a[j] = t }
    }
}

/** Directions: 0 up, 1 right, 2 down, 3 left. */
val DX = intArrayOf(0, 1, 0, -1)
val DY = intArrayOf(-1, 0, 1, 0)

/**
 * [cells] run from tail to head; the arrow leaves in direction [dir]. A two-way arrow can also leave tail first.
 * [lock] is the arrow holding its key and [mate] the arrow it is tied to, or -1.
 */
class Arrow(val cells: IntArray, val dir: Int, var twoWay: Boolean = false, var lock: Int = -1, var mate: Int = -1)

/** Growable list of plain ints. Level building makes millions of small lookups, and boxed ones dominated its cost. */
class Ints(cap: Int = 8) {
    var a = IntArray(cap)
    var size = 0
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    fun last() = a[size - 1]
    fun clear() { size = 0 }
    fun remove(v: Int) { for (i in 0 until size) if (a[i] == v) { a.copyInto(a, i, i + 1, size); size--; return } }
    inline fun any(f: (Int) -> Boolean): Boolean { for (i in 0 until size) if (f(a[i])) return true; return false }
    inline fun forEach(f: (Int) -> Unit) { for (i in 0 until size) f(a[i]) }
}

/** Fixed pieces. [turn] holds a direction or -1; [portal] holds the partner cell or -1. Arrows never start on either. */
class Field(val w: Int, val h: Int, val mask: BooleanArray) {
    val turn = IntArray(w * h) { -1 }
    val portal = IntArray(w * h) { -1 }

    fun step(c: Int, d: Int): Int {
        val x = c % w + DX[d]
        val y = c / w + DY[d]
        return if (x in 0 until w && y in 0 until h) y * w + x else -1
    }

    class Route(val cells: IntArray, val lastDir: Int)

    private val seen = IntArray(w * h)
    private var mark = 0
    private val buf = IntArray(w * h)

    /** Cells crossed on the way off the board from [from], or null if the way crosses itself. */
    fun route(from: Int, dir: Int): Route? {
        mark++
        var n = 0
        var d = dir
        var c = step(from, d)
        while (c >= 0) {
            if (seen[c] == mark) return null
            seen[c] = mark; buf[n++] = c
            if (turn[c] >= 0) d = turn[c]
            if (portal[c] >= 0) { c = portal[c]; if (seen[c] == mark) return null; seen[c] = mark; buf[n++] = c }
            c = step(c, d)
        }
        return Route(buf.copyOf(n), d)
    }
}

class Puzzle(val field: Field, val arrows: List<Arrow>) {
    val w = field.w
    val h = field.h
    val mask = field.mask
    /** Arrow index per cell, -1 when the cell was never covered. */
    val owner = IntArray(w * h) { -1 }

    init { arrows.forEachIndexed { i, a -> a.cells.forEach { owner[it] = i } } }

    /** The way out, by end: 0 leaves head first, 1 tail first. */
    private val routes = Array(2) { end -> Array(arrows.size) { i -> val a = arrows[i]
        if (end == 0) field.route(a.cells.last(), a.dir) else if (a.twoWay) field.route(a.cells[0], tailDir(a)) else null } }

    fun uses(t: Twist) = when (t) {
        Twist.TWO_WAY -> arrows.any { it.twoWay }
        Twist.LOCK -> arrows.any { it.lock >= 0 }
        Twist.PAIR -> arrows.any { it.mate >= 0 }
        Twist.TURN -> arrows.indices.any { i -> route(i, 0).cells.any { field.turn[it] >= 0 } }
        Twist.PORTAL -> arrows.indices.any { i -> route(i, 0).cells.any { field.portal[it] >= 0 } }
    }

    fun tailDir(a: Arrow) = (0..3).first { field.step(a.cells[1], it) == a.cells[0] }
    fun route(i: Int, end: Int): Field.Route = routes[end][i]!!

    /** What stops arrow [i] on its own: its key, then the first arrow in the way. */
    private fun stop(i: Int, end: Int, alive: BooleanArray): Int {
        val l = arrows[i].lock
        if (l >= 0 && alive[l]) return l
        for (c in route(i, end).cells) { val o = owner[c]; if (o >= 0 && alive[o]) return o }
        return -1
    }

    /** Index of an arrow that has to leave first, or -1 when [i] can go. Tied arrows only go together. */
    fun blocker(i: Int, alive: BooleanArray, end: Int = 0): Int {
        val b = stop(i, end, alive)
        val m = arrows[i].mate
        return if (b < 0 && m >= 0 && alive[m]) stop(m, 0, alive) else b
    }

    /** The end [i] can leave by, or -1. */
    fun wayOut(i: Int, alive: BooleanArray): Int =
        if (blocker(i, alive, 0) < 0) 0 else if (arrows[i].twoWay && blocker(i, alive, 1) < 0) 1 else -1

    /** Free cells between the end and whatever stops it. A locked arrow does not budge. */
    fun freeAhead(i: Int, alive: BooleanArray, end: Int = 0): Int {
        val l = arrows[i].lock
        if (l >= 0 && alive[l]) return 0
        val n = route(i, end).cells.indexOfFirst { val o = owner[it]; o >= 0 && alive[o] }
        return if (n < 0) 0 else n
    }

    /** A removable arrow, preferring the one whose exit frees the most others. -1 only on an empty board. */
    fun hint(alive: BooleanArray): Int {
        val frees = IntArray(arrows.size)
        for (i in arrows.indices) if (alive[i]) { val b = blocker(i, alive); if (b >= 0) frees[b]++ }
        var best = -1
        for (i in arrows.indices)
            if (alive[i] && (best < 0 || frees[i] > frees[best]) && wayOut(i, alive) >= 0) best = i
        return best
    }
}

/** Special pieces, in the order the game introduces them. */
enum class Twist(val from: Int, val tip: String) {
    TWO_WAY(12, "Two-way arrows have a head at each end. Tap the end you want to go first."),
    TURN(18, "Turn tiles bend an arrow's path the way they point."),
    LOCK(26, "The arrow with the key has to leave before the locked ones can move."),
    PORTAL(36, "An arrow that enters one ring comes out of its twin, still heading the same way."),
    PAIR(46, "Tied arrows leave together, so both need a clear path.")
}

class Spec(val w: Int, val h: Int, val maxLen: Int, val shape: Int, val tag: String, val seed: Long, val tries: Int, val twists: Set<Twist> = emptySet())

object Levels {
    fun spec(n: Int): Spec {
        val tier = when {
            n >= 40 && n % 20 == 0 -> 3
            n >= 20 && n % 10 == 0 -> 2
            n >= 5 && n % 5 == 0 -> 1
            else -> 0
        }
        val picture = n >= 8 && n % 5 == 3
        val grow = sqrt((n - 1).toDouble())
        var w = min(18, 5 + (grow * 1.5).toInt()) + intArrayOf(0, 2, 6, 11)[tier]
        w = min(w, intArrayOf(18, 21, 25, 30)[tier])
        if (picture) w = maxOf(13, min(20, w + 2))
        val h = if (picture) w else w + 1 + w / 4
        val len = min(40, 4 + n * 3 / 4 + tier * 4)
        val r = Rng(n * 6151L)
        val known = Twist.entries.filter { it.from <= n }
        val twists = Twist.entries.firstOrNull { it.from == n }?.let { setOf(it) }
            ?: if (known.isEmpty() || (tier == 0 && r.int(100) < 45)) emptySet()
            else (0..min(tier, 2)).map { known[r.int(known.size)] }.toSet()
        return Spec(w, h, len, if (picture) 1 + (n / 5) % Shapes.COUNT else 0,
            if (picture) "Picture" else arrayOf("Normal", "Hard", "Expert", "Master")[tier], 7919L * n + 31, if (n < 4) 1 else if (w > 22) 2 else 4, twists)
    }

    fun daily(epochDay: Long): Spec {
        val dow = Math.floorMod(epochDay + 3, 7L).toInt() // 0 = Monday
        val w = 14 + dow
        val twist = if (dow % 2 == 1) setOf(Twist.entries[Rng(epochDay).int(Twist.entries.size)]) else emptySet()
        return Spec(w, w, 14 + 3 * dow, 1 + Math.floorMod(epochDay * 7, Shapes.COUNT.toLong()).toInt(), "Daily", 104729L * epochDay + 5, 4, twist)
    }

    /** Builds several boards and keeps the one with the fewest arrows free at the start. */
    fun build(s: Spec): Puzzle {
        var best: Puzzle? = null
        var bestScore = Double.MAX_VALUE
        var t = 0
        // Keeps going past the usual number of tries until every special piece is there and in use.
        while (t < s.tries || (bestScore >= 10 && t < 80)) {
            val p = Generator(s, Rng(s.seed + t * 1_000_003L)).run()
            val all = BooleanArray(p.arrows.size) { true }
            val free = p.arrows.indices.count { p.wayOut(it, all) >= 0 }.toDouble() / p.arrows.size
            val gaps = p.mask.indices.count { p.mask[it] && p.owner[it] < 0 }.toDouble() / p.mask.count { it }
            val score = free + 2 * gaps + 10 * s.twists.count { !p.uses(it) }
            t++
            if (score < bestScore) { bestScore = score; best = p }
        }
        return best!!
    }
}

object Shapes {
    const val COUNT = 12
    fun mask(shape: Int, w: Int, h: Int) = BooleanArray(w * h) {
        inside(shape, ((it % w) + .5) / w * 2 - 1, ((it / w) + .5) / h * 2 - 1)
    }

    private fun inside(s: Int, x: Double, y: Double): Boolean = when (s) {
        1 -> hypot(x, y) <= 1.0
        2 -> abs(x) + abs(y) <= 1.08
        3 -> { // heart
            val u = x * 1.2; val v = -y * 1.15 + .12
            val q = u * u + v * v - 1
            q * q * q - u * u * v * v * v <= 0.0
        }
        4 -> abs(x) <= .38 || abs(y) <= .38
        5 -> hypot(x, y) <= 1.02 && hypot(x, y) >= .36
        6 -> abs(x) <= .24 + .76 * abs(y) // hourglass
        7 -> if (y < -.1) abs(x) <= (y + 1.0) * 1.12 else abs(x) <= .74 // house
        8 -> hypot((x + .22) / .78, y / .62) <= 1.0 || (x > .4 && abs(y) <= (x - .3) * 1.15) // fish
        9 -> abs(x) <= 1 - .5 * abs(y) * 1.0 && abs(y) <= .92 // hexagon
        10 -> { // five-pointed star
            val a = Math.atan2(x, -(y - .08))
            val k = 2 * PI / 5
            val t = abs(((a % k) + k * 1.5) % k - k / 2) / (k / 2) // 1 between points, 0 on a point
            hypot(x, y - .08) <= 1.08 - .58 * t
        }
        11 -> hypot(x, y) <= 1.0 && hypot(x - .5, y + .12) >= .72 // crescent
        12 -> if (y > .62) abs(x) <= .2 else abs(x) <= .2 + .8 * (((y + 1) * 1.85) % 1.0) * (.55 + .28 * (y + 1)) // fir tree
        else -> true
    }
}

/**
 * Lays arrows one at a time and refuses any that would create a loop of arrows waiting on each other.
 * Locks and ties are added under the same rule. With no loops, some arrow can always leave, and an arrow
 * leaving never blocks another, so every board can be cleared in any order of legal moves.
 */
private class Generator(val s: Spec, val r: Rng) {
    val w = s.w
    val h = s.h
    val field = Field(w, h, Shapes.mask(s.shape, w, h))
    val owner = IntArray(w * h) { -1 }
    val body = ArrayList<Ints>() // head first
    val dirs = ArrayList<Int>()
    val rays = ArrayList<IntArray>()
    val watchers = Array(w * h) { Ints(4) } // arrows whose way out crosses this cell
    var lockOf = IntArray(0)
    var mateOf = IntArray(0)

    fun run(): Puzzle {
        placeTiles()
        val order = IntArray(w * h) { it }
        val ds = intArrayOf(0, 1, 2, 3)
        for (pass in 0 until 3) {
            r.shuffle(order)
            for (c in order) {
                if (!open(c)) continue
                r.shuffle(ds)
                val want = if (pass > 0) 2 + r.int(4) else when (r.int(10)) {
                    0, 1 -> 2 + r.int(3)
                    in 2..6 -> 3 + r.int(maxOf(2, s.maxLen / 2))
                    else -> s.maxLen / 2 + r.int(maxOf(2, s.maxLen / 2 + 1))
                }
                for (d in ds) if (place(c, d, maxOf(2, want))) break
            }
            extendTails()
        }
        if (s.maxLen >= 9) { repeat(6) { absorbStubs(order, ds) }; compact() }
        lockOf = IntArray(body.size) { -1 }
        mateOf = IntArray(body.size) { -1 }
        if (Twist.PAIR in s.twists) tie(1 + w * h / 350)
        if (Twist.LOCK in s.twists) lock(2 + w * h / 200)
        val arrows = body.indices.map { Arrow(body[it].run { a.copyOf(size) }.reversedArray(), dirs[it], false, lockOf[it], mateOf[it]) }
        if (Twist.TWO_WAY in s.twists) twoWay(arrows, 2 + arrows.size / 10)
        return Puzzle(field, arrows)
    }

    private fun open(c: Int) = c >= 0 && field.mask[c] && owner[c] < 0 && field.turn[c] < 0 && field.portal[c] < 0

    private fun placeTiles() {
        val turns = if (Twist.TURN in s.twists) 2 + w * h / 90 else 0
        val rings = if (Twist.PORTAL in s.twists) (if (w > 18) 2 else 1) else 0
        if (turns + rings == 0) return
        val inner = (0 until w * h).filter { c -> field.mask[c] && (0..3).all { val n = field.step(c, it); n >= 0 && field.mask[n] } }.toIntArray()
        r.shuffle(inner)
        val used = ArrayList<Int>()
        // Spaced out, so no tile sits against another.
        for (c in inner) {
            if (used.size == turns + rings * 2) break
            if (used.all { abs(it % w - c % w) + abs(it / w - c / w) > 2 }) used.add(c)
        }
        val pairs = min(rings, used.size / 2)
        for (k in 0 until pairs) { val a = used[2 * k]; val b = used[2 * k + 1]; field.portal[a] = b; field.portal[b] = a }
        for (k in pairs * 2 until used.size) if (turns > 0) field.turn[used[k]] = r.int(4)
    }

    private fun place(head: Int, d: Int, want: Int, least: Int = 2): Boolean {
        val back = (d + 2) % 4
        val neck = field.step(head, back)
        if (!open(neck)) return false
        val ray = field.route(head, d)?.cells ?: return false
        if (head in ray || neck in ray) return false
        // Cells this arrow may not use: its own body and its own way out.
        taken++
        for (c in ray) mine[c] = -taken
        mine[head] = taken; mine[neck] = taken
        val cells = Ints(want)
        cells.add(head); cells.add(neck)
        var dir = back
        while (cells.size < want) {
            val tip = cells.last()
            var count = 0
            var straight = false
            for (k in 0..3) {
                val n = field.step(tip, k)
                if (open(n) && mine[n] != taken && mine[n] != -taken) { ok[count++] = k; if (k == dir) straight = true }
            }
            if (count == 0) break
            // Mostly hug walls and other arrows, which winds long bodies tightly instead of trapping them.
            dir = if (straight && r.int(100) < 22) dir
                else if (r.int(100) < 70) snuggest(tip, count)
                else ok[r.int(count)]
            val n = field.step(tip, dir)
            cells.add(n); mine[n] = taken
        }
        stack.clear()
        for (c in ray) if (owner[c] >= 0) stack.add(owner[c])
        val reach = reachable()
        // Keep the longest front part that does not close a loop.
        var n = 0
        while (n < cells.size && !watchers[cells.a[n]].any { reach[it] }) n++
        if (n < least) return false
        val id = body.size
        cells.size = n
        body.add(cells)
        dirs.add(d)
        rays.add(ray)
        body[id].forEach { owner[it] = id }
        ray.forEach { watchers[it].add(id) }
        return true
    }

    private val mine = IntArray(w * h)
    private var taken = 0
    private val ok = IntArray(4)
    private val stack = Ints(256)

    /** Of the first [count] directions in [ok], the one whose cell has the fewest open neighbours. */
    private fun snuggest(tip: Int, count: Int): Int {
        if (count == 1) return ok[0]
        var best = 0
        var least = Int.MAX_VALUE
        for (i in 0 until count) {
            val n = field.step(tip, ok[i])
            var score = 0
            for (k in 0..3) { val q = field.step(n, k); if (open(q) && mine[q] != taken) score += 4 }
            score += r.int(4)
            if (score < least) { least = score; best = ok[i] }
        }
        return best
    }

    private fun reachable(from: Int): BooleanArray { stack.clear(); stack.add(from); return reachable() }

    /** Every arrow that has to leave before one on [stack] can, including those. */
    private fun reachable(): BooleanArray {
        val seen = BooleanArray(body.size)
        while (stack.size > 0) {
            val a = stack.a[--stack.size]
            if (seen[a]) continue
            seen[a] = true
            for (c in rays[a]) { val o = owner[c]; if (o >= 0 && !seen[o]) stack.add(o) }
            if (a < lockOf.size && lockOf[a] >= 0) stack.add(lockOf[a])
            if (a < mateOf.size && mateOf[a] >= 0) stack.add(mateOf[a])
        }
        return seen
    }

    private fun extendTails() {
        val cap = s.maxLen + 4
        var changed = true
        while (changed) {
            changed = false
            for (a in body.indices) {
                if (body[a].size == 0 || body[a].size >= cap) continue
                var count = 0
                for (k in 0..3) { val c = field.step(body[a].last(), k); if (open(c) && c !in rays[a]) ok[count++] = c }
                if (count == 0) continue
                val reach = reachable(a)
                var fit = 0
                for (k in 0 until count) if (!watchers[ok[k]].any { reach[it] }) ok[fit++] = ok[k]
                if (fit == 0) continue
                val c = ok[r.int(fit)]
                body[a].add(c); owner[c] = a; changed = true
            }
        }
    }

    /** Lifts short arrows off, lets their neighbours grow into the space, then refills what is left with longer ones. */
    private fun absorbStubs(order: IntArray, ds: IntArray) {
        val stub = min(6, s.maxLen / 3)
        for (a in body.indices) if (body[a].size in 1..stub && r.int(100) < 65) {
            body[a].forEach { owner[it] = -1 }
            rays[a].forEach { watchers[it].remove(a) }
            body[a].clear(); rays[a] = IntArray(0)
        }
        extendTails()
        r.shuffle(order)
        for (least in intArrayOf(stub + 1, 2)) for (c in order) if (open(c)) { r.shuffle(ds); for (d in ds) if (place(c, d, s.maxLen / 2 + r.int(s.maxLen / 2 + 1), least)) break }
        extendTails()
    }

    /** Drops the lifted arrows so indexes run without gaps. */
    private fun compact() {
        val keep = body.indices.filter { body[it].size > 0 }
        val b = keep.map { body[it] }; val d = keep.map { dirs[it] }; val y = keep.map { rays[it] }
        body.clear(); body.addAll(b); dirs.clear(); dirs.addAll(d); rays.clear(); rays.addAll(y)
        watchers.forEach { it.clear() }
        body.forEachIndexed { i, cells -> cells.forEach { owner[it] = i }; rays[i].forEach { watchers[it].add(i) } }
    }

    private fun shuffled() = body.indices.toList().toIntArray().also { r.shuffle(it) }

    /** Ties pairs whose ways out never meet and where neither waits on the other. */
    private fun tie(count: Int) {
        var left = count
        for (a in shuffled()) {
            if (left == 0) return
            if (mateOf[a] >= 0) continue
            val ra = reachable(a)
            val rayA = rays[a].toHashSet()
            val b = shuffled().firstOrNull { it != a && mateOf[it] < 0 && !ra[it] && rays[it].none { c -> c in rayA } && !reachable(it)[a] } ?: continue
            mateOf[a] = b; mateOf[b] = a; left--
        }
    }

    /** Gives one arrow the key to several others, preferring ones that would otherwise be free. */
    private fun lock(count: Int) {
        val key = shuffled().filter { mateOf[it] < 0 }.maxByOrNull { rays[it].count { c -> owner[c] >= 0 } } ?: return
        var left = count
        for (a in shuffled().sortedBy { rays[it].count { c -> owner[c] >= 0 } }) {
            if (left == 0) return
            if (a == key || mateOf[a] >= 0 || reachable(key)[a]) continue
            lockOf[a] = key; left--
        }
    }

    private fun twoWay(arrows: List<Arrow>, count: Int) {
        var left = count
        for (i in shuffled()) {
            if (left == 0) return
            val a = arrows[i]
            if (a.cells.size < 4 || a.lock >= 0 || a.mate >= 0 || arrows.any { it.lock == i }) continue
            val d = (0..3).first { field.step(a.cells[1], it) == a.cells[0] }
            val out = field.route(a.cells[0], d) ?: continue
            if (out.cells.any { owner[it] == i }) continue
            a.twoWay = true; left--
        }
    }
}
