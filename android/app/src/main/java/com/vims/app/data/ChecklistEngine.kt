package com.vims.app.data

/**
 * Checklist logic, driven entirely by vims-checklists.json (+ admin edits):
 *  - effective section definitions (shared JSON with admin overrides and custom sections applied)
 *  - checklist generation from wizard selections (mirrors buildGroups() in the prototype via `checklistBuilder`)
 *  - depth rules (which items / photo categories a section shows at High Detail / Standard / Fast Entry)
 */
class ChecklistEngine(val config: ChecklistConfig, val edits: ChecklistEdits) {

    /** Admin groups (Manage checklist): shared sectionGroups + admin-added custom sections. */
    val adminGroups: List<Pair<String, List<String>>> by lazy {
        config.sectionGroups.map { g -> g.group to (g.sections + edits.custom.filter { it.group == g.group }.map { it.def.name }) }
    }

    /** Client Oct 28: a section the company added in Manage checklist (not part of the VIMS checklist). */
    fun isCustom(name: String): Boolean = edits.custom.any { it.def.name == name }

    /** Client Oct 28 ("Edited" tag): a VIMS section whose items the company changed (renamed / added / removed / reordered). */
    fun isEdited(name: String): Boolean {
        val shared = config.section(name) ?: return false
        val o = edits.overrides[shared.name] ?: return false
        return (o.items != null && o.items != shared.items) || (o.itemsHigh != null && o.itemsHigh != (shared.itemsHigh ?: shared.items))
    }

    /** Anything to restore: an edited VIMS section or a company-added section. */
    val hasCompanyEdits: Boolean get() = edits.custom.isNotEmpty() || edits.overrides.keys.any { isEdited(it) }

    fun def(name: String): SectionDef? {
        val base = baseName(name)
        edits.custom.firstOrNull { it.def.name == name || it.def.name == base }?.let { return it.def }
        val shared = config.section(name) ?: config.section(base) ?: return null
        val o = edits.overrides[shared.name] ?: return shared
        return shared.copy(items = o.items ?: shared.items, itemsHigh = o.itemsHigh ?: shared.itemsHigh)
    }

    /** Builds the section list for an inspection from the wizard selections. */
    fun buildGroups(sel: WizardSelections): List<BuiltGroup> {
        val cb = config.checklistBuilder
        // Data v1.10 (client Oct 25, `wizard.areasLockedTypes`): the locked step-3 areas (exterior / interior rooms / utility
        // options) never add sections for these types, whatever was chosen before switching the type (the choices are kept).
        val eff = if (config.wizard.areasLocked(sel.inspType)) sel.copy(exterior = emptyList(), rooms = emptyList(), utilOpt = emptyList()) else sel
        // Phase / form layouts (`checklistBuilder.phaseTypes`) are read like the standard layout: fixed `sections`, and the
        // `optional` / `order` / `always` / `then` / `sub` forms — Tests Only (v1.10) = Inspection Info + the tests chosen in
        // step 4 (`optional: "testOptions"`, + admin-added Testing sections) + Summary.
        val phase = cb.phaseTypes[sel.inspType]
        return (phase ?: cb.standardLayout).map { g ->
            when {
                g.link != null -> BuiltGroup(g.heading, g.icon ?: iconFor(g), g.link)
                else -> {
                    val secs = resolve(g, eff) + customFor(g.heading)
                    val sub = g.sub?.let { s -> BuiltGroup(s.heading, s.icon, null, resolve(s, eff) + customFor(s.heading)) }
                    BuiltGroup(g.heading, g.icon ?: if (phase != null) iconFor(g) else null, null, secs, sub)
                }
            }
        }
    }

    private fun resolve(g: LayoutGroupDef, sel: WizardSelections): List<String> {
        val out = mutableListOf<String>()
        g.sections?.let { out += it.flatMap { t -> expand(t, sel) } }
        g.always?.let { out += it.flatMap { t -> expand(t, sel) } }
        g.order?.let { out += it.flatMap { t -> expand(t, sel) } }
        g.optional?.let { key ->
            // Client Nov 4 (`checklistBuilder._wizardVsChecklistOrder`): only the wizard's chips moved. `checklistOrder` keeps the checklist
            // and report order, so Chimney stays first among the optional Property Exterior sections, whether it was saved under
            // exterior (before v1.19.0) or utilOpt, and Testing keeps its order, also for Tests Only (its layout still names testOptions).
            val order = config.checklistBuilder.checklistOrder
            val chimney = sel.utilOpt.filter { it == WizardSelections.CHIMNEY }
            val (options, chosen) = when (key) {
                "checklistOrder.exterior", "exteriorOptions" -> order.exterior to sel.exterior + chimney
                "checklistOrder.utility", "utilityOptions" -> order.utility to sel.utilOpt
                "checklistOrder.tests", "testOptions" -> order.tests to sel.tests
                "roomOptions" -> config.wizard.roomOptions to sel.rooms
                else -> emptyList<String>() to emptyList()
            }
            out += options.filter { it in chosen }
        }
        g.then?.let { out += it.flatMap { t -> expand(t, sel) } }
        return out
    }

    /**
     * One layout token (`checklistBuilder._notes`): "Name?" = when selected in step 3; "Name×key" = "Name 1".."Name n";
     * client Nov 6, "Name×key!" = "Name", "Name 2".."Name n" (one = the plain name, so saved answers don't move);
     * "Name×key#" = "Name #2".."Name #n" only (one adds nothing).
     */
    private fun expand(token: String, sel: WizardSelections): List<String> = when {
        token.endsWith("?") -> token.dropLast(1).let { if (it in sel.rooms) listOf(it) else emptyList() }
        token.contains("×") -> {
            val base = token.substringBefore("×")
            val spec = token.substringAfter("×")
            when {
                spec.endsWith("!") -> (1..sel.count(spec.dropLast(1))).map { if (it == 1) base else "$base $it" }
                spec.endsWith("#") -> (2..sel.count(spec.dropLast(1))).map { "$base #$it" }
                else -> (1..sel.count(spec)).map { "$base $it" }
            }
        }
        else -> listOf(token)
    }

    /** Admin-added sections are appended to the end of their group (Exterior, Interior, Utility, Testing). */
    private fun customFor(heading: String): List<String> {
        val group = when (heading) {
            "Property Exterior" -> "Exterior"
            "Property Interior" -> "Interior"
            "Utility & Function" -> "Utility"
            "Testing" -> "Testing"
            else -> return emptyList()
        }
        return edits.custom.filter { it.group == group }.map { it.def.name }
    }

    private fun iconFor(g: LayoutGroupDef): String = when (g.link) {
        "inspectionInfo" -> "info"
        "summary" -> "list"
        else -> "list"
    }

    /** Snapshot of the definitions an inspection uses (so later admin edits only affect new inspections). */
    fun snapshot(groups: List<BuiltGroup>, existing: Map<String, SectionDef> = emptyMap()): Map<String, SectionDef> {
        val out = existing.toMutableMap()
        // A company's own section is keyed by its full name, also when that ends like a copy ("Pool #2"), see [savedDef].
        groups.flatMap { it.leaves }.map { if (isCustom(it)) it else baseName(it) }.distinct().forEach { b ->
            if (b !in out) def(b)?.let { out[b] = it }
        }
        return out
    }

