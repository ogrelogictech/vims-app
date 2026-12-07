package com.vims.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Client Dec 2 (shared v1.29.0, `_dec2About`), against the real shared JSON and the frozen v1.28.2 / v1.27.1 lists the app ships. */
class Dec2AdjustmentsTest {
    private val config = TestData.config
    private fun legacyFile(path: String, version: String): Map<String, SectionDef> {
        val f = listOf("src/main/assets/$path", "app/src/main/assets/$path").map(::File).first { it.exists() }
        return ChecklistLoader.json.decodeFromString(ChecklistLoader.LegacyFile.serializer(), f.readText()).also { assertEquals(version, it.version) }.sections.associateBy { it.name }
    }
    private val dec2: Map<String, SectionDef> by lazy { legacyFile(ChecklistLoader.LEGACY_DEC2_PATH, "1.28.2") }
    private val nov30: Map<String, SectionDef> by lazy { legacyFile(ChecklistLoader.LEGACY_NOV30_PATH, "1.27.1") }
    private fun cur(name: String) = config.section(name)!!
    private fun high(name: String) = cur(name).itemsHigh!!
    /** What 0.41.x saved for a restructured section: its v1.28.2 definition. */
    private fun old(name: String) = dec2.getValue(name).let { l -> cur(name).copy(items = l.items.ifEmpty { cur(name).items }, itemsHigh = l.itemsHigh) }
    /** What 0.40.x saved: its v1.27.1 definition. */
    private fun older(name: String) = nov30.getValue(name).let { l -> cur(name).copy(items = l.items.ifEmpty { cur(name).items }, itemsHigh = l.itemsHigh) }
    private fun item(items: List<ItemDef>, header: String, q: String) = ChecklistEngine.keyed(items).first { (k, _) -> k == "$header|$q" }.second
    private fun has(items: List<ItemDef>, key: String) = ChecklistEngine.keyed(items).any { (k, _) -> k == key }
    private fun sigs(items: List<ItemDef>) = ChecklistEngine.keyed(items).map { (k, i) -> (k ?: "H:${i.header}") + "@" + i.type }
    private fun upgrade(defs: Map<String, SectionDef>, noMerge: Set<String> = emptySet()) = ChecklistEngine.dec2Upgrade(defs, config.sections, dec2, noMerge)

    /**
     * Loading a saved inspection the way RoomRepository does (not yet reported): Nov 30 upgrade, Dec 2 upgrade (answers carried and
     * written back), then the in-memory [ChecklistEngine.upgradePickers] / [ChecklistEngine.upgradeAnswers].
     */
    private fun load(defs: Map<String, SectionDef>, answers: Map<String, SectionAnswers>, noMerge: Set<String> = emptySet()): Pair<Map<String, SectionDef>, Map<String, SectionAnswers>> {
        var stored = defs
        var saved = answers
        ChecklistEngine.nov30Upgrade(stored, config.sections, nov30, noMerge)?.let { d -> saved = saved + ChecklistEngine.nov30Answers(stored, d, saved); stored = d }
        ChecklistEngine.dec2Upgrade(stored, config.sections, dec2, noMerge)?.let { d -> saved = saved + ChecklistEngine.dec2Answers(stored, d, saved); stored = d }
        saved = saved + ChecklistEngine.dec2MoveAnswers(stored, saved)
        // Written back once: loading again changes nothing.
        assertTrue(ChecklistEngine.dec2MoveAnswers(stored, saved).isEmpty())
        val up = ChecklistEngine.upgradePickers(stored, config.sections, noMerge)
        return up to ChecklistEngine.upgradeAnswers(up, saved)
    }

    @Test fun data_version() = assertTrue(config.version >= "1.29.4")

    /* ---------------------------------------------------------------- data */

    @Test fun roof_buildRestrictions_bothDepths() {
        assertTrue("Builder restrictions" in item(cur("Roof").items, "", "Reason (if not walked)").options.orEmpty())
        assertTrue("Builder Restrictions" in item(high("Roof"), "", "If not walked, reason").options.orEmpty())
    }

