package com.ravito.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Durée couverte par un rapport. */
enum class RangeKind(val chip: String) {
    DAY("Jour"),
    WEEK("Semaine"),
    MONTH("Mois"),
    MONTHS("Plusieurs mois"),
    YEAR("Année"),
    CUSTOM("Dates"),
}

/**
 * Dates couvertes par un rapport, du jour [from] au jour [to] inclus.
 * Semaine = lundi à dimanche ; mois et année = calendaires ; « plusieurs mois » = les [months] derniers mois
 * jusqu'au mois choisi inclus.
 */
data class ReportRange(val kind: RangeKind, val from: LocalDate, val to: LocalDate, val months: Int = 1) {

    val isSingleDay: Boolean get() = from == to

    /** Nombre de jours couverts. */
    val dayCount: Long get() = ChronoUnit.DAYS.between(from, to) + 1

    /** Clé du texte modifié à la main : la date seule pour un jour (comme avant), sinon « début_fin ». */
    val key: String get() = if (isSingleDay) from.toString() else "${from}_$to"

    fun previous(): ReportRange = shift(-1)
    fun next(): ReportRange = shift(1)

    private fun shift(dir: Long): ReportRange = when (kind) {
        RangeKind.DAY -> of(kind, from.plusDays(dir))
        RangeKind.WEEK -> of(kind, from.plusWeeks(dir))
        RangeKind.MONTH -> of(kind, from.plusMonths(dir))
        RangeKind.MONTHS -> of(kind, to.withDayOfMonth(1).plusMonths(dir * months), months)
        RangeKind.YEAR -> of(kind, from.plusYears(dir))
        RangeKind.CUSTOM -> custom(from.plusDays(dir * dayCount), to.plusDays(dir * dayCount))
    }

    /**
     * Tranches horaires à compter, une par jour, selon la période du rapport (Paramètres).
     * Une période qui finit le lendemain (ex. 06:00 - 05:59) est respectée jour par jour.
     */
    fun millisRanges(period: ReportPeriod, zone: ZoneId): List<LongRange> =
        generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { period.range(it, zone) }.toList()

    /** Bornes de toute la période (pour lire la base une seule fois). */
    fun bounds(period: ReportPeriod, zone: ZoneId): LongRange {
        val first = period.range(from, zone)
        val last = period.range(to, zone)
        return first.first..last.last
    }

    /** Texte pour {date} : « 24/11/2026 » ou « 01/12/2026 au 31/12/2026 ». */
    fun dateText(): String = if (isSingleDay) from.format(SHORT) else "${from.format(SHORT)} au ${to.format(SHORT)}"

    /** Texte pour {jour} : « lundi 24 novembre 2026 » ou « du lundi 1 décembre au mercredi 31 décembre 2026 ». */
    fun longText(): String = if (isSingleDay) from.format(LONG) else "du ${from.format(LONG)} au ${to.format(LONG)}"

    /** Titre du « Point journalier » selon la durée. */
    fun pointTitle(): String = when (kind) {
        RangeKind.DAY -> "Point journalier"
        RangeKind.WEEK -> "Point hebdomadaire"
        RangeKind.MONTH -> "Point mensuel"
        RangeKind.MONTHS -> "Point sur $months mois"
        RangeKind.YEAR -> "Point annuel"
        RangeKind.CUSTOM -> if (isSingleDay) "Point journalier" else "Point"
    }

    /** Libellé de l'écran (sans « Aujourd'hui » / « Hier », gérés par l'écran pour un jour). */
    fun screenLabel(today: LocalDate = LocalDate.now()): String {
        val current = !today.isBefore(from) && !today.isAfter(to) && !isSingleDay
        val base = when (kind) {
            RangeKind.DAY -> from.format(LONG).cap()
            RangeKind.WEEK -> "Semaine du ${from.dayOfMonth} ${from.format(MONTH_SHORT)} au ${to.dayOfMonth} ${to.format(MONTH_SHORT)} ${to.year}"
            RangeKind.MONTH -> from.format(MONTH_YEAR).cap()
            RangeKind.MONTHS -> "${from.format(MONTH_YEAR).cap()} → ${to.format(MONTH_YEAR)} ($months mois)"
            RangeKind.YEAR -> "Année ${from.year}"
            RangeKind.CUSTOM -> if (isSingleDay) from.format(LONG).cap() else "Du ${from.format(SHORT)} au ${to.format(SHORT)}"
        }
        return if (current) "$base (en cours)" else base
    }

    companion object {
        private val SHORT = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private val LONG = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)
        private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM", Locale.FRENCH)
        private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)
        private fun String.cap() = replaceFirstChar { it.titlecase(Locale.FRENCH) }

        const val MAX_MONTHS = 24

        fun day(date: LocalDate) = ReportRange(RangeKind.DAY, date, date)

        /** Période du type [kind] qui contient le jour [anchor]. */
        fun of(kind: RangeKind, anchor: LocalDate, months: Int = 6): ReportRange = when (kind) {
            RangeKind.DAY -> day(anchor)
            RangeKind.WEEK -> {
                val monday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                ReportRange(kind, monday, monday.plusDays(6))
            }
            RangeKind.MONTH -> ReportRange(kind, anchor.withDayOfMonth(1), anchor.with(TemporalAdjusters.lastDayOfMonth()))
            RangeKind.MONTHS -> {
                val n = months.coerceIn(2, MAX_MONTHS)
                ReportRange(kind, anchor.withDayOfMonth(1).minusMonths(n - 1L), anchor.with(TemporalAdjusters.lastDayOfMonth()), n)
            }
            RangeKind.YEAR -> ReportRange(kind, anchor.withDayOfYear(1), anchor.with(TemporalAdjusters.lastDayOfYear()))
            RangeKind.CUSTOM -> custom(anchor, anchor)
        }

        /** Dates choisies à la main ; remises dans l'ordre si besoin. */
        fun custom(a: LocalDate, b: LocalDate): ReportRange =
            if (b.isBefore(a)) ReportRange(RangeKind.CUSTOM, b, a) else ReportRange(RangeKind.CUSTOM, a, b)
    }
}