    fun defaultSelections(defaultDepth: String): WizardSelections {
        val w = config.wizard
        val d = w.defaults
        val chips = mutableMapOf<String, String>()
        // Every chips field with a default except depth (tracked separately as an id: high / standard / fast).
        (w.step1 + w.step2).filter { it.kind == "chips" && it.id != "wdepth" }.forEach { f -> f.default?.let { chips[f.label] = it } }
        return WizardSelections(
            chips = chips,
            // Data v1.9.1 (team QA Oct 22): no type preselected — Type of inspection is required on step 1.
            inspType = d.inspType.orEmpty(),
            structure = d.structure,
            depth = defaultDepth,
            counts = mapOf("bedrooms" to d.bedrooms, "bathrooms" to d.bathrooms, "hallways" to d.hallways, WizardSelections.KITCHENS to d.kitchens,
                "hvacUnits" to d.hvacUnits, "waterHeaters" to d.waterHeaters, "electricalPanels" to d.electricalPanels),
            rooms = d.rooms.filter { it.value > 0 }.keys.toList(),
            exterior = d.exterior.filter { it.value > 0 }.keys.toList(),
            utilOpt = d.utilOpt.filter { it.value > 0 }.keys.toList(),
            tests = d.tests.filter { it.value > 0 }.keys.toList(),
            component = w.componentOptions.take(1),
            unitMix = w.unitMixDefault,
        )
    }