    @Test fun roof_installAgeRemainingLife_movedUp() {
        val h = high("Roof").map { it.q ?: "H:${it.header}" }
        val n = h.indexOf("No. Layers")
        assertEquals(listOf("Roof Install Workmanship", "Roof Age", "Remaining life estimate", "H:Parapet"), h.subList(n + 1, n + 5))
        val s = cur("Roof").items.map { it.q }
        val m = s.indexOf("Roof Material")
        assertEquals(listOf("Roof Install Workmanship", "Roof Age", "Parapet", "Saddles Condition"), s.subList(m + 1, m + 5))
    }

    @Test fun moistureReadings_haveTheNote() {
        val dry = "14% or less is considered dry."
        listOf("Wall near Sink", "Wall behind Toilet", "Wall around Shower").forEach { assertEquals(it, dry, item(high("Bathroom"), "Moisture Readings", it).note) }
        listOf("Kitchen", "Laundry Room", "Family Room").forEach { assertEquals(it, dry, item(high(it), "Sink", "Moisture reading around sink (%)").note) }
        // Only those: a note on any other item is a data change this test should hear about.
        val noted = config.sections.sumOf { s -> (s.items + s.itemsHigh.orEmpty()).count { it.note != null } }
        assertEquals(6, noted)
    }

    @Test fun attic_sheathingTypeAndCondition() {
        val a = high("Attic")
        val t = item(a, "Roof Sheathing", "Sheathing type")
        assertEquals("multi", t.type)
        assertEquals(listOf("Ply-Wood", "OSB", "RBS", "ZIP"), t.options)
        assertNull(t.renamedFrom)
        val c = item(a, "Roof Sheathing Condition", "Roof sheathing condition")
        assertEquals("Roof sheathing", c.renamedFrom)
        assertEquals(item(dec2.getValue("Attic").itemsHigh!!, "Roof Sheathing", "Roof sheathing").options, c.options)
    }

    @Test fun panelBrand_warnOptionsAndRenames() {
        val recalled = listOf("Square D", "Challenger", "Zinsco/GTE", "Federal Pacific", "Stab-Lok", "Pushmatic")
        val std = item(cur("Electrical").items, "", "Panel brand")
        val hd = item(high("Electrical"), "Hot and Neutral", "Brand of panel")
        listOf(std, hd).forEach { i ->
            assertEquals(recalled, i.warnOptions)
            assertTrue(i.options!!.containsAll(recalled))
            assertTrue(i.warns("Zinsco/GTE")); assertFalse(i.warns("Eaton")); assertFalse(i.warns("Zinsco"))
            assertFalse(i.options!!.any { it.contains("⚠") || it == "Zinsco" })
        }
        assertEquals(mapOf("Zinsco ⚠" to "Zinsco/GTE", "Federal Pacific ⚠" to "Federal Pacific"), std.optionRenames)
        assertEquals(mapOf("Zinsco" to "Zinsco/GTE"), hd.optionRenames)
        assertEquals(hd.options!!.indexOf("Federal Pacific") + 1, hd.options!!.indexOf("Stab-Lok"))
    }

    /* ---------------------------------------------------------------- 0.41.x checklists */

    @Test fun legacyLists_areV1282() {
        assertEquals(setOf("Roof", "Attic"), dec2.keys)
        assertTrue(has(dec2.getValue("Attic").itemsHigh!!, "Roof Sheathing|Roof sheathing"))
        assertTrue(has(dec2.getValue("Roof").itemsHigh!!, "Parapet|Roof Age"))
    }

    @Test fun savedChecklist_takesTheNewOrderAndLines() {
        val up = upgrade(mapOf("Roof" to old("Roof"), "Attic" to old("Attic")))!!
        val defs = ChecklistEngine.upgradePickers(up, config.sections)
        assertEquals(sigs(high("Roof")), sigs(defs.getValue("Roof").itemsHigh!!))
        assertEquals(sigs(cur("Roof").items), sigs(defs.getValue("Roof").items))
        assertEquals(sigs(high("Attic")), sigs(defs.getValue("Attic").itemsHigh!!))
        // Running it again changes nothing.
        assertNull(upgrade(up))
    }

