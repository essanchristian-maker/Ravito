@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalCoroutinesApi::class)

package com.ravito.app.ui.report

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.ravito.app.ui.components.ScreenHeader
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import com.ravito.app.domain.RangeKind
import com.ravito.app.domain.ReportRange
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ravito.app.RavitoApp
import com.ravito.app.data.ReportDraftEntity
import com.ravito.app.domain.Category
import com.ravito.app.domain.Formats
import com.ravito.app.domain.ReportGenerator
import com.ravito.app.ui.components.DatePickDialog
import com.ravito.app.ui.history.CategoryChooser
import com.ravito.app.ui.components.InfoCard
import com.ravito.app.ui.components.dayLabel
import com.ravito.app.ui.components.rememberApp
import com.ravito.app.ui.components.toast
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class ReportViewModel(private val app: RavitoApp) : ViewModel() {
    private val zone = ZoneId.systemDefault()
    /** Période affichée : un jour par défaut, ou semaine / mois / plusieurs mois / année / dates libres. */
    val range = MutableStateFlow(ReportRange.day(LocalDate.now()))

    /** Nombre de mois retenu pour « Plusieurs mois ». */
    val months = MutableStateFlow(6)

    /** Option : ajouter le détail jour par jour au rapport sur plusieurs jours (désactivée par défaut). */
    val detail = MutableStateFlow(false)

    fun setKind(kind: RangeKind) {
        val cur = range.value
        // On garde la date de fin affichée comme repère (ex. du jour choisi au mois qui le contient).
        val anchor = notAfterToday(cur.to)
        range.value = if (kind == RangeKind.CUSTOM) ReportRange.custom(cur.from, notAfterToday(cur.to))
        else ReportRange.of(kind, anchor, months.value)
    }

    fun setMonths(n: Int) {
        months.value = n.coerceIn(2, ReportRange.MAX_MONTHS)
        range.value = ReportRange.of(RangeKind.MONTHS, notAfterToday(range.value.to), months.value)
    }

    /** Jour choisi au calendrier : la période du même type qui le contient. */
    fun pickDate(d: LocalDate) {
        val day = notAfterToday(d)
        val cur = range.value
        range.value = if (cur.kind == RangeKind.CUSTOM) ReportRange.custom(day, day) else ReportRange.of(cur.kind, day, months.value)
    }

    fun setCustom(from: LocalDate, to: LocalDate) {
        range.value = ReportRange.custom(notAfterToday(from), notAfterToday(to))
    }

    data class State(
        val range: ReportRange,
        val generated: String,
        val draft: String?,
        val summary: ReportGenerator.Summary,
        val pendingReview: Int,
        /** Numéros des envois pas encore rangés (cabine / agent) -> nom connu. */
        val toClassify: List<Pair<String, String?>>,
        /** Numéros du jour déjà rangés : numéro, nom connu, rubrique (modifiable). */
        val classified: List<Triple<String, String?, Category>> = emptyList(),
        val periodLabel: String,
        val fullDay: Boolean,
    ) {
        val text: String get() = draft ?: generated
    }

    val state: StateFlow<State?> = combine(range, detail, app.settings.state) { r, d, s -> Triple(r, d, s) }
        .flatMapLatest { (r, d, s) ->
            val bounds = r.bounds(s.period, zone)
            // Période horaire réduite (ex. 08:00 - 18:00) : on ne garde que ces heures-là, jour par jour.
            val slices = if (s.period.isFullDay || r.isSingleDay) null else r.millisRanges(s.period, zone)
            combine(
                app.repository.observeTransactions(bounds.first, bounds.last + 1),
                app.repository.drafts.observe(r.key),
                app.repository.observePendingReviewCount(bounds.first, bounds.last + 1),
            ) { all, draft, pending ->
                val txs = if (slices == null) all else all.filter { t -> slices.any { t.tx.timestamp in it } }
                val report = runCatching { txs.map { it.toReportTx() } }
                    .onFailure { com.ravito.app.telemetry.Telemetry.error(app, it) }.getOrDefault(emptyList())
                val options = s.reportOptions().copy(withDetail = d)
                val summary = runCatching { ReportGenerator.summarize(report, options) }
                    .onFailure { com.ravito.app.telemetry.Telemetry.error(app, it) }
                    .getOrElse { ReportGenerator.summarize(emptyList(), options) }
                val names = report.associate { it.recipientNumber to it.recipientName }
                State(
                    range = r,
                    generated = runCatching { ReportGenerator.generate(r.from, report, options, zone, r) }
                        .onFailure { com.ravito.app.telemetry.Telemetry.error(app, it) }
                        .getOrElse { "Le rapport n'a pas pu être préparé. Le problème a été signalé, une correction arrive." },
                    draft = draft?.text,
                    summary = summary,
                    pendingReview = pending,
                    toClassify = summary.unclassifiedNumbers.map { it to names[it] },
                    classified = report.asSequence()
                        .filter { it.category != null && it.recipientNumber != null }
                        .distinctBy { it.recipientNumber }
                        .map { Triple(it.recipientNumber!!, it.recipientName, it.category!!) }
                        .sortedWith(compareBy({ it.third.ordinal }, { it.second ?: it.first }))
                        .toList(),
                    periodLabel = s.period.label(),
                    fullDay = s.period.isFullDay,
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun saveDraft(text: String) = viewModelScope.launch {
        app.repository.drafts.upsert(ReportDraftEntity(range.value.key, text))
    }

    fun discardDraft() = viewModelScope.launch { app.repository.drafts.delete(range.value.key) }

    fun classify(phone: String, category: Category?) = viewModelScope.launch { app.repository.setCategory(phone, category) }
}

/** Pas de rapport dans le futur : une date après aujourd'hui devient aujourd'hui. */
private fun notAfterToday(d: LocalDate): LocalDate = LocalDate.now().let { today -> if (d.isAfter(today)) today else d }

fun copyToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Rapport Ravito", text))
}

/** Ouvre WhatsApp (ou WhatsApp Business) avec le texte ; sinon le menu de partage Android. */
fun shareToWhatsApp(ctx: Context, text: String) {
    val base = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val pm = ctx.packageManager
    val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { p ->
        try {
            pm.getPackageInfo(p, 0); true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
    try {
        if (pkg != null) ctx.startActivity(Intent(base).setPackage(pkg))
        else ctx.startActivity(Intent.createChooser(base, "Partager le rapport"))
    } catch (e: Exception) {
        ctx.startActivity(Intent.createChooser(base, "Partager le rapport"))
    }
}

@Composable
fun ReportScreen(onOpenReview: () -> Unit) {
    val app = rememberApp()
    val vm: ReportViewModel = viewModel { ReportViewModel(app) }
    val ctx = LocalContext.current
    val st by vm.state.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val months by vm.months.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    var editText by rememberSaveable { mutableStateOf("") }
    var showDate by remember { mutableStateOf(false) }
    /** Dates libres : quel bout est en cours de choix (« from » ou « to »). */
    var pickEnd by remember { mutableStateOf<String?>(null) }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ScreenHeader("Rapport") {
                IconButton(onClick = { showDate = true }) {
                    Icon(Icons.Filled.DateRange, "Choisir la date", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            // Durée du rapport : jour, semaine, mois, plusieurs mois, année, dates libres
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RangeKind.entries.forEach { k ->
                    FilterChip(
                        colors = com.ravito.app.ui.components.ravitoChipColors(),
                        selected = range.kind == k,
                        onClick = { editing = false; vm.setKind(k) },
                        label = { Text(k.chip) },
                    )
                }
            }
            if (range.kind == RangeKind.MONTHS) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Nombre de mois", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    OutlinedButton(onClick = { editing = false; vm.setMonths(months - 1) }, enabled = months > 2) { Text("−") }
                    Text("$months mois", Modifier.padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = { editing = false; vm.setMonths(months + 1) }, enabled = months < ReportRange.MAX_MONTHS) { Text("+") }
                }
            }
            if (range.kind == RangeKind.CUSTOM) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { pickEnd = "from" }, modifier = Modifier.weight(1f)) { Text("Du ${Formats.shortDate(range.from)}") }
                    OutlinedButton(onClick = { pickEnd = "to" }, modifier = Modifier.weight(1f)) { Text("Au ${Formats.shortDate(range.to)}") }
                }
            }
            // Période affichée, avec précédente / suivante
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { editing = false; vm.range.value = range.previous() }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Période précédente")
                }
                Column(
                    Modifier.weight(1f).clickable { if (range.kind == RangeKind.CUSTOM) pickEnd = "from" else showDate = true },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (range.kind == RangeKind.DAY) dayLabel(range.from) else range.screenLabel(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    if (!range.isSingleDay) Text(
                        "${Formats.plural(range.dayCount.toInt(), "jour")} · du ${Formats.shortDate(range.from)} au ${Formats.shortDate(range.to)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    st?.let { if (!it.fullDay) Text("⚠ Période réduite : ${it.periodLabel} seulement", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
                }
                IconButton(
                    onClick = { editing = false; vm.range.value = range.next() },
                    enabled = range.to.isBefore(LocalDate.now()),
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Période suivante")
                }
            }

            // Option : détail jour par jour (ou mois par mois) sous le résumé
            if (!range.isSingleDay) {
                val byMonth = range.dayCount > ReportGenerator.MAX_DETAIL_DAYS
                Row(
                    Modifier.fillMaxWidth().clickable { editing = false; vm.detail.value = !detail }.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (byMonth) "Ajouter le détail mois par mois" else "Ajouter le détail jour par jour", fontWeight = FontWeight.Medium)
                        Text(
                            "POS, agents et compense de chaque ${if (byMonth) "mois" else "jour"}, sous le résumé",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = detail, onCheckedChange = { editing = false; vm.detail.value = it })
                }
            }

            val s = st ?: return@Column

            if (s.pendingReview > 0) {
                InfoCard(Modifier.padding(vertical = 8.dp).clickable(onClick = onOpenReview), warning = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${Formats.plural(s.pendingReview, "SMS non reconnu", "SMS non reconnus")} ${if (s.range.isSingleDay) "ce jour-là" else "sur la période"}",
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text("Ils ne sont pas dans le rapport. Touchez pour vérifier.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (s.toClassify.isNotEmpty()) {
                InfoCard(Modifier.padding(vertical = 8.dp), warning = true) {
                    Text(
                        "${Formats.plural(s.toClassify.size, "numéro à classer", "numéros à classer")}",
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Indiquez POS (cabine), Agent (dépôt / retrait) ou Caisse (non compté). " +
                            "Les prochaines opérations avec ce numéro iront directement dans la bonne rubrique. " +
                            "En cas d'erreur, corrigez dans « Numéros classés » plus bas.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    s.toClassify.forEach { (phone, name) ->
                        Text(
                            listOfNotNull(name?.takeIf { it.isNotBlank() }, Formats.prettyPhone(phone)).joinToString(" · "),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        CategoryChooser(null) { c -> vm.classify(phone, c) }
                    }
                }
            }

            if (s.classified.isNotEmpty()) ClassifiedNumbers(s.classified, s.range.isSingleDay) { phone, c ->
                vm.classify(phone, c)
                ctx.toast(if (c == null) "Classement retiré : le numéro est à classer" else "Enregistré : ${c.label}")
            }

            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("Envoyé", Formats.amount(s.summary.total), Modifier.weight(1f))
                StatTile("Envois", "${s.summary.count}", Modifier.weight(0.6f))
                if (s.summary.received.count > 0) {
                    StatTile("Compense", Formats.amount(s.summary.received.total), Modifier.weight(1f))
                }
            }
            if (s.summary.failed > 0) {
                Text(
                    "${Formats.plural(s.summary.failed, "envoi échoué", "envois échoués")} (non comptés)",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            if (editing) {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 300.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(20.dp),
                )
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        vm.saveDraft(editText)
                        editing = false
                        ctx.toast("Modifications enregistrées")
                    }) {
                        Icon(Icons.Filled.Check, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Valider")
                    }
                    OutlinedButton(onClick = { editing = false }) { Text("Annuler") }
                }
            } else {
                InfoCard {
                    SelectionContainer {
                        // Affichage seulement : espaces insécables pour qu'un montant ne soit jamais coupé en fin de ligne.
                        Text(unbreakableAmounts(s.text), style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp))
                    }
                }
                if (s.draft != null) {
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Texte modifié à la main." + if (s.draft != s.generated) " L'historique a peut-être changé depuis." else "",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.discardDraft() }) {
                            Icon(Icons.Filled.Refresh, null)
                            Spacer(Modifier.width(4.dp))
                            Text("Régénérer")
                        }
                    }
                }
                Button(
                    onClick = {
                        com.ravito.app.telemetry.Telemetry.count(ctx, com.ravito.app.telemetry.Telemetry.SHARES)
                        shareToWhatsApp(ctx, s.text)
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).height(56.dp),
                ) {
                    Icon(Icons.Filled.Share, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Partager sur WhatsApp")
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (com.ravito.app.ui.components.rememberFeature("edit_report")) FilledTonalButton(onClick = { editText = s.text; editing = true }, modifier = Modifier.weight(1f).height(50.dp)) {
                        Icon(Icons.Filled.Edit, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Modifier")
                    }
                    FilledTonalButton(onClick = {
                        com.ravito.app.telemetry.Telemetry.count(ctx, com.ravito.app.telemetry.Telemetry.COPIES)
                        copyToClipboard(ctx, s.text); ctx.toast("Rapport copié")
                    }, modifier = Modifier.weight(1f).height(50.dp)) {
                        Text("Copier")
                    }
                }
            }
            }
        }
    }

    if (showDate) {
        DatePickDialog(notAfterToday(range.to), onPick = { editing = false; vm.pickDate(it) }, onDismiss = { showDate = false })
    }
    pickEnd?.let { end ->
        DatePickDialog(
            if (end == "from") range.from else range.to,
            onPick = { d -> editing = false; if (end == "from") vm.setCustom(d, range.to) else vm.setCustom(range.from, d) },
            onDismiss = { pickEnd = null },
        )
    }
}

