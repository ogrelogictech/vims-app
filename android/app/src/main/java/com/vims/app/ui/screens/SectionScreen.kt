package com.vims.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.vims.app.data.AirQualityDef
import com.vims.app.data.ChecklistEngine
import com.vims.app.data.CountChoice
import com.vims.app.data.ItemDef
import com.vims.app.data.SectionAnswers
import com.vims.app.data.sectionTitle
import com.vims.app.ui.AppViewModel
import com.vims.app.ui.PhotosR
import com.vims.app.ui.SectionsR
import com.vims.app.ui.ReportR
import com.vims.app.ui.SummaryR
import com.vims.app.ui.components.BtnKind
import com.vims.app.ui.components.BtnRow
import com.vims.app.ui.components.HdrAction
import com.vims.app.ui.components.Lbl
import com.vims.app.ui.components.MultiChips
import com.vims.app.ui.components.PickerField
import com.vims.app.ui.components.Seg
import com.vims.app.ui.components.SingleChips
import com.vims.app.ui.components.VBtn
import com.vims.app.ui.components.VChip
import com.vims.app.ui.components.VInput
import com.vims.app.ui.components.VScreen
import com.vims.app.ui.components.vCard
import com.vims.app.ui.openSection
import com.vims.app.ui.theme.T
import com.vims.app.ui.theme.V
import com.vims.app.ui.theme.VIcons
import com.vims.app.util.Checks
import com.vims.app.util.Filters
import com.vims.app.util.Limits
import com.vims.app.util.Fmt

/** Returns to the Sections overview if it is on the back stack, otherwise opens it. */
fun NavHostController.toSections(inspId: String) { if (!popBackStack<SectionsR>(inclusive = false)) navigate(SectionsR(inspId)) }

@Composable
fun ModeTile(depth: String, form: String? = null, formLabel: String? = null, notes: Boolean = false) {
    val (label, bg) = when {
        notes -> "Optional" to V.ink3
        form != null -> (formLabel ?: form) to V.brand
        depth == "high" -> "High Detail checklist" to V.brand
        depth == "fast" -> "Fast Entry checklist" to V.signalDeep
        else -> "Standard checklist" to V.ink3
    }
    val hint = when {
        notes -> "Write any recommendations. Only filled lines print, numbered, before the Summary. Same on every checklist depth."
        form == "texas" -> "Mark each item I / NI / NP / D and add comments. Same on every checklist depth."
        form != null -> "Complete every line of the form. Same on every checklist depth."
        depth == "fast" -> "Overall condition and notes — no line-by-line. Change depth in Settings."
        else -> "Tap what applies, scroll to the next line — saves in one go."
    }
    // Team QA Oct 22: a long form badge ("Uniform Mitigation Verification Inspection Form") squeezed the hint into a one-word
    // column. The hint now sits beside the badge only while the badge takes at most half the row; otherwise it goes below it.
    BadgeAndHint(
        Modifier.padding(bottom = 14.dp).fillMaxWidth().vCard(12.dp).padding(horizontal = 13.dp, vertical = 11.dp),
        badge = { Text(label, style = T.ui(12.sp, FontWeight.Bold, Color.White, lineHeight = 15.sp), modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 11.dp, vertical = 5.dp)) },
        hint = { Text(hint, style = T.ui(11.5.sp, color = V.ink3, lineHeight = 15.sp)) },
    )
}

/** Badge + hint in one row while the badge fits in half the width (both centered vertically), else stacked (hint full width). */
@Composable
private fun BadgeAndHint(modifier: Modifier, badge: @Composable () -> Unit, hint: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(contents = listOf(badge, hint), modifier = modifier) { (b, h), c ->
        val gap = 10.dp.roundToPx()
        val bp = b.first().measure(c.copy(minWidth = 0, minHeight = 0))
        val side = bp.width <= c.maxWidth / 2
        val hp = h.first().measure(c.copy(minWidth = 0, minHeight = 0, maxWidth = if (side) (c.maxWidth - bp.width - gap).coerceAtLeast(0) else c.maxWidth))
        val w = c.maxWidth
        if (side) {
            val ht = maxOf(bp.height, hp.height)
            layout(w, ht) { bp.place(0, (ht - bp.height) / 2); hp.place(bp.width + gap, (ht - hp.height) / 2) }
        } else {
            val gapV = 8.dp.roundToPx()
            layout(w, bp.height + gapV + hp.height) { bp.place(0, 0); hp.place(0, bp.height + gapV) }
        }
    }
}