    @Test fun roofStandard_reorderOnly_isUpgraded() {
        val r = old("Roof")
        assertEquals(sigs(cur("Roof").items).toSet(), sigs(r.items).toSet()) // same lines, other order
        val up = upgrade(mapOf("Roof" to r.copy(itemsHigh = high("Roof"))))!!
        assertEquals(cur("Roof").items.map { it.q }, up.getValue("Roof").items.map { it.q })
    }

    @Test fun notUpgraded_companyEdits_foreignLines_alreadyCurrent() {
        assertNull(upgrade(mapOf("Roof" to old("Roof")), noMerge = setOf("Roof")))
        val edited = old("Attic").let { it.copy(itemsHigh = it.itemsHigh!! + ItemDef(q = "Company question", type = "text")) }
        assertNull(upgrade(mapOf("Attic" to edited)))
        assertNull(upgrade(mapOf("Roof" to cur("Roof"), "Attic" to cur("Attic"))))
        // Sections v1.29.0 didn't restructure (notes, panel brand options) have no frozen list and are left to upgradePickers.
        assertNull(upgrade(mapOf("Electrical" to cur("Electrical"), "Bathroom" to cur("Bathroom"))))
    }

    /* ---------------------------------------------------------------- answers carried over */

    @Test fun roofHigh_movedAnswers_follow() {
        val a = SectionAnswers(values = mapOf("Parapet|Roof Age" to listOf("5 to 10 Years"), "Parapet|Roof Install Workmanship" to listOf("Sloppy"),
            "Parapet|Remaining life estimate" to listOf("8 to 10 Years"), "Parapet|Parapet" to listOf("Reviewed")))
        val (_, ans) = load(mapOf("Roof" to old("Roof")), mapOf("Roof" to a))
        val r = ans.getValue("Roof")
        assertEquals(listOf("5 to 10 Years"), r.values["|Roof Age"])
        assertEquals(listOf("Sloppy"), r.values["|Roof Install Workmanship"])
        assertEquals(listOf("8 to 10 Years"), r.values["|Remaining life estimate"])
        assertEquals(listOf("Reviewed"), r.values["Parapet|Parapet"])
        // Old keys removed: each moved answer exists once, under its new key.
        listOf("Roof Age", "Roof Install Workmanship", "Remaining life estimate").forEach { assertFalse(it, "Parapet|$it" in r.values) }
    }

    @Test fun roofStandard_answersStay() {
        val a = SectionAnswers(values = mapOf("|Roof Age" to listOf("Reviewed"), "|Parapet" to listOf("N/A")))
        val (defs, ans) = load(mapOf("Roof" to old("Roof")), mapOf("Roof" to a))
        assertEquals(cur("Roof").items.map { it.q }, defs.getValue("Roof").items.map { it.q })
        assertEquals(a.values, ans.getValue("Roof").values)
    }

    private val sheathing = SectionAnswers(values = mapOf("Roof Sheathing|Roof sheathing" to listOf("Intact", "Water Damage")))

    private fun assertSheathingMoved(ans: Map<String, SectionAnswers>, section: String) {
        val r = ans.getValue(section)
        assertEquals(listOf("Intact", "Water Damage"), r.values["Roof Sheathing Condition|Roof sheathing condition"])
        assertNull(r.values["Roof Sheathing|Sheathing type"])
        assertFalse("Roof Sheathing|Roof sheathing" in r.values)
    }