/**
 * Numéros du jour déjà classés : on peut corriger une erreur (Modifier) ou retirer le classement.
 * Le classement vaut pour toutes les dates : le rapport se recalcule aussitôt.
 */
@Composable
private fun ClassifiedNumbers(list: List<Triple<String, String?, Category>>, singleDay: Boolean, onChange: (String, Category?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    InfoCard(Modifier.padding(vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open; editing = null },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("${Formats.plural(list.size, "numéro classé", "numéros classés")} ${if (singleDay) "ce jour" else "sur la période"}", fontWeight = FontWeight.SemiBold)
                Text("Une erreur de POS / Agent / Caisse ? Touchez pour corriger.", style = MaterialTheme.typography.bodySmall)
            }
            Text(if (open) "Fermer" else "Voir", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        if (open) list.forEach { (phone, name, cat) ->
            HorizontalDivider(Modifier.padding(top = 10.dp))
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        listOfNotNull(name?.takeIf { it.isNotBlank() }, Formats.prettyPhone(phone)).joinToString(" · "),
                        fontWeight = FontWeight.Medium,
                    )
                    Text(cat.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                if (editing == phone) {
                    TextButton(onClick = { editing = null }) { Text("Fermer") }
                } else {
                    TextButton(onClick = { editing = phone }) { Text("Modifier") }
                    TextButton(onClick = { onChange(phone, null) }) { Text("Retirer", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (editing == phone) {
                Text("Choisissez la bonne rubrique :", style = MaterialTheme.typography.bodySmall)
                CategoryChooser(cat) { c ->
                    if (c != null && c != cat) onChange(phone, c)
                    editing = null
                }
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

private val thousands = Regex("(\\d) (?=\\d{3}\\b)")
private val currency = Regex("(\\d) F\\b")

/** « 200 000 F » reste sur une ligne à l'écran (le texte copié ou partagé n'est pas modifié). */
private fun unbreakableAmounts(text: String): String =
    currency.replace(thousands.replace(text, "$1 "), "$1 F")