@Composable
fun LiHead(text: String) {
    Row(
        Modifier.padding(top = 8.dp, bottom = 11.dp).fillMaxWidth().shadow(6.dp, RoundedCornerShape(11.dp), ambientColor = V.brand, spotColor = V.brand)
            .clip(RoundedCornerShape(11.dp)).background(V.hdr).padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(VIcons.list, null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size(17.dp))
        Text(text, style = T.display(14.sp, FontWeight.Bold, Color.White))
    }
}

@Composable
fun LiCard(q: String, note: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.padding(bottom = 11.dp).fillMaxWidth().vCard().padding(horizontal = 15.dp, vertical = 14.dp)) {
        val n = note?.trim().orEmpty()
        Text(q, style = T.ui(14.5.sp, FontWeight.SemiBold, V.ink), modifier = Modifier.padding(bottom = if (n.isEmpty()) 11.dp else 3.dp))
        // Data v1.29 `note` (client Dec 2, moisture readings): a small muted help line under the question, above the input.
        if (n.isNotEmpty()) Text(n, style = T.ui(12.5.sp, color = V.ink3, lineHeight = 17.sp), modifier = Modifier.padding(bottom = 10.dp))
        content()
    }
}

@Composable
fun SectionScreen(vm: AppViewModel, nav: NavHostController, inspId: String, name: String) {
    val all by vm.inspections.collectAsState()
    val b = all[inspId] ?: run { MissingInspection(vm, nav); return }
    val def = vm.sectionDef(inspId, name)
    // Picture pages (photosOnly) open straight to the photo screen.
    if (def?.photosOnly == true) { PhotosScreen(vm, nav, inspId, name); return }
    val depth = ChecklistEngine.effectiveDepth(def, b.inspection.selections.depth)
    val a = b.answers[name] ?: SectionAnswers()
    val ctx = LocalContext.current
    var drawer by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val allKeyed = remember(def, depth) { if (def == null) emptyList() else ChecklistEngine.keyed(ChecklistEngine.itemsFor(def, depth)) }
    // Data v1.8 `visibleIf`: e.g. "Sample 2 location" shows once "Samples taken" is 2 or more; hidden items aren't validated or printed.
    val keyed = ChecklistEngine.visibleKeyed(allKeyed, a)
    val detail = def != null && ChecklistEngine.showDetailInput(def, depth)
    val actionPrefix = (def?.airQuality ?: AirQualityDef()).actionPrefix
    // Data v1.14 `notes` (Planned Maintenance Recommendations): optional text lines only — no Overall condition, photos or Concerns.
    val notes = def?.notes == true
    fun edit(f: (SectionAnswers) -> SectionAnswers) = vm.editSection(inspId, name, f)
    // Data v1.9 `prefill`: owner / inspector fields start with the inspection's values on first open.
    androidx.compose.runtime.LaunchedEffect(inspId, name) { vm.prefillSection(inspId, name) }
    // Choosing "Concerns" / "Concern" on an item opens the Flag-a-finding sheet for that item (client request Oct 9).
    var concernItem by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = concernItem != null) { concernItem = null }

    VScreen(
        sectionTitle(name), b.inspection.selections.street, net(vm), backAction(nav),
        listOfNotNull(HdrAction(VIcons.camera, "Photos") { nav.navigate(PhotosR(inspId, name)) }.takeIf { !notes }, HdrAction(VIcons.list, "Sections") { drawer = true }, homeAction(nav)),
        scroll = false,
        overlay = {
            SectionsDrawer(drawer, b, name, onClose = { drawer = false }, onLink = { drawer = false; nav.openLink(it, inspId) }, onSection = { drawer = false; nav.openSection(inspId, it) })
            // Cancel only closes it (the option stays selected); Add saves a finding for this section whose custom comment is
            // "<item>: <description>" (or "<item>") and whose quick comment is the one picked, if any.
            val item = concernItem
            // Client Nov 30: an item that already has a Concern finding updates it (category and note shown), never adds a second one.
            val existing = item?.let { q -> b.findings.lastOrNull { it.photoId == null && it.section == name && it.item == q } }
            FindingSheet(
                visible = item != null, vm = vm,
                initialText = existing?.let { f -> (f.custom ?: f.text).removePrefix(item.orEmpty()).removePrefix(":").trim() }.orEmpty(),
                initialQuick = existing?.quick.orEmpty(),
                title = "Concern: ${item.orEmpty()}",
                subtitle = if (existing == null) "Describe the concern for this item and pick a category. It's added to the summary and the report automatically."
                    else "This item's finding is Category ${existing.cat}. Pick its category and note; the summary and the report follow.",
                onCancel = { concernItem = null },
                onAdd = { cat, custom, quick -> if (item != null) vm.addFinding(inspId, cat, custom, quick, name, null, item = item); concernItem = null },
                initialCat = existing?.cat ?: 2, addLabel = if (existing == null) "Add finding" else "Update finding",
            )
        },
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 34.dp)) {
            item(key = "mode") { ModeTile(depth, def?.form, def?.form?.let { vm.config.formLabels[it] }, notes) }
            if (depth == "fast") {
                val quick = def?.items.orEmpty().filter { it.q != null && it.visibleIf == null }.map { it.q!! }.distinct()
                if (quick.isNotEmpty()) item(key = "present") {
                    Column {
                        Lbl("Items reviewed", first = true)
                        MultiChips(quick, a.present, { q -> edit { it.copy(present = if (q in it.present) it.present - q else it.present + q) } })
                    }
                }
            } else {
                itemsIndexed(keyed, key = { i, p -> p.first ?: "h$i" }) { _, (key, it) ->
                    if (key == null) LiHead(it.header.orEmpty())
                    else if (notes) NotesLineCard(key, it, a, ::edit)
                    else ItemCard(key, it, a, detail, ctx, actionPrefix, b.inspection.selections.counts, ::edit) { q -> concernItem = q }
                }
            }
            item(key = "overall") {
                Column {
                    if (def?.form == null && !notes) {
                        Lbl("Overall condition", first = depth != "fast" && keyed.isEmpty())
                        Seg(vm.config.overallCondition, a.overall ?: vm.config.overallConditionDefault, { v -> edit { it.copy(overall = v.orEmpty()) } })
                    }
                    // A notes section prints only its numbered lines, so it has no separate Comments box (nothing typed is left unprinted).
                    if (!notes) {
                        Lbl("Comments")
                        VInput(a.comments, { v -> edit { it.copy(comments = v) } }, placeholder = "Notes for this section…", multiline = true, filter = { Filters.base(it, 4000, multiline = true) })
                    }
                    val save: () -> Unit = { vm.saveSection(inspId, name); vm.toast("Section saved"); nav.toSections(inspId) }
                    if (notes) VBtn("Save", save, Modifier.padding(top = 12.dp), BtnKind.Ghost, VIcons.check)
                    else BtnRow {
                        VBtn("Photos", { nav.navigate(PhotosR(inspId, name)) }, Modifier.weight(1f), BtnKind.Ghost, VIcons.camera)
                        VBtn("Save", save, Modifier.weight(1f), BtnKind.Ghost, VIcons.check)
                    }
                    VBtn("Save & next section", {
                        vm.saveSection(inspId, name)
                        val next = vm.nextSection(inspId, name)
                        if (next != null) { vm.toast("Saved — next: ${sectionTitle(next)}"); nav.openSection(inspId, next) }
                        else { vm.toast("Saved — last section"); if (b.inspection.hasSummary) nav.navigate(SummaryR(inspId)) else nav.navigate(ReportR(inspId)) }
                    }, Modifier.padding(top = 10.dp), icon = VIcons.checkNext)
                }
            }
        }
    }
}