    /** A 0.41.x High Detail inspection (v1.28.2 Roof / Attic lists) that already has an answer under a new key keeps it; the old key goes. */
    @Test fun movedAnswers_neverOverwriteTheNewKey_oldKeyRemoved() {
        val roof = SectionAnswers(values = mapOf("Parapet|Roof Age" to listOf("5 to 10 Years"), "|Roof Age" to listOf("0 to 5 Years"),
            "Parapet|Roof Install Workmanship" to listOf("Sloppy"), "|Roof Install Workmanship" to emptyList()))
        val attic = SectionAnswers(values = sheathing.values + ("Roof Sheathing Condition|Roof sheathing condition" to listOf("Fire Damage")))
        val (_, ans) = load(mapOf("Roof" to old("Roof"), "Attic" to old("Attic")), mapOf("Roof" to roof, "Attic" to attic))
        val r = ans.getValue("Roof")
        assertEquals(listOf("0 to 5 Years"), r.values["|Roof Age"])
        assertEquals(emptyList<String>(), r.values["|Roof Install Workmanship"]) // cleared by the inspector stays cleared
        assertFalse("Parapet|Roof Age" in r.values || "Parapet|Roof Install Workmanship" in r.values)
        val a = ans.getValue("Attic")
        assertEquals(listOf("Fire Damage"), a.values["Roof Sheathing Condition|Roof sheathing condition"])
        assertFalse("Roof Sheathing|Roof sheathing" in a.values)
        assertNull(a.values["Roof Sheathing|Sheathing type"])
    }

    /** Only the listed moves, only where the saved list really changed: a company-edited Roof (old list kept) keeps its keys. */
    @Test fun dec2MoveAnswers_onlyWhereTheListChanged() {
        val roof = SectionAnswers(values = mapOf("Parapet|Roof Age" to listOf("5 to 10 Years"), "Parapet|Parapet" to listOf("Reviewed")))
        assertTrue(ChecklistEngine.dec2MoveAnswers(mapOf("Roof" to old("Roof")), mapOf("Roof" to roof)).isEmpty())
        val moved = ChecklistEngine.dec2MoveAnswers(mapOf("Roof" to cur("Roof")), mapOf("Roof" to roof, "Garage" to roof)).getValue("Roof")
        assertEquals(mapOf("|Roof Age" to listOf("5 to 10 Years"), "Parapet|Parapet" to listOf("Reviewed")), moved.values)
    }

    /* ---------------------------------------------------------------- company checklist copies (Manage checklist) */

    @Test fun companyCopies_roofLinesMove_notesWarnsAndRenamesFollow() {
        // A company's High Detail Roof copy saved on 0.41.x (v1.28.2 order) plus one of its own questions at the end.
        val roofCopy = old("Roof").itemsHigh!! + ItemDef(q = "Company question", type = "text")
        fun strip(l: List<ItemDef>) = l.map { it.copy(note = null) }
        val e = ChecklistEngine.upgradeEdits(ChecklistEdits(overrides = mapOf(
            "Roof" to SectionOverride(itemsHigh = roofCopy),
            "Bathroom" to SectionOverride(itemsHigh = strip(high("Bathroom")).filter { it.q != "Wall around Shower" }),
            "Electrical" to SectionOverride(items = oldElectrical().items, itemsHigh = oldElectrical().itemsHigh),
        )), config.sections)
        val roof = e.overrides.getValue("Roof").itemsHigh!!
        assertEquals(sigs(high("Roof")) + "Roof Penetrations|Company question@text", sigs(roof))
        assertEquals(listOf("14% or less is considered dry.", "14% or less is considered dry."),
            ChecklistEngine.keyed(e.overrides.getValue("Bathroom").itemsHigh!!).filter { (k, _) -> k?.startsWith("Moisture Readings|") == true }.map { it.second.note })
        val std = item(e.overrides.getValue("Electrical").items!!, "", "Panel brand")
        // Renamed in place, the company's list otherwise kept (no Challenger / Stab-Lok added to a company's copy).
        assertEquals(stdOld.map { mapOf("Zinsco ⚠" to "Zinsco/GTE", "Federal Pacific ⚠" to "Federal Pacific")[it] ?: it }, std.options)
        assertTrue(std.warns("Zinsco/GTE"))
        assertEquals(mapOf("Zinsco ⚠" to "Zinsco/GTE", "Federal Pacific ⚠" to "Federal Pacific"), std.optionRenames)
        // Running it again changes nothing.
        assertTrue(ChecklistEngine.upgradeEdits(e, config.sections) === e)
    }

