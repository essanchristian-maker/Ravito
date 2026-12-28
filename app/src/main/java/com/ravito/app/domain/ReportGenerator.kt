package com.ravito.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Ligne d'historique telle que vue par le rapport (nom et rubrique déjà résolus via le carnet). */
data class ReportTx(
    val operator: Operator,
    val timestamp: Long,
    val amount: Long,
    val fee: Long?,
    val balanceAfter: Long?,
    val recipientNumber: String?,
    val recipientName: String?,
    val status: TxStatus,
    val excluded: Boolean,
    val kind: TxKind = TxKind.TRANSFER,
    val category: Category? = null,
)

/** Période du rapport, en minutes depuis minuit. Si fin <= début, la période se termine le lendemain. */
data class ReportPeriod(val startMinutes: Int = 0, val endMinutes: Int = 23 * 60 + 59) {

    fun range(date: LocalDate, zone: ZoneId): LongRange {
        val start = LocalDateTime.of(date, LocalTime.of(startMinutes / 60, startMinutes % 60))
        var endDate = date
        if (endMinutes <= startMinutes) endDate = date.plusDays(1)
        // la minute de fin est incluse : 23:59 -> jusqu'à minuit
        val end = LocalDateTime.of(endDate, LocalTime.of(endMinutes / 60, endMinutes % 60)).plusMinutes(1)
        return start.atZone(zone).toInstant().toEpochMilli() until end.atZone(zone).toInstant().toEpochMilli()
    }

    fun label(): String = "%02d:%02d - %02d:%02d".format(startMinutes / 60, startMinutes % 60, endMinutes / 60, endMinutes % 60)

    val isFullDay: Boolean get() = startMinutes == 0 && endMinutes == 23 * 60 + 59
}

object ReportGenerator {

    /**
     * « Point journalier » des commerciaux ravitailleurs : POS touchés, agents touchés, compense,
     * et le total POS + AGENTS + COMPENSE. Les entrées de la caisse ne comptent pas.
     */
    const val DEFAULT_TEMPLATE = """Point journalier du {date}

COMMERCIAL

NOM : {nom}
Prénoms : {prenoms}

1)POS

Nbre de pos touché: {nb_pos}

Total APPRO pos : {total_pos}

2)AGENTS

Nbre d'agent touché : {nb_agents}
Total APPRO agent : {total_agents}

3)COMPENSE

Nbre de compense: {nb_compense}
Appro compense: {total_compense}

APPRO POS+ AGENT +COMP = {total_general}
{a_classer}"""

    /** Ancien modèle en 3 rubriques avec la liste détaillée, toujours disponible. */
    const val DETAILED_TEMPLATE = """RAPPORT DU {date}

1. {cabines}

2. {agents}

3. {uv_recues}
{a_classer}
TOTAL ENVOYÉ : {nb_envois} - {total}
{soldes}"""

    /** Anciens modèles par défaut : remplacés automatiquement s'ils n'ont pas été modifiés. */
    val OLD_DEFAULTS: Set<String> get() = setOf(LEGACY_TEMPLATE, DETAILED_TEMPLATE)

    /** Ancien modèle par défaut (par opérateur). */
    const val LEGACY_TEMPLATE = """RAPPORT DU {date}

{operateurs}

TOTAL : {nb_envois} - {total}
{soldes}"""

    /** Modèle par opérateur, toujours disponible dans l'éditeur. */
    const val OPERATORS_TEMPLATE = LEGACY_TEMPLATE

