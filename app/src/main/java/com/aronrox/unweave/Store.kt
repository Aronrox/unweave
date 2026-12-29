package com.aronrox.unweave

import android.content.Context
import java.time.LocalDate
import java.time.YearMonth

/** Everything the game remembers. It stays on the phone. */
class Store(c: Context) {
    private val p = c.getSharedPreferences("unweave", Context.MODE_PRIVATE)

    var level: Int get() = p.getInt("level", 1); set(v) = p.edit().putInt("level", v).apply()
    fun on(key: String, default: Boolean = true) = p.getBoolean(key, default)
    fun set(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()
    /** The player's name, or empty. */
    var name: String get() = p.getString("name", "") ?: ""; set(v) = p.edit().putString("name", v).apply()
    /** 0 follows the phone, 1 light, 2 dark, 3 pure black. */
    var look: Int get() = p.getInt("look", 0); set(v) = p.edit().putInt("look", v).apply()

    fun stat(k: String) = p.getLong("s_$k", 0)
    fun add(k: String, n: Long = 1) = p.edit().putLong("s_$k", stat(k) + n).apply()

    /** Unfinished board: which arrows are left, and hearts. */
    class Saved(val alive: BooleanArray, val hearts: Int, val refilled: Boolean)
    fun save(id: String, alive: BooleanArray, hearts: Int, refilled: Boolean) =
        p.edit().putString("g2_$id", "$hearts${if (refilled) "r" else ""}:" + String(CharArray(alive.size) { if (alive[it]) '1' else '0' })).apply()
    fun load(id: String, size: Int): Saved? {
        val s = p.getString("g2_$id", null) ?: return null
        val bits = s.substringAfter(':')
        if (bits.length != size) return null
        return Saved(BooleanArray(size) { bits[it] == '1' }, s.substringBefore(':').removeSuffix("r").toIntOrNull() ?: 3, s.substringBefore(':').endsWith("r"))
    }
    fun started(id: String) = p.contains("g2_$id")
    fun clear(id: String) = p.edit().remove("g2_$id").apply()

    fun dayDone(d: LocalDate) = p.getBoolean("d_${d.toEpochDay()}", false)
    fun finishDay(d: LocalDate) { if (!dayDone(d)) { p.edit().putBoolean("d_${d.toEpochDay()}", true).apply(); add("daily") } }
    fun daysDone(m: YearMonth) = (1..m.lengthOfMonth()).count { dayDone(m.atDay(it)) }

    /** The calendar opens five months before the first launch, so there is a back catalogue to play. */
    val firstMonth: YearMonth get() {
        val s = p.getString("first", null) ?: YearMonth.now().toString().also { p.edit().putString("first", it).apply() }
        return YearMonth.parse(s).minusMonths(5)
    }
    fun months(): List<YearMonth> = generateSequence(YearMonth.now()) { it.minusMonths(1) }.takeWhile { it >= firstMonth }.toList()

    fun visit() {
        val today = LocalDate.now().toEpochDay()
        if (p.getLong("visit", -1) != today) { p.edit().putLong("visit", today).apply(); add("visits") }
    }
}

class Goal(val name: String, val what: String, val target: Long, val now: Long) { val done get() = now >= target }

object Goals {
    fun all(s: Store): List<Goal> {
        val levels = s.level - 1L
        val min = s.stat("seconds") / 60
        val months = s.months().count { s.daysDone(it) == it.lengthOfMonth() }.toLong()
        fun many(v: Long, unit: String, vararg g: Pair<Long, String>) = g.map { Goal(it.second, unit.replace("#", "%,d".format(it.first)), it.first, v) }
        return many(levels, "Clear # levels", 5L to "Loose end", 25L to "Getting the thread", 50L to "Half a bolt", 100L to "Full bolt", 250L to "Weaver", 500L to "Master weaver") +
            many(s.stat("clean"), "Clear # boards without losing a heart", 5L to "Steady hand", 25L to "No dropped stitches", 100L to "Flawless cloth") +
            many(s.stat("arrows"), "Send off # arrows", 100L to "First hundred", 1000L to "Thousand threads", 10000L to "Bare loom") +
            many(s.stat("daily"), "Finish # daily puzzles", 1L to "Day one", 10L to "Ten days in", 50L to "Fifty days in") +
            many(months, "Complete # monthly samplers", 1L to "First sampler", 6L to "Half-year quilt") +
            many(s.stat("visits"), "Play on # different days", 3L to "Back again", 7L to "A week of it", 30L to "Regular", 365L to "Year-round") +
            many(min, "Play for # minutes", 15L to "Quarter hour", 60L to "Hour at the loom", 240L to "Long afternoon", 600L to "Ten-hour cloth")
    }
}