    @Test fun attic_roofSheathing_landsOnCondition_notType_from041() {
        val (defs, ans) = load(mapOf("Attic" to old("Attic")), mapOf("Attic 2" to sheathing, "Attic" to sheathing))
        assertEquals(sigs(high("Attic")), sigs(defs.getValue("Attic").itemsHigh!!))
        assertSheathingMoved(ans, "Attic")
        assertSheathingMoved(ans, "Attic 2")
    }

    @Test fun attic_roofSheathing_landsOnCondition_from040() {
        val (defs, ans) = load(mapOf("Attic" to older("Attic")), mapOf("Attic" to sheathing))
        assertEquals(sigs(high("Attic")), sigs(defs.getValue("Attic").itemsHigh!!))
        assertSheathingMoved(ans, "Attic")
    }

    @Test fun attic_dec2Answers_alone() {
        val before = mapOf("Attic" to old("Attic"))
        val after = mapOf("Attic" to cur("Attic"))
        val carried = ChecklistEngine.dec2Answers(before, after, mapOf("Attic" to sheathing))
        assertEquals(listOf("Intact", "Water Damage"), carried.getValue("Attic").values["Roof Sheathing Condition|Roof sheathing condition"])
        assertNull(carried.getValue("Attic").values["Roof Sheathing|Sheathing type"])
        // Then the explicit move removes the old key.
        assertSheathingMoved(carried + ChecklistEngine.dec2MoveAnswers(after, carried), "Attic")
        // An answer already on the new item is never overwritten.
        val both = SectionAnswers(values = sheathing.values + ("Roof Sheathing Condition|Roof sheathing condition" to emptyList()))
        assertEquals(emptyList<String>(), ChecklistEngine.dec2Answers(before, after, mapOf("Attic" to both))["Attic"]?.values?.get("Roof Sheathing Condition|Roof sheathing condition") ?: emptyList<String>())
    }

    /** A company-edited Attic keeps its list; the old item takes the new label in place (renamedFrom), so its answer still shows. */
    @Test fun attic_companyEdited_keepsListAndAnswer() {
        val (defs, ans) = load(mapOf("Attic" to old("Attic")), mapOf("Attic" to sheathing), noMerge = setOf("Attic"))
        val h = defs.getValue("Attic").itemsHigh!!
        assertFalse(has(h, "Roof Sheathing|Sheathing type"))
        assertTrue(has(h, "Roof Sheathing|Roof sheathing condition"))
        assertEquals(listOf("Intact", "Water Damage"), ans.getValue("Attic").values["Roof Sheathing|Roof sheathing condition"])
    }

    /* ---------------------------------------------------------------- panel brand renames, notes, warn marks on saved snapshots */

    private val stdOld = listOf("Square D", "Cutler Hammer", "Eaton", "Siemens", "GE", "Murray", "Zinsco ⚠", "Federal Pacific ⚠", "Pushmatic", "Other")
    private val hdOld = listOf("Square D", "Cutler Hammer", "Challenger", "Bryant", "Leviton", "Eaton", "Siemens", "Sylvania", "GE", "Murray",
        "Westinghouse", "Zinsco", "Federal Pacific", "Bulldog", "Pushmatic", "Fused", "Other")

    /** Electrical as 0.41.x saved it (v1.28.2 options, no warnOptions / optionRenames). */
    private fun oldElectrical() = cur("Electrical").let { s ->
        fun back(l: List<ItemDef>) = l.map { i -> when (i.q) {
            "Panel brand" -> i.copy(options = stdOld, warnOptions = null, optionRenames = null)
            "Brand of panel" -> i.copy(options = hdOld, warnOptions = null, optionRenames = null)
            else -> i
        } }
        s.copy(items = back(s.items), itemsHigh = back(s.itemsHigh!!))
    }

