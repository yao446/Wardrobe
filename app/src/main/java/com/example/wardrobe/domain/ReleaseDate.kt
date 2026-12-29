package com.example.wardrobe.domain

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 上市时间可只知道年份或季节；存储、展示均保留原精度。 */
object ReleaseDate {
    // 沿用旧属性键，已有收藏和草稿无需迁移。
    const val ATTRIBUTE_KEY = "上架日期"
    val seasons = listOf("春季", "夏季", "秋季", "冬季")

    data class Parsed(val year: Int, val season: String? = null, val date: PlanDate? = null)

    private val coarsePattern = Regex("([0-9]{4})年?(?:\\s*(春季|夏季|秋季|冬季))?")

    fun parse(raw: String): Parsed? {
        val value = raw.trim()
        coarsePattern.matchEntire(value)?.let { match ->
            val year = match.groupValues[1].toInt()
            if (year !in 1..9999) return null
            return Parsed(year, match.groupValues[2].takeIf { it.isNotEmpty() })
        }
        val date = TailPlanCalculator.parseDate(value) ?: return null
        return Parsed(date.month.year, date = date)
    }

    fun label(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return "未填写"
        val parsed = parse(value) ?: return value
        val date = parsed.date ?: return "${parsed.year}年" + parsed.season.orEmpty()
        if (date.day == null) return date.month.format(DateTimeFormatter.ofPattern("uuuu年M月", Locale.CHINA))
        return date.day.format(DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.CHINA)) +
            (date.time?.format(DateTimeFormatter.ofPattern(" HH:mm", Locale.CHINA)) ?: "")
    }

    fun sortMoment(raw: String): LocalDateTime? {
        val parsed = parse(raw) ?: return null
        parsed.date?.let { date ->
            return (date.day ?: date.month.atDay(1)).atTime(date.time ?: LocalTime.MIDNIGHT)
        }
        // 仅作为本 App 的排序锚点：年初，春/夏/秋/冬的 3/6/9/12 月初。
        // 不把锚点当成真实上市日期显示或写回收藏。
        val month = parsed.season?.let { (seasons.indexOf(it) + 1) * 3 } ?: 1
        return LocalDateTime.of(parsed.year, month, 1, 0, 0)
    }
}