    /** Aide affichée dans l'éditeur de modèle. */
    val PLACEHOLDERS: List<Pair<String, String>> = listOf(
        "{date}" to "Date du rapport (24/11/2026)",
        "{jour}" to "Date en toutes lettres (lundi 24 novembre 2026)",
        "{periode}" to "Période couverte (00:00 - 23:59)",
        "{nom} {prenoms}" to "Votre nom et vos prénoms (Paramètres)",
        "{nb_pos} {total_pos}" to "POS touchés (numéros différents) et montant envoyé",
        "{nb_agents} {total_agents}" to "Agents touchés et montant envoyé",
        "{nb_compense} {total_compense}" to "Compense : agents qui vous ont renvoyé de l'UV, et montant",
        "{total_general}" to "POS + AGENTS + COMPENSE",
        "{cabines}" to "Rubrique des envois aux cabines, avec la liste",
        "{agents}" to "Rubrique des envois aux agents Mobile Money, avec la liste",
        "{uv_recues}" to "Rubrique des UV reçues des agents, avec la liste",
        "{detail}" to "Option « Détail » du rapport sur plusieurs jours : POS, agents et compense jour par jour (mois par mois au-delà de 31 jours). Ajouté à la fin s'il n'est pas dans le modèle",
        "{a_classer}" to "Envois à des numéros pas encore classés (vide s'il n'y en a pas)",
        "{total_cabines} {nb_cabines} {total_agents} {nb_agents} {total_uv} {nb_uv}" to "Totaux et nombres de chaque rubrique",
        "{operateurs}" to "Un bloc par opérateur actif, avec la liste numérotée",
        "{liste}" to "Tous les envois, tous opérateurs confondus",
        "{total}" to "Montant total envoyé (120 000 F)",
        "{nb}" to "Nombre d'envois (3)",
        "{nb_envois}" to "Nombre d'envois avec le mot (3 envois)",
        "{frais}" to "Total des frais",
        "{soldes}" to "Solde de fin de journée de chaque opérateur",
        "{nb_echecs}" to "Nombre d'envois échoués",
        "{orange_liste} {orange_total} {orange_nb} {orange_solde}" to "Idem pour un opérateur (orange, mtn, moov, wave)",
    )

    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    private val dayTimeFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm")
    private val detailDayFmt = DateTimeFormatter.ofPattern("EEEE dd/MM", Locale.FRENCH)
    private val detailMonthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH)

    /** Au-delà, le détail se fait par mois plutôt que par jour. */
    const val MAX_DETAIL_DAYS = 31

    data class Options(
        val template: String = DEFAULT_TEMPLATE,
        val operators: List<Operator> = Operator.entries,
        val includeFeesInTotal: Boolean = false,
        val showBalances: Boolean = true,
        val period: ReportPeriod = ReportPeriod(),
        val lastName: String = "",
        val firstNames: String = "",
        /** Option du rapport sur plusieurs jours : ajouter le détail jour par jour (mois par mois au-delà de 31 jours). */
        val withDetail: Boolean = false,
    )

    data class Summary(
        val count: Int,
        val total: Long,
        val fees: Long,
        val failed: Int,
        val perOperator: Map<Operator, OperatorSummary>,
        val received: Bucket = Bucket(0, 0),
        val perCategory: Map<Category, Bucket> = emptyMap(),
        val unclassified: Bucket = Bucket(0, 0),
        /** Numéros des envois pas encore classés (cabine ou agent), dans l'ordre d'apparition. */
        val unclassifiedNumbers: List<String> = emptyList(),
    )

    data class Bucket(val count: Int, val total: Long)

    data class OperatorSummary(val count: Int, val total: Long, val fees: Long, val lastBalance: Long?)

    private fun ok(tx: ReportTx) = tx.status == TxStatus.SUCCESS && !tx.excluded

    /** Envois qui comptent dans le rapport : réussis, non exclus, hors argent reçu et hors caisse, triés par heure. */
    fun counted(txs: List<ReportTx>): List<ReportTx> =
        txs.filter { ok(it) && it.kind.isSend && it.category != Category.CAISSE }.sortedBy { it.timestamp }

    /** Argent reçu (toutes provenances). */
    fun receipts(txs: List<ReportTx>): List<ReportTx> =
        txs.filter { ok(it) && it.kind == TxKind.RECEIVED }.sortedBy { it.timestamp }

    /** Compense : UV renvoyée par un numéro classé (agent ou POS), jamais celle de la caisse. */
    fun compense(txs: List<ReportTx>): List<ReportTx> =
        receipts(txs).filter { it.category != null && it.category != Category.CAISSE }

    fun summarize(txs: List<ReportTx>, options: Options): Summary {
        val inScope = txs.filter { it.operator in options.operators }
        val sends = counted(inScope)
        fun value(tx: ReportTx) = tx.amount + if (options.includeFeesInTotal) (tx.fee ?: 0L) else 0L

        val per = options.operators.associateWith { op ->
            val list = sends.filter { it.operator == op }
            val fees = list.sumOf { it.fee ?: 0L }
            val lastBalance = inScope.filter { it.operator == op && it.balanceAfter != null && it.status == TxStatus.SUCCESS }
                .maxByOrNull { it.timestamp }?.balanceAfter
            OperatorSummary(list.size, list.sumOf(::value), fees, lastBalance)
        }
        val rec = compense(inScope)
        val unclassified = sends.filter { it.category == null } + receipts(inScope).filter { it.category == null }
        return Summary(
            count = per.values.sumOf { it.count },
            total = per.values.sumOf { it.total },
            fees = per.values.sumOf { it.fees },
            failed = inScope.count { it.status == TxStatus.FAILED && it.kind.isSend && it.category != Category.CAISSE },
            perOperator = per,
            received = Bucket(rec.size, rec.sumOf { it.amount }),
            perCategory = Category.entries.associateWith { c ->
                sends.filter { it.category == c }.let { l -> Bucket(l.size, l.sumOf(::value)) }
            },
            unclassified = Bucket(unclassified.size, unclassified.sumOf { it.amount }),
            unclassifiedNumbers = unclassified.mapNotNull { it.recipientNumber }.distinct(),
        )
    }

    /**
     * Texte du rapport. [range] : semaine, mois, année… (par défaut le seul jour [date]).
     * Sur plusieurs jours, chaque ligne porte sa date et le titre « Point journalier » suit la durée.
     */
    fun generate(
        date: LocalDate,
        txs: List<ReportTx>,
        options: Options,
        zone: ZoneId = ZoneId.systemDefault(),
        range: ReportRange = ReportRange.day(date),
    ): String {
        val multiDay = !range.isSingleDay
        val inScope = txs.filter { it.operator in options.operators }
        val summary = summarize(inScope, options)
        val sends = counted(inScope)
        val rec = compense(inScope)
        val multiOperator = options.operators.size > 1

        fun value(tx: ReportTx) = tx.amount + if (options.includeFeesInTotal && tx.kind.isSend) (tx.fee ?: 0L) else 0L

        fun line(index: Int, tx: ReportTx, withOperator: Boolean): String {
            val time = Instant.ofEpochMilli(tx.timestamp).atZone(zone).format(if (multiDay) dayTimeFmt else timeFmt)
            val op = if (withOperator) "${tx.operator.shortLabel} - " else ""
            return "$index. $time - $op${recipientLabel(tx)} - ${Formats.amount(value(tx))}"
        }

        fun lines(list: List<ReportTx>, withOperator: Boolean) =
            list.mapIndexed { i, tx -> line(i + 1, tx, withOperator) }

        /** « TITRE : 3 envois - 45 000 F » suivi de la liste numérotée. */
        fun rubric(title: String, list: List<ReportTx>, one: String, many: String): String {
            val head = if (list.isEmpty()) "$title : 0 $one"
            else "$title : ${Formats.plural(list.size, one, many)} - ${Formats.amount(list.sumOf(::value))}"
            return (listOf(head) + lines(list, multiOperator)).joinToString("\n")
        }

        fun opLines(op: Operator): List<String> = lines(sends.filter { it.operator == op }, false)

        fun opHeader(op: Operator): String {
            val s = summary.perOperator[op] ?: OperatorSummary(0, 0, 0, null)
            return if (s.count == 0) "${op.reportLabel} : 0 envoi"
            else "${op.reportLabel} : ${Formats.plural(s.count, "envoi")} - ${Formats.amount(s.total)}"
        }

        val blocks = StringBuilder()
        options.operators.forEachIndexed { i, op ->
            val l = opLines(op)
            if (i > 0) {
                val prevHadLines = opLines(options.operators[i - 1]).isNotEmpty()
                blocks.append(if (prevHadLines || l.isNotEmpty()) "\n\n" else "\n")
            }
            blocks.append(opHeader(op))
            l.forEach { blocks.append('\n').append(it) }
        }

        val soldes = if (!options.showBalances) "" else options.operators.mapNotNull { op ->
            summary.perOperator[op]?.lastBalance?.let { "Solde ${op.balanceLabel} fin de ${if (multiDay) "période" else "journée"} : ${Formats.amount(it)}" }
        }.joinToString("\n")

        val cabines = sends.filter { it.category == Category.CABINE }
        val agents = sends.filter { it.category == Category.AGENT }
        val toClassify = sends.filter { it.category == null }
        val receiptsToClassify = receipts(inScope).filter { it.category == null }
        fun distinct(list: List<ReportTx>) = list.map { it.recipientNumber ?: it.recipientName ?: "?${it.timestamp}" }.distinct().size
        val nb = { n: Long -> Formats.groupThousands(n) }
        val aClasser = buildString {
            if (toClassify.isNotEmpty() || receiptsToClassify.isNotEmpty()) {
                append("\n⚠ À CLASSER dans Ravito avant d'envoyer :")
                if (toClassify.isNotEmpty()) append("\n- ${Formats.plural(toClassify.size, "envoi")} (${nb(toClassify.sumOf { it.amount })})")
                if (receiptsToClassify.isNotEmpty()) append("\n- ${Formats.plural(receiptsToClassify.size, "réception")} (${nb(receiptsToClassify.sumOf { it.amount })})")
            }
        }

        /** Jour du rapport auquel appartient une opération (une période 06:00 - 05:59 rattache la nuit à la veille). */
        val days = generateSequence(range.from) { it.plusDays(1) }.takeWhile { !it.isAfter(range.to) }.toList()
        val slices = range.millisRanges(options.period, zone)
        fun dayOf(tx: ReportTx): LocalDate =
            days.getOrNull(slices.indexOfFirst { tx.timestamp in it })
                ?: Instant.ofEpochMilli(tx.timestamp).atZone(zone).toLocalDate()

        val detail = if (!multiDay || !options.withDetail) "" else buildString {
            val byMonth = range.dayCount > MAX_DETAIL_DAYS
            fun bucket(tx: ReportTx): Any = if (byMonth) YearMonth.from(dayOf(tx)) else dayOf(tx)
            val keys: List<Any> = if (byMonth) days.map { YearMonth.from(it) }.distinct() else days
            val pos = cabines.groupBy(::bucket)
            val ag = agents.groupBy(::bucket)
            val comp = rec.groupBy(::bucket)
            append(if (byMonth) "DÉTAIL PAR MOIS" else "DÉTAIL PAR JOUR")
            var active = 0
            keys.forEach { k ->
                val p = pos[k].orEmpty(); val a = ag[k].orEmpty(); val c = comp[k].orEmpty()
                if (p.isEmpty() && a.isEmpty() && c.isEmpty()) return@forEach
                active++
                val title = when (k) {
                    is YearMonth -> k.format(detailMonthFmt).replaceFirstChar { it.titlecase(Locale.FRENCH) }
                    else -> (k as LocalDate).format(detailDayFmt).replaceFirstChar { it.titlecase(Locale.FRENCH) }
                }
                val total = p.sumOf(::value) + a.sumOf(::value) + c.sumOf { it.amount }
                append("\n\n").append(title).append(" : ").append(nb(total))
                append("\nPOS ").append("%02d".format(distinct(p))).append(" - ").append(nb(p.sumOf(::value)))
                append(" | Agents ").append("%02d".format(distinct(a))).append(" - ").append(nb(a.sumOf(::value)))
                append(" | Comp. ").append(distinct(c)).append(" - ").append(nb(c.sumOf { it.amount }))
            }
            if (active == 0) append("\n\nAucune activité sur la période")
        }

        val values = mutableMapOf(
            "detail" to detail,
            "date" to range.dateText(),
            "jour" to range.longText(),
            "periode" to options.period.label(),
            "cabines" to rubric(Category.CABINE.reportLabel, cabines, "envoi", "envois"),
            "agents" to rubric(Category.AGENT.reportLabel, agents, "envoi", "envois"),
            "uv_recues" to rubric("UV REÇUES DES AGENTS", rec, "réception", "réceptions"),
            "a_classer" to aClasser,
            "nom" to options.lastName.ifBlank { "…" },
            "prenoms" to options.firstNames.ifBlank { "…" },
            "nb_pos" to "%02d".format(distinct(cabines)),
            "total_pos" to nb(cabines.sumOf(::value)),
            "nb_agents" to "%02d".format(distinct(agents)),
            "total_agents" to nb(agents.sumOf(::value)),
            "nb_compense" to distinct(rec).toString(),
            "total_compense" to nb(rec.sumOf { it.amount }),
            "total_general" to nb(cabines.sumOf(::value) + agents.sumOf(::value) + rec.sumOf { it.amount }),
            "total_cabines" to Formats.amount(cabines.sumOf(::value)),
            "nb_cabines" to cabines.size.toString(),
            "total_uv" to Formats.amount(rec.sumOf(::value)),
            "nb_uv" to rec.size.toString(),
            "operateurs" to blocks.toString(),
            "liste" to lines(sends, true).joinToString("\n").ifEmpty { "Aucun envoi" },
            "total" to Formats.amount(summary.total),
            "nb" to summary.count.toString(),
            "nb_envois" to Formats.plural(summary.count, "envoi"),
            "frais" to Formats.amount(summary.fees),
            "soldes" to soldes,
            "nb_echecs" to summary.failed.toString(),
        )
        Operator.entries.forEach { op ->
            val key = op.name.lowercase()
            val s = summary.perOperator[op]
            values["${key}_liste"] = opLines(op).joinToString("\n").ifEmpty { "Aucun envoi" }
            values["${key}_total"] = Formats.amount(s?.total ?: 0)
            values["${key}_nb"] = (s?.count ?: 0).toString()
            values["${key}_solde"] = s?.lastBalance?.let { Formats.amount(it) } ?: "-"
        }

        var template = if (multiDay) options.template.replace("Point journalier", range.pointTitle()) else options.template
        if (multiDay && options.withDetail && "{detail}" !in template) template += "\n\n{detail}"
        var out = Regex("\\{([a-z_]+)\\}").replace(template) { m -> values[m.groupValues[1]] ?: m.value }
        out = out.lines().joinToString("\n") { it.trimEnd() }
        out = Regex("\n{3,}").replace(out, "\n\n")
        return out.trim()
    }

    fun recipientLabel(tx: ReportTx): String {
        val number = tx.recipientNumber
        val name = tx.recipientName?.takeIf { it.isNotBlank() }
        return when {
            name != null && number != null -> "$name ($number)"
            name != null -> name
            number != null -> number
            else -> if (tx.kind == TxKind.RECEIVED) "Expéditeur inconnu" else "Bénéficiaire inconnu"
        }
    }
}
