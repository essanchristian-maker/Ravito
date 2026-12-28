package com.ravito.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ReportRangeTest {

    private val zone = ZoneId.of("Africa/Abidjan")
    private val d = LocalDate.of(2026, 12, 24) // jeudi

    @Test
    fun jour() {
        val r = ReportRange.of(RangeKind.DAY, d)
        assertEquals(d, r.from); assertEquals(d, r.to); assertTrue(r.isSingleDay)
        assertEquals("2026-12-24", r.key) // même clé qu'avant : les textes modifiés restent retrouvés
        assertEquals(LocalDate.of(2026, 12, 23), r.previous().from)
    }

    @Test
    fun semaineDuLundiAuDimanche() {
        val r = ReportRange.of(RangeKind.WEEK, d)
        assertEquals(LocalDate.of(2026, 12, 21), r.from)
        assertEquals(LocalDate.of(2026, 12, 27), r.to)
        assertEquals(LocalDate.of(2026, 12, 14), r.previous().from)
        assertEquals(LocalDate.of(2026, 12, 28), r.next().from)
        assertEquals(7, r.dayCount)
    }

    @Test
    fun moisCalendaire() {
        val r = ReportRange.of(RangeKind.MONTH, d)
        assertEquals(LocalDate.of(2026, 12, 1), r.from)
        assertEquals(LocalDate.of(2026, 12, 31), r.to)
        val feb = ReportRange.of(RangeKind.MONTH, LocalDate.of(2026, 3, 31)).previous()
        assertEquals(LocalDate.of(2026, 2, 1), feb.from)
        assertEquals(LocalDate.of(2026, 2, 28), feb.to)
    }

    @Test
    fun sixMoisJusquAuMoisChoisi() {
        val r = ReportRange.of(RangeKind.MONTHS, d, 6)
        assertEquals(LocalDate.of(2026, 7, 1), r.from)
        assertEquals(LocalDate.of(2026, 12, 31), r.to)
        val prev = r.previous()
        assertEquals(LocalDate.of(2026, 1, 1), prev.from)
        assertEquals(LocalDate.of(2026, 6, 30), prev.to)
        assertEquals(6, prev.months)
        assertEquals(3, ReportRange.of(RangeKind.MONTHS, d, 3).months)
        assertEquals(LocalDate.of(2026, 10, 1), ReportRange.of(RangeKind.MONTHS, d, 3).from)
    }

    @Test
    fun annee() {
        val r = ReportRange.of(RangeKind.YEAR, d)
        assertEquals(LocalDate.of(2026, 1, 1), r.from)
        assertEquals(LocalDate.of(2026, 12, 31), r.to)
        assertEquals(2025, r.previous().from.year)
    }

    @Test
    fun datesLibresRemisesDansLOrdre() {
        val r = ReportRange.custom(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 1))
        assertEquals(LocalDate.of(2026, 12, 1), r.from)
        assertEquals(15, r.dayCount)
        assertEquals(LocalDate.of(2026, 11, 16), r.previous().from)
        assertEquals(LocalDate.of(2026, 11, 30), r.previous().to)
    }

    @Test
    fun periodeHoraireAppliqueeChaqueJour() {
        val r = ReportRange.of(RangeKind.WEEK, d)
        val slices = r.millisRanges(ReportPeriod(8 * 60, 18 * 60), zone)
        assertEquals(7, slices.size)
        fun at(day: Int, h: Int) = LocalDateTime.of(2026, 12, day, h, 0).atZone(zone).toInstant().toEpochMilli()
        assertTrue(slices.any { at(22, 10) in it })
        assertFalse(slices.any { at(22, 22) in it }) // la nuit n'est pas comptée
    }

    @Test
    fun rapportSurUneSemaine() {
        fun tx(day: Int, h: Int, amount: Long, number: String, cat: Category?) = ReportTx(
            Operator.ORANGE, LocalDateTime.of(2026, 12, day, h, 0).atZone(zone).toInstant().toEpochMilli(),
            amount, 0, null, number, null, TxStatus.SUCCESS, false, category = cat,
        )
        val txs = listOf(
            tx(21, 9, 50_000, "0102030405", Category.CABINE),
            tx(23, 10, 30_000, "0102030405", Category.CABINE),
            tx(26, 11, 100_000, "0707070707", Category.AGENT),
        )
        val range = ReportRange.of(RangeKind.WEEK, d)
        val out = ReportGenerator.generate(range.from, txs, ReportGenerator.Options(operators = listOf(Operator.ORANGE)), zone, range)
        assertTrue(out, out.startsWith("Point hebdomadaire du 21/12/2026 au 27/12/2026"))
        assertTrue(out, out.contains("Total APPRO pos : 80 000"))
        assertTrue(out, out.contains("Total APPRO agent : 100 000"))
        assertTrue(out, out.contains("APPRO POS+ AGENT +COMP = 180 000"))

        val list = ReportGenerator.generate(
            range.from, txs, ReportGenerator.Options(template = "{liste}", operators = listOf(Operator.ORANGE)), zone, range,
        )
        assertTrue(list, list.lines().first().startsWith("1. 21/12 09:00 - "))
        assertTrue(list, list.lines().first().endsWith("0102030405 - 50 000 F"))
    }
}