@Composable
private fun ItemCard(key: String, it: ItemDef, a: SectionAnswers, detail: Boolean, ctx: android.content.Context, actionPrefix: String, counts: Map<String, Int>, edit: ((SectionAnswers) -> SectionAnswers) -> Unit, onConcern: (String) -> Unit) {
    if (it.isAirReading) { AirReadingCard(key, it, a, actionPrefix, edit); return }
    if (it.isCountChoice) { CountChoiceCard(key, it, a, edit); return }
    val q = it.q.orEmpty()
    val input = a.inputs[key].orEmpty()
    val setInput: (String) -> Unit = { v -> edit { s -> s.copy(inputs = s.inputs + (key to v)) } }
    LiCard(q, it.note) {
        when (it.type) {
            // Data v1.12 `optionsFromCount`: Bathroom No. / Bedroom No. offer 1..n for this inspection's room count (live, so
            // a count changed later in Inspection info is followed); `defaultFromRoomNumber` pre-answers it (AppViewModel.prefillSection).
            "single" -> SingleChips(ChecklistEngine.choiceOptions(it, counts, a.values[key].orEmpty()), a.values[key]?.firstOrNull(), { v ->
                edit { s -> s.copy(values = s.values + (key to listOfNotNull(v))) }
                // Selecting (not deselecting) Concern(s) asks for the concern; deselecting never deletes a finding.
                if (v != null && v != a.values[key]?.firstOrNull() && isConcern(v)) onConcern(q)
            }, warn = it::warns)
            "multi" -> MultiChips(ChecklistEngine.choiceOptions(it, counts, a.values[key].orEmpty()), a.values[key].orEmpty(), { o ->
                val on = o !in a.values[key].orEmpty()
                edit { s -> val cur = s.values[key].orEmpty(); s.copy(values = s.values + (key to if (o in cur) cur - o else cur + o)) }
                if (on && isConcern(o)) onConcern(q)
            }, warn = it::warns)
            "date" -> PickerField(if (input.isBlank()) "" else Fmt.date(input), "Select date", VIcons.calendar, { pickDate(ctx, input, onPick = setInput) })
            "time" -> PickerField(if (input.isBlank()) "" else Fmt.time(input), "Select time", VIcons.clock, { pickTime(ctx, input, setInput) })
            else -> {
                // `num` items (team QA Oct 22): limits enforced while typing — `integer: true` = number pad, whole numbers only;
                // otherwise decimal keypad with at most 2 decimals (`decimals: n` overrides, Radon level 1). A value above the max
                // (room counts like "Number of kitchens" 20, Septic "System number" 99, everything else 99,999) isn't accepted;
                // an older answer that breaks a rule shows the error inline. Text items stay free text.
                val num = it.type == "num"
                val max = Limits.checklistMax(q)
                val numErr = if (num) Checks.upTo(input, max, Limits.checklistMin(q), integer = it.integer == true, decimals = it.numDecimals) else null
                VInput(input, setInput, placeholder = it.placeholder ?: "Enter a value",
                    keyboard = if (!num) KeyboardType.Text else if (it.numDecimals == 0) KeyboardType.Number else KeyboardType.Decimal,
                    filter = if (num) { v -> Filters.number(v, it.numDecimals, max) } else { v -> Filters.base(v, 500) }, error = numErr,
                    wholeNumberMax = if (num && it.numDecimals == 0) max else null)
            }
        }
        if (detail && it.isChoice) {
            VInput(input, setInput, Modifier.padding(top = 9.dp), placeholder = "Detail / measurement (optional)", minHeight = 44.dp, textSize = 13f)
        }
    }
}