    @Test fun panelBrand_savedAnswers_readAsRenamed() {
        val a = SectionAnswers(values = mapOf("|Panel brand" to listOf("Zinsco ⚠", "Federal Pacific ⚠", "Eaton"), "Hot and Neutral|Brand of panel" to listOf("Zinsco")))
        val (defs, ans) = load(mapOf("Electrical" to oldElectrical()), mapOf("Electrical" to a, "Electrical 2" to a))
        listOf("Electrical", "Electrical 2").forEach { n ->
            val r = ans.getValue(n)
            assertEquals(listOf("Zinsco/GTE", "Federal Pacific", "Eaton"), r.values["|Panel brand"])
            assertEquals(listOf("Zinsco/GTE"), r.values["Hot and Neutral|Brand of panel"])
        }
        val d = defs.getValue("Electrical")
        // The saved option lists take the new text and the added brands, in data order, and the recall marks.
        assertEquals(item(cur("Electrical").items, "", "Panel brand").options, item(d.items, "", "Panel brand").options)
        assertEquals(item(high("Electrical"), "Hot and Neutral", "Brand of panel").options, item(d.itemsHigh!!, "Hot and Neutral", "Brand of panel").options)
        assertTrue(item(d.itemsHigh!!, "Hot and Neutral", "Brand of panel").warns("Zinsco/GTE"))
        // Shown selected: the renamed answer is one of the offered options (no extra chip).
        val hd = item(d.itemsHigh!!, "Hot and Neutral", "Brand of panel")
        assertEquals(hd.options, ChecklistEngine.choiceOptions(hd, emptyMap(), ans.getValue("Electrical").values["Hot and Neutral|Brand of panel"]!!))
        // Unchanged answers and new ones are left alone; running it again changes nothing.
        val again = ChecklistEngine.upgradeAnswers(defs, ans)
        assertTrue(again === ans)
    }

    /** Client Dec 4 (v1.29.1): "Build Restrictions" was meant to be "Builder Restrictions"; a 0.42.0 inspection's saved list and answer take the new text. */
    @Test fun roof_builderRestrictions_renamesSavedAnswers() {
        val old042 = cur("Roof").let { s ->
            fun back(l: List<ItemDef>) = l.map { i -> when (i.q) {
                "Reason (if not walked)" -> i.copy(options = i.options!!.map { if (it == "Builder restrictions") "Build restrictions" else it }, optionRenames = null)
                "If not walked, reason" -> i.copy(options = i.options!!.map { if (it == "Builder Restrictions") "Build Restrictions" else it }, optionRenames = null)
                else -> i
            } }
            s.copy(items = back(s.items), itemsHigh = back(s.itemsHigh!!))
        }
        val a = SectionAnswers(values = mapOf("|Reason (if not walked)" to listOf("Build restrictions"), "|If not walked, reason" to listOf("Heat", "Build Restrictions")))
        val (defs, ans) = load(mapOf("Roof" to old042), mapOf("Roof" to a))
        assertEquals(listOf("Builder restrictions"), ans.getValue("Roof").values["|Reason (if not walked)"])
        assertEquals(listOf("Heat", "Builder Restrictions"), ans.getValue("Roof").values["|If not walked, reason"])
        assertEquals(item(high("Roof"), "", "If not walked, reason").options, item(defs.getValue("Roof").itemsHigh!!, "", "If not walked, reason").options)
        assertEquals(item(cur("Roof").items, "", "Reason (if not walked)").options, item(defs.getValue("Roof").items, "", "Reason (if not walked)").options)
    }

