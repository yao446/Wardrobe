package com.example.wardrobe

import com.example.wardrobe.domain.ReleaseDate
import com.example.wardrobe.domain.TailPlanCalculator
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

class ReleaseDateTest {
    @Test fun coarseFormatsPreserveOnlyTheKnownPrecision() {
        listOf("2022", "2022年", " 2022年 ").forEach { raw ->
            val parsed = ReleaseDate.parse(raw)!!
            assertEquals(2022, parsed.year)
            assertNull(parsed.season)
            assertNull(parsed.date)
        }
        listOf("2020秋季", "2020年秋季", "2020 秋季", " 2020年 秋季 ").forEach { raw ->
            val parsed = ReleaseDate.parse(raw)!!
            assertEquals(2020, parsed.year)
            assertEquals("秋季", parsed.season)
            assertNull(parsed.date)
        }
    }

    @Test fun coarseLabelsDoNotInventAMonthOrDay() {
        assertEquals("2022年", ReleaseDate.label("2022"))
        assertEquals("2022年春季", ReleaseDate.label("2022春季"))
        assertEquals("2020年秋季", ReleaseDate.label("2020年 秋季"))
    }

    @Test fun existingCalendarDatesKeepMonthDayAndMinutePrecision() {
        val month = ReleaseDate.parse("2022-03")!!.date!!
        assertEquals(YearMonth.of(2022, 3), month.month)
        assertNull(month.day)
        assertNull(month.time)
        assertEquals("2022年3月", ReleaseDate.label("2022-03"))

        val day = ReleaseDate.parse("2024-02-29")!!.date!!
        assertEquals(LocalDate.of(2024, 2, 29), day.day)
        assertNull(day.time)
        assertEquals("2024年2月29日", ReleaseDate.label("2024-02-29"))

        val minute = ReleaseDate.parse("2024-02-29T09:05")!!.date!!
        assertEquals(LocalDate.of(2024, 2, 29), minute.day)
        assertEquals(LocalTime.of(9, 5), minute.time)
        assertEquals("2024年2月29日 09:05", ReleaseDate.label("2024-02-29 09:05"))
    }

    @Test fun invalidInputsStayReadableAndSortAsUnknown() {
        listOf("0000", "0000年春季", "10000", "202", "-2022", "2022春夏", "2022第五季",
            "2022春季-03", "2022-13", "2023-02-29", "2024-02-29 24:00").forEach { raw ->
            assertNull(raw, ReleaseDate.parse(raw))
            assertNull(raw, ReleaseDate.sortMoment(raw))
            assertEquals(raw, ReleaseDate.label(" $raw "))
        }
    }

    @Test fun supportedYearBoundsAreAcceptedWithoutChangingPrecision() {
        assertEquals(1, ReleaseDate.parse("0001")!!.year)
        assertEquals(9999, ReleaseDate.parse("9999年冬季")!!.year)
        assertEquals(LocalDateTime.of(1, 1, 1, 0, 0), ReleaseDate.sortMoment("0001"))
        assertEquals(LocalDateTime.of(9999, 12, 1, 0, 0), ReleaseDate.sortMoment("9999冬季"))
    }

    @Test fun seasonalSortAnchorsNeverChangeDisplayPrecision() {
        val expectedMonths = listOf(3, 6, 9, 12)
        listOf("春季", "夏季", "秋季", "冬季").forEachIndexed { index, season ->
            val raw = "2022年$season"
            assertEquals(LocalDateTime.of(2022, expectedMonths[index], 1, 0, 0), ReleaseDate.sortMoment(raw))
            assertEquals(raw, ReleaseDate.label(raw))
        }
        assertEquals(LocalDateTime.of(2022, 1, 1, 0, 0), ReleaseDate.sortMoment("2022"))
    }

    @Test fun paymentDatesDoNotGainYearOrSeasonPrecision() {
        listOf("2022", "2022年", "2022春季", "2020年秋季").forEach { raw ->
            assertNull(TailPlanCalculator.parseDate(raw))
            assertFalse(TailPlanCalculator.validDate(raw))
        }
        assertNotNull(TailPlanCalculator.parseDate("2022-03"))
        assertNotNull(TailPlanCalculator.parseDate("2022-03-15 10:00"))
    }

    @Test fun emptyDatesRemainUnfilled() {
        assertNull(ReleaseDate.parse("  "))
        assertNull(ReleaseDate.sortMoment(""))
        assertEquals("未填写", ReleaseDate.label(" "))
    }
}