/**
 * Indoor Air Quality reading (data v1.7 `airReading`): optional "Level (<unit>)" on the decimal keypad + 1–6 rating chips
 * (tap again to deselect), then the reference levels and the corrective action in small text (prototype `it.t==='air'`).
 * Stored under the item key: rating in `values`, level in `inputs` (see SectionAnswers).
 */
@Composable
private fun AirReadingCard(key: String, it: ItemDef, a: SectionAnswers, actionPrefix: String, edit: ((SectionAnswers) -> SectionAnswers) -> Unit) {
    val level = a.inputs[key].orEmpty()
    val unit = it.unit.orEmpty()
    LiCard(it.q.orEmpty(), it.note) {
        VInput(level, { v -> edit { s -> s.copy(inputs = s.inputs + (key to v)) } },
            placeholder = if (unit.isBlank()) "Level measured" else "Level ($unit)", keyboard = KeyboardType.Decimal,
            filter = { v -> Filters.number(v, it.numDecimals, Limits.CHECKLIST_NUM) }, error = Checks.level(level), imeAction = ImeAction.Done)
        SingleChips(it.options.orEmpty().ifEmpty { (1..6).map { n -> "$n" } }, a.airRating(key), { v ->
            edit { s -> s.copy(values = s.values + (key to listOfNotNull(v))) }
        }, modifier = Modifier.padding(top = 10.dp))
        val ref = it.reference.orEmpty().trim()
        val act = it.action.orEmpty().trim()
        if (ref.isNotEmpty() || act.isNotEmpty()) {
            Text(listOfNotNull(ref.ifEmpty { null }, act.ifEmpty { null }?.let { x -> actionPrefix + x }).joinToString("\n"),
                style = T.ui(11.5.sp, color = V.ink3, lineHeight = 16.sp), modifier = Modifier.padding(top = 9.dp))
        }
    }
}

