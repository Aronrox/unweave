package com.aronrox.unweave

import org.junit.Assert.*
import org.junit.Test

class PuzzleTest {
    private fun check(name: String, s: Spec): String {
        val t = System.nanoTime()
        val p = Levels.build(s)
        val ms = (System.nanoTime() - t) / 1_000_000
        val alive = BooleanArray(p.arrows.size) { true }
        val free = p.arrows.indices.count { p.wayOut(it, alive) >= 0 }
        val seen = HashSet<Int>()
        for (a in p.arrows) {
            assertTrue(a.cells.size >= 2)
            a.cells.forEach { assertTrue("$name overlap", seen.add(it)); assertTrue(p.mask[it]); assertTrue(p.field.turn[it] < 0 && p.field.portal[it] < 0) }
            assertTrue("$name crosses itself", p.route(p.arrows.indexOf(a), 0).cells.none { it in a.cells })
            a.cells.toList().zipWithNext { x, y -> assertEquals(1, kotlin.math.abs(x % p.w - y % p.w) + kotlin.math.abs(x / p.w - y / p.w)) }
            val n = a.cells.size
            assertEquals("$name head direction", a.cells[n - 1], a.cells[n - 2] + DX[a.dir] + DY[a.dir] * p.w)
        }
        // Any legal order must work, so clear with random free arrows, never the hint's favourite.
        val r = Rng(s.seed xor 99)
        while (alive.any { it }) {
            val f = p.arrows.indices.filter { alive[it] && p.wayOut(it, alive) >= 0 }
            assertTrue("$name stuck", f.isNotEmpty())
            val h = p.hint(alive)
            assertTrue("$name bad hint", alive[h] && p.wayOut(h, alive) >= 0)
            val go = f[r.int(f.size)]
            alive[go] = false
            p.arrows[go].mate.let { if (it >= 0) { assertTrue("$name mate", alive[it]); alive[it] = false } }
        }
        val fill = 100 * seen.size / p.mask.count { it }
        assertTrue("$name fill $fill", fill >= 75)
        for (t in s.twists) assertTrue("$name lacks $t", p.uses(t))
        val sizes = p.arrows.map { it.cells.size }.sorted()
        val used = p.arrows.indices.count { i -> p.route(i, 0).cells.any { p.field.turn[it] >= 0 || p.field.portal[it] >= 0 } }
        return "$name ${p.w}x${p.h} arrows=${p.arrows.size} free=$free fill=$fill% len=${"%.1f".format(sizes.average())}/${sizes[sizes.size / 2]}/${sizes.last()} ${s.tag} ${s.twists} viaTiles=$used ${ms}ms"
    }
    @Test fun levelsAreSolvable() { for (n in 1..600) check("L$n", Levels.spec(n)).let { if (n < 13 || n in listOf(18, 20, 26, 28, 30, 36, 40, 46, 60, 73) || n % 100 == 0) println(it) } }
    @Test fun dailiesAreSolvable() { for (d in 20600L..21000L) check("D$d", Levels.daily(d)).let { if (d % 50 == 0L) println(it) } }
    @Test fun sameLevelEveryTime() = assertEquals(Levels.build(Levels.spec(37)).arrows.map { it.cells.toList() }, Levels.build(Levels.spec(37)).arrows.map { it.cells.toList() })
}