    companion object {
        /**
         * Brings an inspection's checklist snapshot up to the current data where only the way an answer is ENTERED changed
         * (iOS reads the live data), matched by section + question:
         *  - v1.7.1: free-text inspection-day fields became date / time pickers (IAQ Date / Time, Termite, Wind Mitigation);
         *  - v1.9.1 (team QA Oct 22): text → `num` (Radon "Measured level (pCi/L)" 1 decimal, Septic "System number" whole
         *    number) and the `integer` / `decimals` limits of `num` items; Meth Test (High Detail) "Test date and time" + "AM/PM"
         *    became "Test date" (date) + "Test time" (time) — answers are moved over by [upgradeAnswers].
         * Nothing else in the snapshot changes; an answer typed earlier still shows and prints as typed.
         */
        fun upgradePickers(defs: Map<String, SectionDef>, current: List<SectionDef>, noMerge: Set<String> = emptySet(),
                           legacy: Map<String, SectionDef> = emptyMap()): Map<String, SectionDef> {
            if (defs.isEmpty()) return defs
            val byName = current.associateBy { it.name }
            var changed = false
            val out = defs.mapValues { (name, d) ->
                val live = byName[name] ?: return@mapValues d
                // Data v1.13 (client Oct 30): a saved list from before the combined Receptacles item (it still has the items a
                // countChoice `replaces`) is brought up to date against the frozen v1.12.0 list of that section instead — exactly
                // what v0.24.0 showed (Oct 29 count fields, "Non GFCI"), so nothing typed then is hidden. It never gets the new item.
                val old = legacy[name]
                val cur = if (old == null) live else live.copy(
                    items = old.items.takeIf { it.isNotEmpty() && hasReplacedItems(d.items, live.items) } ?: live.items,
                    itemsHigh = old.itemsHigh?.takeIf { d.itemsHigh != null && live.itemsHigh != null && hasReplacedItems(d.itemsHigh, live.itemsHigh) } ?: live.itemsHigh)
                fun byQ(l: List<ItemDef>) = l.filter { it.q != null }.groupBy { it.q!! }.mapValues { it.value.first() }
                val now = byQ(cur.items + cur.itemsHigh.orEmpty())
                // Client Nov 30 (data v1.28.0): a High Detail line matches the High Detail copy first — Radon's "Measured level"
                // is 2 decimals at High Detail and 1 at Standard, and a High Detail snapshot must take the High Detail limit.
                val nowHigh = byQ(cur.itemsHigh.orEmpty() + cur.items)
                // Data v1.12 (client Oct 29): renamed items (`renamedFrom`) take their new label, items gain the
                // `optionsFromCount` / `defaultFromRoomNumber` flags, and single / multi items whose options only grew
                // (Exterior Walls "Water Pressure rating" + High) get the new options — not in company-edited sections.
                val opts = name !in noMerge
                var u = d.copy(items = upItems(carry(d.items, cur.items + cur.itemsHigh.orEmpty(), opts), now),
                    itemsHigh = d.itemsHigh?.let { upItems(carry(it, cur.itemsHigh.orEmpty() + cur.items, opts), nowHigh) })
                // Client Oct 25 (shower pan items): questions ADDED to a section since the snapshot was taken join it, in data
                // order, answers untouched. Only for purely additive changes (every saved line is still in the current data) of
                // sections the company admin hasn't edited ([noMerge]); restructured sections (e.g. Termite / Wind Mitigation
                // before their v1.9 forms) keep their saved checklist exactly.
                if (name !in noMerge) u = u.copy(items = mergeAdded(u.items, cur.items),
                    itemsHigh = u.itemsHigh?.let { h -> cur.itemsHigh?.let { mergeAdded(h, it) } ?: h })
                // Data v1.8 section fields that only affect display / print (never the saved answers): the display title,
                // the report note, and photo categories added later (Meth Test "Cartridge Result") — so older snapshots get them too.
                if (u.title == null && cur.title != null) u = u.copy(title = cur.title)
                if (u.reportNote == null && cur.reportNote != null) u = u.copy(reportNote = cur.reportNote)
                u = u.copy(photoCategories = mergeCats(u.photoCategories, cur.photoCategories),
                    photoCategoriesHigh = u.photoCategoriesHigh?.let { h -> cur.photoCategoriesHigh?.let { mergeCats(h, it) } ?: h })
                if (u != d) changed = true
                u
            }
            return if (changed) out else defs
        }

        /**
         * Data v1.14 (client Oct 30): a section group of the standard layout made only of `notes` sections ("Planned Maintenance"
         * → "Planned Maintenance Recommendations") is added to an inspection built before it, so every not-yet-reported
         * standard-layout inspection gets the blank section in its layout position (right before Summary). Only the layout and
         * the checklist snapshot change: the new group is inserted, its sections' definitions ([def], with the company's edits)
         * join [defs]; every other group, saved definition and answer stays exactly as stored. Not for reported inspections
         * ([InspStatus.DONE]), phase / form layouts (`phaseTypes`: Texas, 4 Point, Phase 1/2, Tests Only), or an inspection
         * that already has the heading or any of its sections. Returns null when nothing changes.
         */
        fun addNotesGroups(insp: Inspection, defs: Map<String, SectionDef>, config: ChecklistConfig, def: (String) -> SectionDef?): Pair<Inspection, Map<String, SectionDef>>? {
            if (insp.status == InspStatus.DONE || insp.groups.isEmpty()) return null
            val cb = config.checklistBuilder
            if (cb.phaseTypes.containsKey(insp.selections.inspType)) return null
            val layout = cb.standardLayout
            var groups = insp.groups
            var out = defs
            layout.forEachIndexed { li, g ->
                if (g.link != null || g.sub != null || g.optional != null || g.order != null) return@forEachIndexed
                val names = g.sections.orEmpty() + g.always.orEmpty() + g.then.orEmpty()
                if (names.isEmpty() || names.any { config.section(it)?.notes != true }) return@forEachIndexed
                val have = groups.flatMap { it.leaves }.toSet()
                if (groups.any { it.heading == g.heading } || names.any { it in have }) return@forEachIndexed
                val secs = names.filter { def(it) != null }
                if (secs.isEmpty()) return@forEachIndexed
                // Before the first later layout group the inspection has (Summary), else at the end.
                val at = layout.drop(li + 1).firstNotNullOfOrNull { n ->
                    groups.indexOfFirst { x -> if (n.link != null) x.link == n.link else x.heading == n.heading }.takeIf { it >= 0 }
                } ?: groups.size
                groups = groups.toMutableList().apply { add(at, BuiltGroup(g.heading, g.icon, null, secs)) }
                secs.forEach { n -> if (n !in out) def(n)?.let { out = out + (n to it) } }
            }
            return if (groups === insp.groups) null else insp.copy(groups = groups) to out
        }

        /**
         * Client Nov 30 (shared v1.28.0, `_nov30About`): questions renamed, retyped (single → multi), moved under a renamed header
         * ("Leak Detection" → "Leak Detection System") or removed (the per-page "Overall condition" item, Bedroom "Du-plex", Walk Ways
         * "Sections Missing" / "Any Displacement"). [mergeAdded] keeps such a restructured list as saved, so a not-yet-reported
         * inspection started on 0.40.x would never get the client's changes. Here each tier of a saved section's list is rebuilt
         * in the v1.28.0 order when every saved line (header|question + type) is a line of the frozen v1.27.1 list ([legacy],
         * `assets/legacy/checklists-v1.27.1-nov30.json`) or of the current one, and at least one isn't current any more — an
         * unedited 0.40.x checklist — so the tier becomes the v1.28.0 list: new and retyped lines and the options the client
         * dropped (Doorbell 'Functional', Driveway 'Sections missing', Du-plex, Romex) follow the data, lines the data removed are
         * left out (their stored answers stay in the answers JSON, just no longer shown or printed). A stored answer that is no
         * longer an option still shows as a selected chip ([choiceOptions]) and prints, so nothing answered is hidden. Anything
         * else — company-edited sections ([noMerge]), older restructured lists, the pre-v1.13 receptacle lists, state forms,
         * notes — is left exactly as saved. Answers follow with [nov30Answers].
         * Returns null when nothing changes.
         */
        fun nov30Upgrade(defs: Map<String, SectionDef>, current: List<SectionDef>, legacy: Map<String, SectionDef>,
                         noMerge: Set<String> = emptySet()): Map<String, SectionDef>? = restructure(defs, current, legacy, noMerge, ::nov30List)

        /**
         * Client Dec 2 (shared v1.29.0, `_dec2About`), the same way as [nov30Upgrade] against the frozen v1.28.2 lists ([legacy],
         * `assets/legacy/checklists-v1.28.2-dec2.json`: Roof, Attic): Roof Install Workmanship / Roof Age / Remaining life estimate
         * moved up after No. Layers (High Detail, out of the Parapet sub-header) and after Roof Material (Standard, same keys, only
         * the order changed), and Attic's 'Sheathing type' added under Roof Sheathing with the old 'Roof sheathing' renamed and
         * moved under the new 'Roof Sheathing Condition' header. An unedited 0.41.x tier (every saved line is a v1.28.2 or v1.29.0
         * line) becomes the v1.29.0 list in the v1.29.0 order ([dec2List]); company-edited sections, foreign lines, state forms and
         * notes stay as saved. Answers follow with [dec2Answers]. Returns null when nothing changes.
         */
        fun dec2Upgrade(defs: Map<String, SectionDef>, current: List<SectionDef>, legacy: Map<String, SectionDef>,
                        noMerge: Set<String> = emptySet()): Map<String, SectionDef>? = restructure(defs, current, legacy, noMerge, ::dec2List)

        private fun restructure(defs: Map<String, SectionDef>, current: List<SectionDef>, legacy: Map<String, SectionDef>, noMerge: Set<String>,
                                list: (List<ItemDef>, List<ItemDef>, List<ItemDef>) -> List<ItemDef>): Map<String, SectionDef>? {
            if (defs.isEmpty() || legacy.isEmpty()) return null
            val byName = current.associateBy { it.name }
            var changed = false
            val out = defs.mapValues { (name, d) ->
                if (name in noMerge || d.form != null || d.notes) return@mapValues d
                val live = byName[name] ?: return@mapValues d
                val old = legacy[name] ?: return@mapValues d
                val u = d.copy(items = list(d.items, live.items, old.items),
                    itemsHigh = d.itemsHigh?.let { h -> live.itemsHigh?.let { list(h, it, old.itemsHigh ?: old.items) } ?: h })
                if (u != d) changed = true
                u
            }
            return if (changed) out else null
        }

        /** Line signatures for [nov30List] / [dec2List]: "H:header" / "Q:header|question@type". */
        private fun sigs(l: List<ItemDef>) = lineKeys(l).zip(l) { k, i -> if (i.isHeader) k else "$k@${i.type}" }

        /** One tier of [nov30Upgrade]: [current] when [saved] is an unedited [old] (v1.27.1) list the data restructured, else [saved]. */
        fun nov30List(saved: List<ItemDef>, current: List<ItemDef>, old: List<ItemDef>): List<ItemDef> {
            if (saved.isEmpty() || current.isEmpty() || old.isEmpty()) return saved
            val s = sigs(saved); val c = sigs(current)
            val allowed = sigs(old).toSet() + c
            if (s.any { it !in allowed }) return saved
            if (s.all { it in c }) return saved // nothing removed, retyped or moved: an additive change is [mergeAdded]'s job
            return current
        }

        /**
         * One tier of [dec2Upgrade]: [current] when [saved] is made only of [old] (v1.28.2) and current lines and differs from
         * [current] in its lines or their order (Roof Standard: the same lines, reordered), else [saved].
         */
        fun dec2List(saved: List<ItemDef>, current: List<ItemDef>, old: List<ItemDef>): List<ItemDef> {
            if (saved.isEmpty() || current.isEmpty() || old.isEmpty()) return saved
            val s = sigs(saved); val c = sigs(current)
            if (s == c) return saved // same lines in the same order: options / notes are [upgradePickers]' job
            val allowed = sigs(old).toSet() + c
            if (s.any { it !in allowed }) return saved
            return current
        }

        /**
         * Client Dec 2 carry-over for the sections [dec2Upgrade] rebuilt, with the same rules as [nov30Answers]: a line that only moved
         * (Roof "Parapet|Roof Age" → "|Roof Age") takes the old line's answers; a renamed line that also moved (Attic 'Roof sheathing'
         * under Roof Sheathing → 'Roof sheathing condition' under Roof Sheathing Condition, its `renamedFrom`) takes the old line's
         * answers, so they never land on the new 'Sheathing type'. Returns only the sections whose answers changed.
         */
        fun dec2Answers(before: Map<String, SectionDef>, after: Map<String, SectionDef>, answers: Map<String, SectionAnswers>): Map<String, SectionAnswers> =
            nov30Answers(before, after, answers)

        /**
         * Client Dec 2: the answer keys v1.29.0 moved, per section, old "header|question" → new (High Detail). Only these lines:
         * Roof's three items that left the Parapet sub-header, and Attic's 'Roof sheathing' (header and question both changed).
         */
        val DEC2_MOVES: Map<String, List<Pair<String, String>>> = mapOf(
            "Roof" to listOf(
                "Parapet|Roof Install Workmanship" to "|Roof Install Workmanship",
                "Parapet|Roof Age" to "|Roof Age",
                "Parapet|Remaining life estimate" to "|Remaining life estimate",
            ),
            "Attic" to listOf("Roof Sheathing|Roof sheathing" to "Roof Sheathing Condition|Roof sheathing condition"),
        )

        /**
         * Client Dec 2 explicit carry-over of [DEC2_MOVES], after [nov30Upgrade] / [dec2Upgrade] rebuilt the saved list: in a section
         * whose saved High Detail list now has the new line and no longer the old one, an answer under the old key moves to the new key
         * (never overwriting an answer already given there, also one the inspector cleared) and the old key is removed, so the moved
         * answer exists once and 'Roof sheathing' can only ever land on 'Roof sheathing condition'. Company-edited sections and lists that
         * still have the old line are untouched. Returns only the sections whose answers changed (idempotent: nothing on the next load).
         */
        fun dec2MoveAnswers(defs: Map<String, SectionDef>, answers: Map<String, SectionAnswers>): Map<String, SectionAnswers> {
            val out = mutableMapOf<String, SectionAnswers>()
            answers.forEach { (section, a) ->
                val moves = DEC2_MOVES[baseName(section)] ?: return@forEach
                val d = savedDef(defs, section) ?: return@forEach
                val keys = keyed(d.itemsHigh ?: return@forEach).mapNotNull { it.first }.toSet()
                var r = a
                moves.forEach { (old, new) ->
                    if (new !in keys || old in keys) return@forEach
                    if (old !in r.values && old !in r.inputs) return@forEach
                    var values = r.values
                    var inputs = r.inputs
                    r.values[old]?.let { v -> if (new !in values) values = values + (new to v) }
                    r.inputs[old]?.let { v -> if (new !in inputs) inputs = inputs + (new to v) }
                    r = r.copy(values = values - old, inputs = inputs - old)
                }
                if (r != a) out[section] = r
            }
            return out
        }

        /**
         * Client Dec 2 for a company's checklist copy ([SectionOverride], High Detail Roof): Roof Install Workmanship, Roof Age and
         * Remaining life estimate still under the Parapet sub-header move up to right after No. Layers, in their order, as in
         * v1.29.0 (so the copy's answer keys match the VIMS list). Anything else the company changed stays; a copy without No. Layers or
         * without those lines under Parapet is left as it is.
         */
        fun dec2MoveRoofLines(list: List<ItemDef>): List<ItemDef> {
            val k = keyed(list)
            val moving = DEC2_MOVES.getValue("Roof").map { it.first }.toSet()
            val idx = k.indices.filter { k[it].first in moving }
            val anchor = k.indexOfFirst { it.first == "|No. Layers" }
            if (idx.isEmpty() || anchor < 0) return list
            val items = idx.map { list[it] }
            val rest = list.filterIndexed { i, _ -> i !in idx }
            val at = rest.indexOf(list[anchor]) + 1
            return rest.take(at) + items + rest.drop(at)
        }

        /**
         * Client Nov 30 carry-over (`_nov30About`) for the sections [nov30Upgrade] rebuilt, [before] = the saved definitions,
         * [after] = the rebuilt ones. Matched within each tier, never overwriting an answer the new line already has; old keys stay:
         *  - an item with `replaces` (not a countChoice): the old item's answers that are options of the new item carry over
         *    (old single 'Sub Floor' "Hollow" → 'Sub floor' ["Hollow"]); an old answer that is the label of a Yes / No line under the
         *    new item's header sets that line to "Yes" ('Sub Floor' "Possible multiple layers" → 'Possible multiple layers' = Yes);
         *    anything else is not carried (Driveway 'Cracked / Buckling' Yes / No has no 'Condition' equivalent);
         *  - a choice item whose type changed (Walk Ways 'Condition', Kitchen 'Sub floor': single → multi) keeps only the answers
         *    still offered (an old single answer becomes a one-item list), with the same Yes-line rule for the rest;
         *  - a line that only moved (same question and type, its header renamed: "Leak Detection" → "Leak Detection System")
         *    takes the old line's answers as they were.
         * Returns only the sections whose answers changed.
         */
        fun nov30Answers(before: Map<String, SectionDef>, after: Map<String, SectionDef>, answers: Map<String, SectionAnswers>): Map<String, SectionAnswers> {
            val out = mutableMapOf<String, SectionAnswers>()
            answers.forEach { (section, a) ->
                val b = savedDef(before, section) ?: return@forEach
                val n = savedDef(after, section) ?: return@forEach
                if (b == n) return@forEach
                var r = a
                listOf(b.items to n.items, (b.itemsHigh ?: b.items) to (n.itemsHigh ?: n.items)).distinct().forEach { (bt, nt) ->
                    if (bt != nt) r = nov30Carry(keyed(bt), keyed(nt), r)
                }
                if (r != a) out[section] = r
            }
            return out
        }

        private fun nov30Carry(bk: List<Pair<String?, ItemDef>>, nk: List<Pair<String?, ItemDef>>, a: SectionAnswers): SectionAnswers {
            var r = a
            val was = bk.mapNotNull { (k, i) -> k?.let { it to i } }.toMap()
            val nKeys = nk.mapNotNull { it.first }.toSet()
            val gone = bk.mapNotNull { (k, i) -> k?.takeIf { it !in nKeys }?.let { it to i } }
            fun answered(k: String) = !r.values[k].isNullOrEmpty() || !r.inputs[k].isNullOrBlank()
            // An answer that is the label of a Yes / No line under the same header sets that line to Yes (unless it has an answer).
            fun yesLine(key: String, v: String): Boolean {
                val h = key.substringBefore('|')
                val (sk, _) = nk.firstOrNull { (k, i) -> k != null && k.substringBefore('|') == h && i.type == "single" && i.q.equals(v.trim(), ignoreCase = true) &&
                    i.options.orEmpty().any { o -> o.equals("Yes", ignoreCase = true) } } ?: return false
                if (!r.values[sk!!].isNullOrEmpty()) return true
                val yes = nk.first { it.first == sk }.second.options!!.first { o -> o.equals("Yes", ignoreCase = true) }
                r = r.copy(values = r.values + (sk to listOf(yes)))
                return true
            }
            fun carried(item: ItemDef, key: String, old: List<String>): List<String> {
                val opts = item.options.orEmpty()
                val keep = old.filter { it in opts }.distinct()
                old.filter { it !in opts }.forEach { yesLine(key, it) }
                return if (item.type == "single") keep.take(1) else keep
            }
            nk.forEach { (key, item) ->
                if (key == null) return@forEach
                val prev = was[key]
                when {
                    // Retyped choice under the same key: only answers still offered stay.
                    prev != null && prev.type != item.type && prev.isChoice && item.isChoice -> {
                        val v = r.values[key] ?: return@forEach
                        val kept = carried(item, key, v)
                        if (kept != v) r = r.copy(values = r.values + (key to kept))
                    }
                    prev != null || answered(key) || key in r.values -> Unit
                    item.isChoice && !item.replaces.isNullOrEmpty() -> {
                        val old = gone.filter { (_, i) -> i.q in item.replaces }.flatMap { (k, _) -> r.values[k].orEmpty() }
                        if (old.isEmpty()) return@forEach
                        val kept = carried(item, key, old)
                        if (kept.isNotEmpty()) r = r.copy(values = r.values + (key to kept))
                    }
                    else -> {
                        // Moved (header renamed): exactly one removed line with the same question and type. Client Dec 2: else, for
                        // an item renamed and moved at once ('Roof sheathing' → 'Roof sheathing condition' under a new header), exactly
                        // one removed line with its `renamedFrom` label and type. A new item ('Sheathing type') matches neither.
                        val same = gone.filter { (_, i) -> i.q == item.q && i.type == item.type }
                        val from = item.renamedFrom?.takeIf { same.isEmpty() && it.isNotBlank() }
                        val (ok, _) = (if (from != null) gone.filter { (_, i) -> i.q == from && i.type == item.type } else same).singleOrNull() ?: return@forEach
                        r.values[ok]?.let { v -> r = r.copy(values = r.values + (key to v)) }
                        r.inputs[ok]?.let { v -> r = r.copy(inputs = r.inputs + (key to v)) }
                    }
                }
            }
            return r
        }

        /** Identity of each line for [mergeAdded]: "H:header" / "Q:header|question" (+ "#n" when a question repeats under a header). */
        private fun lineKeys(items: List<ItemDef>): List<String> {
            var header = ""
            val seen = mutableMapOf<String, Int>()
            return items.map { i ->
                val base = if (i.isHeader) { header = i.header.orEmpty(); "H:$header" } else "Q:$header|${i.q.orEmpty()}"
                val n = seen.merge(base, 1, Int::plus)!!
                if (n == 1) base else "$base#$n"
            }
        }

        /**
         * [saved] plus the lines of [current] it lacks, each placed right after its nearest predecessor in [current] that is
         * already there (so "Shower pan filled for testing" / "Shower pan leaking" land before Comments, as in the data).
         * Nothing is removed or reordered. Returns [saved] unchanged unless every saved line still exists in [current]
         * (an additive data change) — a restructured section keeps its saved checklist.
         *
         * Data v1.13 `replaces` (client Oct 30, combined Receptacles): an item that replaces older items is never added to a
         * saved list that still has any of the replaced labels as a non-countChoice line (the old "Receptacles" single choice,
         * "GFCI" Yes/No, the Oct 29 count fields) — and then nothing else is merged into that list either, so an inspection
         * started before keeps its saved checklist and answers exactly (no duplicate receptacle questions). The replaced
         * labels are matched by label + type, never by label alone: the new item is often labelled "Receptacles" too.
         */
        fun mergeAdded(saved: List<ItemDef>, current: List<ItemDef>): List<ItemDef> {
            if (saved.isEmpty() || current.isEmpty()) return saved
            if (hasReplacedItems(saved, current)) return saved
            val sk = lineKeys(saved)
            val ck = lineKeys(current)
            val curSet = ck.toSet()
            if (sk.any { it !in curSet }) return saved
            val have = sk.toSet()
            if (ck.all { it in have }) return saved
            val out = saved.toMutableList()
            val outKeys = sk.toMutableList()
            var pos = -1 // index in out of the last current line seen
            ck.forEachIndexed { i, k ->
                val at = outKeys.indexOf(k)
                if (at >= 0) { pos = at; return@forEachIndexed }
                pos += 1
                out.add(pos, current[i]); outKeys.add(pos, k)
            }
            return out
        }

        /**
         * Data v1.13: [list] still has an item that one of [current]'s countChoice items `replaces` (same label, not itself a
         * countChoice) — a checklist from before the combined Receptacles item.
         */
        fun hasReplacedItems(list: List<ItemDef>, current: List<ItemDef>): Boolean {
            val replaced = current.filter { it.isCountChoice }.flatMap { it.replaces.orEmpty() }.toSet()
            if (replaced.isEmpty()) return false
            return list.any { !it.isHeader && !it.isCountChoice && it.q != null && it.q in replaced }
        }

        /**
         * Data v1.13 `replaces` (client Oct 30) for a company's checklist copy ([SectionOverride] list): every countChoice item of
         * [current] whose replaced items are still in [list] — under the same sub-header, detected by label AND type (an old line
         * labelled like the new one, e.g. the "Receptacles" single choice, is not a countChoice) — takes the place of the first
         * of them; the others are removed. Everything else the company changed (order, renames, removals, added items) is kept.
         * A list that already has the new item under that header (a countChoice with its label or its `replaces`, so also after the
         * company renamed it) is left as it is.
         */
        fun replaceItems(list: List<ItemDef>, current: List<ItemDef>): List<ItemDef> {
            val news = current.filter { it.isCountChoice && !it.replaces.isNullOrEmpty() }
            if (news.isEmpty() || list.isEmpty()) return list
            fun headers(l: List<ItemDef>): List<String> { var h = ""; return l.map { if (it.isHeader) { h = it.header.orEmpty() }; h } }
            val curHeaders = headers(current)
            val out: MutableList<ItemDef?> = list.toMutableList()
            val outHeaders = headers(list)
            var changed = false
            current.forEachIndexed { ci, item ->
                if (!item.isCountChoice || item.replaces.isNullOrEmpty()) return@forEachIndexed
                val h = curHeaders[ci]
                // Already upgraded (also after the company renamed the new item): a countChoice of that label or with the same `replaces`.
                if (out.indices.any { j -> out[j]?.let { x -> x.isCountChoice && (x.q == item.q || x.replaces == item.replaces) } == true && outHeaders[j] == h }) return@forEachIndexed
                val idx = out.indices.filter { j -> out[j]?.let { x -> !x.isHeader && !x.isCountChoice && x.q in item.replaces } == true && outHeaders[j] == h }
                if (idx.isEmpty()) return@forEachIndexed
                out[idx.first()] = item
                idx.drop(1).forEach { out[it] = null }
                changed = true
            }
            return if (changed) out.filterNotNull() else list
        }

        /**
         * Data v1.12 (client Oct 29), matched by label within one section:
         *  - `renamedFrom`: a saved line still labelled with an item's old label takes the new label (unless the new label is
         *    already in the list), so its answer key follows ([upgradeAnswers] moves the answer) and [mergeAdded] still sees
         *    an additive change;
         *  - `optionsFromCount` / `defaultFromRoomNumber` are copied onto a saved single-choice line of the same label;
         *  - with [options]: a single / multi line whose saved options are all still offered gets the added ones, in data
         *    order (Water Pressure rating: Good, Low → Good, Low, High). Options a line has that the data dropped stay.
         *  - data v1.16 `typeChangedFrom`: a saved line (after the rename) still on the item's old type, saved before the change (no key yet),
         *    takes the current type and placeholder, so an admin who later picks the old type keeps it; its answer stays as typed (shown and printed as typed; a `num` item shows its inline error until corrected).
         */
        fun carry(list: List<ItemDef>, current: List<ItemDef>, options: Boolean = true): List<ItemDef> {
            if (list.isEmpty() || current.isEmpty()) return list
            val now = current.filter { it.q != null }.groupBy { it.q!! }.mapValues { it.value.first() }
            val renames = current.filter { it.q != null && !it.renamedFrom.isNullOrBlank() }.associateBy { it.renamedFrom!! }
            val labels = list.mapNotNull { it.q }.toSet()
            var changed = false
            val out = list.map { i0 ->
                var i = i0
                val q0 = i.q ?: return@map i
                if (q0 !in now) renames[q0]?.takeIf { c -> c.q !in labels }?.let { c -> i = i.copy(q = c.q, renamedFrom = c.renamedFrom) }
                val c = now[i.q]
                if (c != null) {
                    // Data v1.16 `typeChangedFrom` (team QA Nov 2): a copy still on the old input takes the current type and placeholder.
                    if (c.typeChangedFrom != null && i.typeChangedFrom == null && i.type == c.typeChangedFrom && i.type != c.type)
                        i = i.copy(type = c.type, placeholder = c.placeholder, integer = c.integer, decimals = c.decimals, typeChangedFrom = c.typeChangedFrom)
                    if (c.optionsFromCount != null && i.optionsFromCount == null && i.type == "single" && c.type == "single")
                        i = i.copy(optionsFromCount = c.optionsFromCount, defaultFromRoomNumber = c.defaultFromRoomNumber)
                    // Data v1.29 `optionRenames` (client Dec 2): a saved copy's renamed options take the new text in place ("Zinsco" →
                    // "Zinsco/GTE", "Zinsco ⚠" → "Zinsco/GTE"), also in a company's copy, so the answers read as renamed still match an
                    // option; then the added ones (Stab-Lok, Challenger) join below like any other options that only grew.
                    val ren = c.optionRenames
                    if (!ren.isNullOrEmpty() && i.isChoice && c.type == i.type && i.options.orEmpty().any { it in ren })
                        i = i.copy(options = i.options!!.map { ren[it] ?: it }.distinct())
                    val mine = i.options
                    val theirs = c.options
                    if (options && i.isChoice && c.type == i.type && mine != null && theirs != null && theirs.containsAll(mine) && theirs.size > mine.size)
                        i = i.copy(options = mergeCats(mine, theirs))
                    // Data v1.29.4 `optionsReplace` (client Dec 7, amp lists): an inspection's saved copy takes the current list even
                    // when options were removed ("Other" on Outside Utilities). Not for company-edited sections ([options] false).
                    if (options && c.optionsReplace == true && i.isChoice && c.type == i.type && theirs != null && i.options != theirs)
                        i = i.copy(options = theirs, optionsReplace = true)
                }
                if (i != i0) changed = true
                i
            }
            return if (changed) out else list
        }

        /**
         * Data v1.12: a company's Manage checklist overrides were saved with the labels of their day. Renamed items take the new
         * label (an override keeps its own options) and gain the room-count flags, so new inspections built from the edited
         * section keep both the company's list and working answer keys; data v1.13 replaced items are swapped ([replaceItems]).
         * Runs in memory on load; written with the next edit.
         */
        fun upgradeEdits(e: ChecklistEdits, current: List<SectionDef>): ChecklistEdits {
            if (e.overrides.isEmpty()) return e
            val byName = current.associateBy { it.name }
            var changed = false
            val o = e.overrides.mapValues { (name, ov) ->
                val cur = byName[name] ?: return@mapValues ov
                val all = cur.items + cur.itemsHigh.orEmpty()
                // Data v1.13 `replaces` (client Oct 30): the old receptacle lines of a company's copy become the combined
                // Receptacles item in the same place (each tier against the same tier of the VIMS data).
                // Client Dec 2 (data v1.29): the copy's lines also take the data's `note` / `warnOptions` / `optionRenames` (renamed options
                // follow in [carry]), and a High Detail Roof copy gets the three lines that moved up after No. Layers ([dec2MoveRoofLines]).
                fun shown(l: List<ItemDef>, tier: List<ItemDef>): List<ItemDef> {
                    val now = (tier + all).filter { it.q != null }.groupBy { it.q!! }.mapValues { it.value.first() }
                    return l.map { i -> i.q?.let { now[it] }?.let { c -> display(i, c) } ?: i }
                }
                val n = ov.copy(items = ov.items?.let { shown(replaceItems(carry(it, all, options = false), cur.items), cur.items) },
                    itemsHigh = ov.itemsHigh?.let { h ->
                        val tier = cur.itemsHigh ?: cur.items
                        shown(replaceItems(carry(h, all, options = false), tier), tier).let { if (name == "Roof") dec2MoveRoofLines(it) else it }
                    })
                if (n != ov) changed = true
                n
            }
            return if (changed) e.copy(overrides = o) else e
        }

        /**
         * Data v1.12 `optionsFromCount`: "1".."n" for the inspection's room count (n ≥ 1); the item's own options when the
         * inspection has no such count. A saved answer outside 1..n (the count was lowered later) stays listed so it still shows.
         */
        fun choiceOptions(item: ItemDef, counts: Map<String, Int>, saved: List<String> = emptyList()): List<String> {
            // Client Nov 30: an answer stored before the data dropped its option (Doorbell "Functional") stays listed and selected,
            // so it is never answered-but-invisible; deselecting it removes the chip.
            fun withSaved(o: List<String>) = o + saved.filter { it.isNotBlank() && it !in o }.distinct()
            val key = item.optionsFromCount ?: return withSaved(item.options.orEmpty())
            val n = counts[key] ?: return withSaved(item.options.orEmpty())
            val opts = (1..maxOf(1, n)).map { "$it" }
            return opts + saved.filter { it.isNotBlank() && it !in opts }
        }

        /** "Bathroom 2" → "2"; null for a section without a number. */
        fun roomNumber(section: String): String? = Regex("\\s(\\d+)$").find(section)?.groupValues?.get(1)?.toIntOrNull()?.toString()

        /** Data v1.9.1: one free-text item that became two pickers, and the chip that went with it (Meth Test, High Detail). */
        private val LEGACY_SPLITS = mapOf("Test date and time" to listOf("Test date", "Test time"))
        private val LEGACY_SPLIT_COMPANION = mapOf("AM/PM" to "Test date and time")

        private fun upItems(list: List<ItemDef>, now: Map<String, ItemDef>): List<ItemDef> {
            fun splitTargets(i: ItemDef): List<ItemDef>? = i.q?.takeIf { i.type == "text" && it !in now }?.let { LEGACY_SPLITS[it] }
                ?.takeIf { t -> t.all { it in now } }?.map { now[it]!! }
            val splitting = list.mapNotNull { i -> i.q?.takeIf { splitTargets(i) != null } }.toSet()
            return list.flatMap { i ->
                val q = i.q ?: return@flatMap listOf(i)
                splitTargets(i)?.let { return@flatMap it }
                if (q !in now && LEGACY_SPLIT_COMPANION[q] in splitting) return@flatMap emptyList()
                val c = now[q] ?: return@flatMap listOf(i)
                listOf(display(when {
                    i.type == "text" && (c.type == "date" || c.type == "time") -> i.copy(type = c.type, placeholder = null)
                    i.type == "text" && c.type == "num" -> i.copy(type = "num", placeholder = c.placeholder, integer = c.integer, decimals = c.decimals)
                    // The placeholder follows the new limit too (Radon High Detail "e.g. 2.7" → "e.g. 2.75", client Nov 30).
                    i.type == "num" && c.type == "num" && (i.integer != c.integer || i.decimals != c.decimals) ->
                        i.copy(integer = c.integer, decimals = c.decimals, placeholder = c.placeholder ?: i.placeholder)
                    // Client Nov 30 (data v1.28.0): Indoor Air Quality levels take 3 decimals (airReading `decimals`).
                    i.isAirReading && c.isAirReading && i.decimals != c.decimals -> i.copy(decimals = c.decimals)
                    else -> i
                }, c))
            }
        }

        /**
         * Data v1.29 (client Dec 2): fields that only change how a line is shown and printed follow the data onto a saved line of the
         * same label and type — the help `note` (moisture readings), the recall `warnOptions` and the `optionRenames` (panel brand) —
         * so inspections saved before get them, also in company-edited sections. Answers and options are untouched here.
         */
        private fun display(i: ItemDef, c: ItemDef): ItemDef {
            if (i.type != c.type) return i
            var u = i
            if (c.note != null && u.note != c.note) u = u.copy(note = c.note)
            if (u.isChoice && c.warnOptions != null && u.warnOptions != c.warnOptions) u = u.copy(warnOptions = c.warnOptions)
            if (u.isChoice && c.optionRenames != null && u.optionRenames != c.optionRenames) u = u.copy(optionRenames = c.optionRenames)
            return u
        }

        /**
         * Moves answers to the items [upgradePickers] split (data v1.9.1, Meth Test High Detail): a "Test date and time" text such
         * as "10/12/2026 9:30" (+ the "AM/PM" chip) becomes "Test date" 2026-10-12 and "Test time" 09:30. Text that can't be read
         * as a date stays visible in "Test date" exactly as typed (shown and printed as typed until a date is picked). Answers
         * already given for the new items are never overwritten; the old keys are kept. Runs in memory on every load.
         */
        fun upgradeAnswers(defs: Map<String, SectionDef>, answers: Map<String, SectionAnswers>): Map<String, SectionAnswers> {
            if (answers.isEmpty()) return answers
            var changed = false
            val out = answers.mapValues { (section, a) ->
                val d = savedDef(defs, section) ?: return@mapValues a
                var r = a
                listOf(d.items, d.itemsHigh.orEmpty()).forEach { list ->
                    val k = keyed(list)
                    LEGACY_SPLITS.forEach { (from, to) ->
                        // Keys are "header|question", so the old item's key sits under the same header as the new ones.
                        val toKeys = to.map { q -> k.firstOrNull { it.second.q == q }?.first ?: return@forEach }
                        val header = toKeys[0].substringBeforeLast('|')
                        val text = r.inputs["$header|$from"].orEmpty().trim()
                        if (text.isEmpty() || toKeys.any { !r.inputs[it].isNullOrBlank() }) return@forEach
                        val ampm = LEGACY_SPLIT_COMPANION.entries.firstOrNull { it.value == from }?.key?.let { r.values["$header|$it"]?.firstOrNull() }
                        val (date, time) = splitDateTime(text, ampm)
                        r = r.copy(inputs = r.inputs + (toKeys[0] to (date ?: text)) + (if (time != null) mapOf(toKeys[1] to time) else emptyMap()))
                        changed = true
                    }
                    // Data v1.12 `renamedFrom` ("Compressor size (sq ft)" → "Compressor size (home sq ft)"): the answer under the
                    // old label's key moves to the new key unless the new key already has one; the old key is kept as is.
                    k.forEach { (key, item) ->
                        val from = item.renamedFrom?.takeIf { key != null && it.isNotBlank() } ?: return@forEach
                        val header = key!!.substringBefore('|')
                        val suffix = key.substringAfter('|').removePrefix(item.q.orEmpty())
                        val old = "$header|$from$suffix"
                        if (old == key) return@forEach
                        val v = r.values[old]
                        if (v != null && key !in r.values) { r = r.copy(values = r.values + (key to v)); changed = true }
                        val t = r.inputs[old]
                        // `key !in`: an answer the inspector cleared stays cleared; the old key is still there on every load.
                        if (t != null && key !in r.inputs) { r = r.copy(inputs = r.inputs + (key to t)); changed = true }
                    }
                    // Data v1.29 `optionRenames` (client Dec 2): a saved answer holding an old option is read as the new one — shown
                    // selected and printed with the new text, and saved in the new form with the section's next edit.
                    k.forEach { (key, item) ->
                        val ren = item.optionRenames?.takeIf { key != null && item.isChoice && it.isNotEmpty() } ?: return@forEach
                        val v = r.values[key!!] ?: return@forEach
                        if (v.none { it in ren }) return@forEach
                        r = r.copy(values = r.values + (key to v.map { ren[it] ?: it }.distinct()))
                        changed = true
                    }
                }
                r
            }
            return if (changed) out else answers
        }

        private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

        /** Reads a free-text "date and time" ("10/12/2026 9:30", "Oct 12, 2026 2 pm", "2026-10-12 14:30") → (ISO date, "HH:mm"). */
        fun splitDateTime(text: String, ampm: String? = null): Pair<String?, String?> {
            val t = text.lowercase(java.util.Locale.US)
            var date: java.time.LocalDate? = null
            fun year(y: String) = y.toInt().let { if (y.length <= 2) 2000 + it else it }
            fun mk(y: Int, m: Int, d: Int) = try { java.time.LocalDate.of(y, m, d) } catch (_: Exception) { null }
            Regex("(\\d{4})-(\\d{1,2})-(\\d{1,2})").find(t)?.let { m -> date = mk(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }
            if (date == null) Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{2,4})").find(t)?.let { m ->
                date = mk(year(m.groupValues[3]), m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }
            if (date == null) Regex("([a-z]{3})[a-z]*\\.?\\s+(\\d{1,2})(st|nd|rd|th)?,?\\s+(\\d{4})").find(t)?.let { m ->
                val mo = MONTHS.indexOf(m.groupValues[1]) + 1
                if (mo > 0) date = mk(m.groupValues[4].toInt(), mo, m.groupValues[2].toInt())
            }
            // The time: "9:30", "9:30 pm", "2 pm", "14:30" — never the date's own numbers.
            val rest = Regex("\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4}|[a-z]{3}[a-z]*\\.?\\s+\\d{1,2}(st|nd|rd|th)?,?\\s+\\d{4}").replace(t, " ")
            var time: String? = null
            val tm = Regex("\\b(\\d{1,2}):(\\d{2})\\s*([ap])?\\.?m?\\.?").find(rest) ?: Regex("\\b(\\d{1,2})()\\s*([ap])\\.?m\\b").find(rest)
            if (tm != null) {
                var h = tm.groupValues[1].toInt(); val min = tm.groupValues[2].ifEmpty { "0" }.toInt()
                val mer = tm.groupValues[3].ifEmpty { ampm?.trim()?.lowercase(java.util.Locale.US)?.take(1).orEmpty() }
                if (mer == "p" && h in 1..11) h += 12
                if (mer == "a" && h == 12) h = 0
                if (h in 0..23 && min in 0..59) time = String.format(java.util.Locale.US, "%02d:%02d", h, min)
            }
            return date?.toString() to time
        }

        /** [mine] plus any category of [current] it lacks, each inserted after its predecessor in [current] ("Concerns" stays last). */
        private fun mergeCats(mine: List<String>, current: List<String>): List<String> {
            if (mine.isEmpty() || current.all { it in mine }) return mine
            val out = mine.toMutableList()
            current.forEachIndexed { i, c ->
                if (c in out) return@forEachIndexed
                val prev = current.take(i).lastOrNull { it in out }
                out.add(if (prev == null) 0 else out.indexOf(prev) + 1, c)
            }
            return out
        }

        /**
         * `visibleIf` (data v1.8): whether [item] shows, given the section's answers. The rule's `q` is another item of the
         * same list ([keyed]); `atLeast` compares its single answer's leading number ("3" ≥ 2), `includes` checks the answer
         * (single or multi) contains the option. A rule whose question isn't in the list hides the item.
         */
        fun isVisible(item: ItemDef, keyed: List<Pair<String?, ItemDef>>, a: SectionAnswers): Boolean {
            val rule = item.visibleIf ?: return true
            val key = keyed.firstOrNull { (k, it) -> k != null && it.q == rule.q }?.first ?: return false
            val answer = a.values[key].orEmpty()
            rule.atLeast?.let { n ->
                val v = answer.firstOrNull()?.let { Regex("^\\s*(\\d+(\\.\\d+)?)").find(it)?.groupValues?.get(1)?.toDoubleOrNull() } ?: return false
                if (v < n) return false
            }
            rule.includes?.let { o -> if (answer.none { it.equals(o, ignoreCase = true) }) return false }
            return true
        }

        /** [keyed] without the items hidden by `visibleIf` (sub-section headers stay). */
        fun visibleKeyed(keyed: List<Pair<String?, ItemDef>>, a: SectionAnswers): List<Pair<String?, ItemDef>> =
            if (keyed.none { it.second.visibleIf != null }) keyed else keyed.filter { (k, it) -> k == null || isVisible(it, keyed, a) }

        /**
         * The saved definition of [section], first by its full name: a section a company named "Pool #2" before the base-name rule also
         * stripped " #n" was saved under that name, so it must not be read as a copy of "Pool".
         */
        fun savedDef(defs: Map<String, SectionDef>, section: String): SectionDef? = defs[section] ?: defs[baseName(section)]

        fun number(defs: Map<String, SectionDef>, name: String): Int = savedDef(defs, name)?.number ?: 99

        /**
         * Sections as the report prints them: by section number, ties by name, exactly as before client Nov 6. Only the Nov 6 copies
         * ([ChecklistBuilderDef.copyIndex]) go by their copy number first, so "Electrical 10" follows "Electrical 9" and "Cooling System #2"
         * (number 11, like Outside Utilities) comes right after Outside Utilities. An inspection saved before has no copies, so its order
         * doesn't change ("Bathroom 10" still prints before "Bathroom 2"). The `phaseTypes` layouts have no copies at all.
         */
        fun reportOrder(sections: List<String>, defs: Map<String, SectionDef>, config: ChecklistConfig, inspType: String): List<String> {
            val byNumber = compareBy<String> { number(defs, it) }
            val cb = config.checklistBuilder
            return sections.sortedWith(if (cb.phaseTypes.containsKey(inspType)) byNumber.thenBy { it } else byNumber.thenBy { cb.copyIndex(it) }.thenBy { it })
        }

        /** Findings on the Summary and in the report: by section number, then the time they were added; the Nov 6 copies stay together, in copy order. */
        fun findingsOrder(defs: Map<String, SectionDef>, config: ChecklistConfig): Comparator<Finding> =
            compareBy({ number(defs, it.section) }, { config.checklistBuilder.copyIndex(it.section) }, { it.createdAt })

        /** Items to render for a section at a depth (Fast Entry renders its own "Items reviewed" chips). */
        fun itemsFor(def: SectionDef, depth: String): List<ItemDef> =
            if (def.form == null && !def.notes && depth == "high" && def.itemsHigh != null) def.itemsHigh else def.items

        /** State forms and data v1.14 `notes` sections ignore the inspection's checklist depth. */
        fun effectiveDepth(def: SectionDef?, depth: String): String = if (def?.form != null || def?.notes == true) "standard" else depth

        /** High Detail without a High Detail list → Standard items + an optional "Detail / measurement" input. */
        fun showDetailInput(def: SectionDef, depth: String): Boolean = def.form == null && !def.notes && depth == "high" && def.itemsHigh == null

        fun photoCategories(def: SectionDef?, depth: String): List<String> {
            if (def == null) return listOf("Overview", "Concerns")
            if (def.notes) return emptyList() // data v1.14: notes sections have no photos
            val cats = if (def.form == null && depth == "high" && !def.photoCategoriesHigh.isNullOrEmpty()) def.photoCategoriesHigh else def.photoCategories
            return cats.ifEmpty { listOf("Overview", "Concerns") }
        }

        /**
         * Stable answer keys. Question text alone can repeat inside a section (e.g. "Any cracks" under several
         * headers), so the key is "header|question" plus an occurrence counter when still ambiguous.
         */
        fun keyed(items: List<ItemDef>): List<Pair<String?, ItemDef>> {
            var header = ""
            val seen = mutableMapOf<String, Int>()
            return items.map { it ->
                if (it.isHeader) { header = it.header.orEmpty(); null to it }
                else {
                    val base = "$header|${it.q}"
                    val n = seen.merge(base, 1, Int::plus)!!
                    (if (n == 1) base else "$base#$n") to it
                }
            }
        }
    }
}