/**
 * Data v1.13 `countChoice` (client Oct 30 mockups, combined Receptacles): the options without a count (None) on the first row;
 * each count option on its own row — its button on the left, its "# of receptacles" box on the right (number pad, whole numbers
 * 0–999, optional, "Whole numbers only" like `integer` fields). None clears the others and every count; GFCI and Standard
 * toggle and combine; deselecting one clears its count; typing a count above 0 selects its option ([CountChoice]).
 */
@Composable
private fun CountChoiceCard(key: String, it: ItemDef, a: SectionAnswers, edit: ((SectionAnswers) -> SectionAnswers) -> Unit) {
    val sel = a.countSelected(key)
    val counts = a.counts(key)
    val opts = it.options.orEmpty()
    val plain = opts.filter { o -> !it.hasCount(o) }
    LiCard(it.q.orEmpty(), it.note) {
        if (plain.isNotEmpty()) MultiChips(plain, sel, { o -> edit { s -> CountChoice.tap(s, key, it, o) } })
        opts.filter { o -> it.hasCount(o) }.forEach { o ->
            Row(Modifier.padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VChip(o, o in sel, { edit { s -> CountChoice.tap(s, key, it, o) } }, Modifier.widthIn(min = 112.dp))
                VInput(counts[o]?.toString().orEmpty(), { v -> edit { s -> CountChoice.setCount(s, key, it, o, v) } }, Modifier.weight(1f),
                    placeholder = it.countPlaceholder ?: "#", keyboard = KeyboardType.Number, imeAction = ImeAction.Done,
                    wholeNumberMax = ItemDef.COUNT_MAX, contentDescription = CountChoice.fieldDescription(it, o))
            }
        }
    }
}

/**
 * Data v1.14 `notes` line (Planned Maintenance Recommendations): optional free text up to the item's `maxLength` (300), on one
 * paragraph (a typed line break becomes a space). The field grows to show the whole entry; a counter appears near the limit.
 */
@Composable
private fun NotesLineCard(key: String, it: ItemDef, a: SectionAnswers, edit: ((SectionAnswers) -> SectionAnswers) -> Unit) {
    val max = (it.maxLength ?: Limits.NOTES_LINE).coerceIn(1, 4000)
    val v = a.inputs[key].orEmpty()
    LiCard(it.q.orEmpty(), it.note) {
        VInput(v, { t -> edit { s -> s.copy(inputs = s.inputs + (key to t)) } }, placeholder = it.placeholder ?: "Optional",
            multiline = true, minHeight = 48.dp, filter = { t -> Filters.base(t, max) }, contentDescription = it.q)
        if (v.length >= max - 40) Text("${v.length} / $max characters", style = T.mono(10.5.sp, color = if (v.length >= max) V.c1 else V.ink3),
            modifier = Modifier.padding(top = 6.dp).fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

/** Standard / High Detail "Concerns" / "Concern" option (opens the concern finding sheet). */
private fun isConcern(option: String) = option.trim().matches(Regex("Concerns?", RegexOption.IGNORE_CASE))