    /** Client Dec 6 (v1.29.2 / v1.29.3): one amp list everywhere, 60, 100, 125, 150, 200, 200+, Unable to determine amperage. */
    @Test fun ampOptions_sameEverywhere() {
        val amps = listOf("60", "100", "125", "150", "200", "200+", "Unable to determine amperage")
        fun opts(items: List<ItemDef>, q: String) = items.filter { it.q == q }.also { assertEquals(1, it.size) }.single().options
        assertEquals(amps, opts(high("Outside Utilities"), "AMP rating"))
        assertEquals(amps, opts(cur("Electrical").items, "Amp load"))
        assertEquals(amps, opts(high("Electrical"), "Amp load"))
        // Client Dec 7 (v1.29.4): the Standard Outside Utilities "AMP Rating" too (was Reviewed / N/A / Concerns).
        assertEquals(amps, opts(cur("Outside Utilities").items, "AMP Rating"))
    }

    /** Client Dec 6 (v1.29.2): an Outside Utilities "AMP rating" of 400 saved by 0.42.x reads as "200+"; a saved "Other" is kept. */
    @Test fun ampRating_saved400_readsAs200plus() {
        val key = ChecklistEngine.keyed(high("Outside Utilities")).first { (_, i) -> i.q == "AMP rating" }.first!!
        val old = cur("Outside Utilities").let { s ->
            s.copy(itemsHigh = s.itemsHigh!!.map { i -> if (i.q == "AMP rating") i.copy(options = listOf("60", "100", "125", "150", "200", "400", "Other"), optionRenames = null) else i })
        }
        val (defs, ans) = load(mapOf("Outside Utilities" to old), mapOf("Outside Utilities" to SectionAnswers(values = mapOf(key to listOf("400")))))
        assertEquals(listOf("200+"), ans.getValue("Outside Utilities").values[key])
        val saved = ChecklistEngine.keyed(defs.getValue("Outside Utilities").itemsHigh!!).first { (k, _) -> k == key }.second
        assertTrue("200+" in saved.options.orEmpty())
        assertTrue("400" !in saved.options.orEmpty())
        val (_, kept) = load(mapOf("Outside Utilities" to old), mapOf("Outside Utilities" to SectionAnswers(values = mapOf(key to listOf("Other")))))
        assertEquals(listOf("Other"), kept.getValue("Outside Utilities").values[key])
    }

    /** Client Dec 6 (v1.29.3): a saved Electrical "Not visible" (Standard) / "Listing not visible" (High) reads as "Unable to determine amperage". */
    @Test fun ampLoad_savedNotVisible_readsAsUnableToDetermine() {
        val u = "Unable to determine amperage"
        val old = cur("Electrical").let { s ->
            fun back(l: List<ItemDef>, was: String) = l.map { i -> if (i.q == "Amp load") i.copy(options = listOf("60", "100", "150", "200", "200+", was), optionRenames = null) else i }
            s.copy(items = back(s.items, "Not visible"), itemsHigh = back(s.itemsHigh!!, "Listing not visible"))
        }
        val std = ChecklistEngine.keyed(cur("Electrical").items).first { (_, i) -> i.q == "Amp load" }.first!!
        val hd = ChecklistEngine.keyed(high("Electrical")).first { (_, i) -> i.q == "Amp load" }.first!!
        val (defs, ans) = load(mapOf("Electrical" to old), mapOf("Electrical" to SectionAnswers(values = mapOf(std to listOf("Not visible"), hd to listOf("Listing not visible")))))
        assertEquals(listOf(u), ans.getValue("Electrical").values[std])
        assertEquals(listOf(u), ans.getValue("Electrical").values[hd])
        assertTrue(u in ChecklistEngine.keyed(defs.getValue("Electrical").itemsHigh!!).first { (k, _) -> k == hd }.second.options.orEmpty())
    }

    /**
     * Client Dec 7 (v1.29.4 `optionsReplace`): an inspection saved before 0.42.3 shows the same amp list as Electrical. Its saved
     * Outside Utilities lists (High: "400" / "Other", Standard: Reviewed / N/A / Concerns) take the current list; answers are kept.
     * A company-edited section keeps its own list.
     */
    @Test fun ampLists_savedInspection_takeCurrentList() {
        val amps = listOf("60", "100", "125", "150", "200", "200+", "Unable to determine amperage")
        val old = cur("Outside Utilities").let { s ->
            s.copy(items = s.items.map { i -> if (i.q == "AMP Rating") i.copy(options = listOf("Reviewed", "N/A", "Concerns"), optionsReplace = null) else i },
                itemsHigh = s.itemsHigh!!.map { i -> if (i.q == "AMP rating") i.copy(options = listOf("60", "100", "125", "150", "200", "400", "Other"), optionRenames = null, optionsReplace = null) else i })
        }
        val hk = ChecklistEngine.keyed(high("Outside Utilities")).first { (_, i) -> i.q == "AMP rating" }.first!!
        val sk = ChecklistEngine.keyed(cur("Outside Utilities").items).first { (_, i) -> i.q == "AMP Rating" }.first!!
        val a = SectionAnswers(values = mapOf(hk to listOf("Other"), sk to listOf("Reviewed")))
        val (defs, ans) = load(mapOf("Outside Utilities" to old), mapOf("Outside Utilities" to a))
        val d = defs.getValue("Outside Utilities")
        assertEquals(amps, d.itemsHigh!!.single { it.q == "AMP rating" }.options)
        assertEquals(amps, d.items.single { it.q == "AMP Rating" }.options)
        assertEquals(listOf("Other"), ans.getValue("Outside Utilities").values[hk])
        assertEquals(listOf("Reviewed"), ans.getValue("Outside Utilities").values[sk])
        // A company-edited section keeps its own list (only the 400 → 200+ rename reaches it).
        val (edited, _) = load(mapOf("Outside Utilities" to old), mapOf("Outside Utilities" to a), noMerge = setOf("Outside Utilities"))
        assertEquals(listOf("60", "100", "125", "150", "200", "200+", "Other"), edited.getValue("Outside Utilities").itemsHigh!!.single { it.q == "AMP rating" }.options)
    }

    @Test fun panelBrand_companyEdited_renamesButKeepsItsList() {
        val (defs, ans) = load(mapOf("Electrical" to oldElectrical()), mapOf("Electrical" to SectionAnswers(values = mapOf("Hot and Neutral|Brand of panel" to listOf("Zinsco")))),
            noMerge = setOf("Electrical"))
        val hd = item(defs.getValue("Electrical").itemsHigh!!, "Hot and Neutral", "Brand of panel")
        assertEquals(hdOld.map { if (it == "Zinsco") "Zinsco/GTE" else it }, hd.options)
        assertEquals(listOf("Zinsco/GTE"), ans.getValue("Electrical").values["Hot and Neutral|Brand of panel"])
        // A company's own checklist copy (Manage checklist) gets the renamed option too, without the added ones.
        val e = ChecklistEngine.upgradeEdits(ChecklistEdits(overrides = mapOf("Electrical" to SectionOverride(itemsHigh = oldElectrical().itemsHigh))), config.sections)
        assertEquals(hd.options, item(e.overrides.getValue("Electrical").itemsHigh!!, "Hot and Neutral", "Brand of panel").options)
    }

    @Test fun notes_reachSavedSnapshots() {
        fun strip(s: SectionDef) = s.copy(items = s.items.map { it.copy(note = null) }, itemsHigh = s.itemsHigh?.map { it.copy(note = null) })
        val names = listOf("Bathroom", "Kitchen", "Laundry Room", "Family Room")
        val defs = ChecklistEngine.upgradePickers(names.associateWith { strip(cur(it)) }, config.sections)
        names.forEach { n -> assertEquals(n, cur(n), defs.getValue(n)) }
        // Also in a company-edited section (display only).
        val edited = ChecklistEngine.upgradePickers(mapOf("Bathroom" to strip(cur("Bathroom"))), config.sections, noMerge = setOf("Bathroom"))
        assertNotNull(item(edited.getValue("Bathroom").itemsHigh!!, "Moisture Readings", "Wall near Sink").note)
    }
}
