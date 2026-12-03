package com.vims.app.data

import com.vims.app.util.Filters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Client Nov 30 (shared v1.28.0, `_nov30About`), against the real shared JSON and the frozen v1.27.1 lists the app ships. */
class Nov30RefinementsTest {
    private val config = TestData.config
    private val legacy: Map<String, SectionDef> by lazy {
        val f = listOf("src/main/assets/${ChecklistLoader.LEGACY_NOV30_PATH}", "app/src/main/assets/${ChecklistLoader.LEGACY_NOV30_PATH}").map(::File).first { it.exists() }
        ChecklistLoader.json.decodeFromString(ChecklistLoader.LegacyFile.serializer(), f.readText()).also { assertEquals("1.27.1", it.version) }.sections.associateBy { it.name }
    }
    private fun cur(name: String) = config.section(name)!!
    private fun high(name: String) = cur(name).itemsHigh!!
    /** What 0.40.x saved for a section: its v1.27.1 definition (the current one when v1.28.0 didn't restructure it). */
    private fun old(name: String) = legacy[name]?.let { l -> cur(name).copy(items = l.items.ifEmpty { cur(name).items }, itemsHigh = l.itemsHigh) } ?: cur(name)
    private fun snapshot(vararg names: String) = names.associateWith { old(it) }
    private fun key(items: List<ItemDef>, header: String, q: String) = ChecklistEngine.keyed(items).first { (k, _) -> k == "$header|$q" }.first!!
    private fun item(items: List<ItemDef>, header: String, q: String) = ChecklistEngine.keyed(items).first { (k, _) -> k == "$header|$q" }.second
    private fun upgrade(defs: Map<String, SectionDef>, noMerge: Set<String> = emptySet()) = ChecklistEngine.nov30Upgrade(defs, config.sections, legacy, noMerge)
    private fun sigs(items: List<ItemDef>) = ChecklistEngine.keyed(items).map { (k, i) -> (k ?: "H:${i.header}") + "@" + i.type }

    // Shared v1.28.2 or later (Dec2AdjustmentsTest pins the current version).
    @Test fun data_version() = assertTrue(config.version, config.version.split(".").map { it.toInt() }.let { (a, b, c) -> a > 1 || (a == 1 && (b > 28 || (b == 28 && c >= 2))) })

    /** v1.28.2 (client Dec 1): Detached Garage gets Garage's Manual operation and loses Romex. */
    @Test fun detachedGarage_matchesGarageChanges() {
        val dg = config.sections.first { it.name == "Detached Garage" }.itemsHigh.orEmpty()
        val qs = dg.map { it.q }
        val o = qs.indexOf("Opener operational")
        assertEquals("Manual operation", qs[o + 1])
        org.junit.Assert.assertFalse(dg.first { it.q == "Wiring type" }.options.orEmpty().contains("Romex"))
    }

    /** Client Dec 1: the company phone shows as (385) 383-7776; anything else stays as typed. */
    @Test fun displayPhone_formatsUsNumbers() {
        assertEquals("(385) 383-7776", com.vims.app.util.displayPhone("3853837776"))
        assertEquals("(385) 383-7776", com.vims.app.util.displayPhone("1-385-383-7776"))
        assertEquals("(385) 383-7776", com.vims.app.util.displayPhone("(385) 383-7776"))
        assertEquals("385-383-7776 ext. 12", com.vims.app.util.displayPhone(" 385-383-7776 ext. 12 "))
        assertEquals("", com.vims.app.util.displayPhone(""))
    }

    /** v1.28.1: Radon 2 decimals and Indoor Air Quality 3 decimals at Standard depth too. */
    @Test fun standardDepth_decimals() {
        val radon = config.sections.first { it.name == "Radon" }.items.first { it.q?.startsWith("Measured level") == true }
        assertEquals(2, radon.decimals)
        val iaq = config.sections.first { it.name == "Indoor Air Quality" }.items.filter { it.type == "airReading" }
        org.junit.Assert.assertTrue(iaq.isNotEmpty() && iaq.all { it.decimals == 3 })
    }

    /* ---------------------------------------------------------------- data */

    @Test fun driveway_conditionReplacesCrackedBuckling_walkWaysConditionIsMulti() {
        val l = high("Landscaping")
        val d = item(l, "Driveway", "Condition")
        assertEquals("multi", d.type)
        assertEquals(listOf("Cracked / Buckling"), d.replaces)
        assertEquals(listOf("Like New", "Some Age", "Small Cracks", "Large Cracks", "Sections Missing", "Displacement"), d.options)
        assertEquals("multi", item(l, "Walk Ways", "Condition").type)
        assertEquals(d.options, item(l, "Walk Ways", "Condition").options)
        assertFalse(ChecklistEngine.keyed(l).any { (k, _) -> k == "Walk Ways|Sections Missing" || k == "Walk Ways|Any Displacement" || k == "Driveway|Cracked / Buckling" })
        assertFalse("Sections missing" in item(l, "Driveway", "Driveway").options.orEmpty())
    }

    @Test fun subFloorBlock_onRoomPages() {
        listOf("Bathroom", "Bedroom", "Hallway", "Living Room", "Kitchen", "Dining Room", "Laundry Room", "Storage Room").forEach { n ->
            val s = item(high(n), "Sub Floor", "Sub floor")
            assertEquals(n, "multi", s.type)
            assertEquals(n, listOf("Hollow", "Solid", "Concrete", "Ply Wood"), s.options)
            assertEquals(n, listOf("Yes", "No"), item(high(n), "Sub Floor", "Possible multiple layers").options)
        }
        assertEquals(listOf("Sub Floor"), item(high("Bedroom"), "Sub Floor", "Sub floor").replaces)
        assertFalse(ChecklistEngine.keyed(high("Bedroom")).any { (k, _) -> k?.endsWith("|Du-plex") == true })
    }

    @Test fun overallConditionItem_onlyOutsideUtilitiesAndCooling() {
        val with = config.sections.filter { s -> s.itemsHigh.orEmpty().any { it.q == "Overall condition" } }.map { it.name }.toSet()
        assertTrue(with.all { it == "Outside Utilities" || it.startsWith("Cooling System") })
        assertTrue("Outside Utilities" in with)
    }

    @Test fun decimals_iaq3_radonHigh2() {
        val iaq = high("Indoor Air Quality").filter { it.isAirReading }
        assertEquals(7, iaq.size)
        iaq.forEach { assertEquals(it.q, 3, it.numDecimals) }
        assertEquals(2, high("Radon").first { it.q == "Measured level (pCi/L)" }.numDecimals)
        // The level field's filter keeps 3 decimals (0.653) and no more.
        assertEquals("0.653", Filters.number("0.6534", 3, 99_999.0))
        assertEquals("0.25", Filters.number("0.257", 2, 99_999.0))
    }

    @Test fun wizard_dateOfWalkThrough_optional_beforeTime() {
        val step1 = config.wizard.step1.map { it.label }
        val i = step1.indexOf(WizardSelections.F_WALK_DATE)
        assertTrue(i >= 0)
        assertEquals(WizardSelections.F_WALK_THROUGH, step1[i + 1])
        val f = config.wizard.step1[i]
        assertEquals("date", f.type)
        assertTrue(f.optional)
        assertTrue(config.wizard.step1[i + 1].optional)
    }

    /* ---------------------------------------------------------------- 0.40.x checklists */

    @Test fun legacyLists_areV1271() {
        assertTrue(ChecklistEngine.keyed(legacy.getValue("Landscaping").itemsHigh!!).any { (k, _) -> k == "Driveway|Cracked / Buckling" })
        assertTrue(ChecklistEngine.keyed(legacy.getValue("Bedroom").itemsHigh!!).any { (k, i) -> k == "Floor|Sub Floor" && i.type == "single" })
        assertTrue(legacy.getValue("Plumbing").itemsHigh!!.any { it.header == "Leak Detection" })
    }

    @Test fun savedChecklist_takesTheClientsChanges() {
        val names = arrayOf("Landscaping", "Bedroom", "Kitchen", "Laundry Room", "Plumbing", "Attic", "Garage", "Outside Utilities", "Exterior Walls", "Bathroom")
        val up = upgrade(snapshot(*names))!!
        val defs = ChecklistEngine.upgradePickers(up, config.sections)
        names.forEach { n -> assertEquals(n, sigs(high(n)), sigs(defs.getValue(n).itemsHigh!!)) }
        // Options added since (Cinder Block) still join the kept lines, in data order.
        assertEquals(item(high("Landscaping"), "Wall", "Wall").options, item(defs.getValue("Landscaping").itemsHigh!!, "Wall", "Wall").options)
        assertEquals(item(high("Exterior Walls"), "Foundation", "Foundation type").options, item(defs.getValue("Exterior Walls").itemsHigh!!, "Foundation", "Foundation type").options)
        // Running it again changes nothing.
        assertNull(upgrade(up))
    }

    @Test fun droppedOptions_followTheData_butAStoredAnswerStillShows() {
        val up = upgrade(snapshot("Landscaping", "Bathroom"))!!
        val driveway = item(up.getValue("Landscaping").itemsHigh!!, "Driveway", "Driveway")
        assertFalse("Sections missing" in driveway.options.orEmpty())
        assertEquals(listOf("Poured Concrete", "Pavers", "Dirt/Gravel", "Sections missing"), ChecklistEngine.choiceOptions(driveway, emptyMap(), listOf("Sections missing")))
        assertEquals(driveway.options, ChecklistEngine.choiceOptions(driveway, emptyMap(), listOf("Pavers")))
    }

    @Test fun notUpgraded_companyEdits_foreignLines_unchangedSections() {
        assertNull(upgrade(snapshot("Bedroom"), noMerge = setOf("Bedroom")))
        val edited = old("Bedroom").let { it.copy(itemsHigh = it.itemsHigh!! + ItemDef(q = "Company question", type = "text")) }
        assertNull(upgrade(mapOf("Bedroom" to edited)))
        // A section v1.28.0 didn't restructure (Radon: decimals only) has no frozen list and is left to upgradePickers.
        assertNull(upgrade(mapOf("Radon" to cur("Radon"))))
        // Already current.
        assertNull(upgrade(mapOf("Bedroom" to cur("Bedroom"))))
    }

    /* ---------------------------------------------------------------- answers carried over */

    private fun carry(section: String, values: Map<String, List<String>>, inputs: Map<String, String> = emptyMap(), saved: String = section): SectionAnswers {
        val before = snapshot(section)
        val after = upgrade(before)!!
        val a = SectionAnswers(status = SecStatus.DONE, values = values, inputs = inputs)
        return ChecklistEngine.nov30Answers(before, after, mapOf(saved to a))[saved] ?: a
    }

    @Test fun subFloor_singleAnswer_becomesOneItemList() {
        val r = carry("Bedroom", mapOf("Floor|Sub Floor" to listOf("Hollow")), saved = "Bedroom 2")
        assertEquals(listOf("Hollow"), r.values["Sub Floor|Sub floor"])
        assertNull(r.values["Sub Floor|Possible multiple layers"])
        assertEquals(listOf("Hollow"), r.values["Floor|Sub Floor"]) // old key kept
    }

    @Test fun subFloor_possibleMultipleLayers_becomesYes() {
        val r = carry("Hallway", mapOf("Floor|Sub Floor" to listOf("Possible multiple layers")))
        assertEquals(listOf("Yes"), r.values["Sub Floor|Possible multiple layers"])
        assertNull(r.values["Sub Floor|Sub floor"])
    }

    @Test fun driveway_crackedBuckling_notCarried() {
        val r = carry("Landscaping", mapOf("Driveway|Cracked / Buckling" to listOf("Yes"), "Walk Ways|Sections Missing" to listOf("No")))
        assertNull(r.values["Driveway|Condition"])
        assertEquals(listOf("Yes"), r.values["Driveway|Cracked / Buckling"])
    }

    @Test fun walkWaysCondition_stillAnOption_staysAsOneItem_elseDropped() {
        assertEquals(listOf("Like New"), carry("Landscaping", mapOf("Walk Ways|Condition" to listOf("Like New"))).values["Walk Ways|Condition"])
        assertEquals(listOf("Large Cracks"), carry("Landscaping", mapOf("Walk Ways|Condition" to listOf("Large Cracks"))).values["Walk Ways|Condition"])
        // "Some Cracks" / "Lifting" are no longer offered: not carried.
        assertEquals(emptyList<String>(), carry("Landscaping", mapOf("Walk Ways|Condition" to listOf("Some Cracks"))).values["Walk Ways|Condition"])
    }

    @Test fun kitchenSubFloor_singleToMulti_keepsTheAnswer() {
        val before = snapshot("Kitchen")
        assertEquals("single", item(before.getValue("Kitchen").itemsHigh!!, "Sub Floor", "Sub floor").type)
        val after = upgrade(before)!!
        assertEquals("multi", item(after.getValue("Kitchen").itemsHigh!!, "Sub Floor", "Sub floor").type)
        val a = SectionAnswers(values = mapOf("Sub Floor|Sub floor" to listOf("Hollow")))
        // Still an option: nothing to change, and the multi item reads the stored list as one selected chip.
        assertNull(ChecklistEngine.nov30Answers(before, after, mapOf("Kitchen" to a))["Kitchen"])
    }

    @Test fun leakDetection_headerRenamed_answersMove() {
        val r = carry("Plumbing", mapOf("Leak Detection|Leak detection system installed" to listOf("Yes"), "Leak Detection|Auto shut-off installed" to listOf("No")))
        assertEquals(listOf("Yes"), r.values["Leak Detection System|Leak detection system installed"])
        assertEquals(listOf("No"), r.values["Leak Detection System|Auto shut-off installed"])
    }

    @Test fun removedItems_stayStored_notShown() {
        val r = carry("Bedroom", mapOf("|Du-plex" to listOf("Du-plex 1"), "Alarms|Overall condition" to listOf("Good")))
        assertEquals(listOf("Du-plex 1"), r.values["|Du-plex"])
        val after = upgrade(snapshot("Bedroom"))!!.getValue("Bedroom").itemsHigh!!
        assertFalse(ChecklistEngine.keyed(after).any { (k, _) -> k == "|Du-plex" || k == "Alarms|Overall condition" })
    }

    @Test fun answerAlreadyOnNewItem_neverOverwritten() {
        val r = carry("Bedroom", mapOf("Floor|Sub Floor" to listOf("Hollow"), "Sub Floor|Sub floor" to emptyList()))
        assertEquals(emptyList<String>(), r.values["Sub Floor|Sub floor"]) // cleared by the inspector stays cleared
    }

    /* ---------------------------------------------------------------- decimals on saved snapshots */

    @Test fun savedSnapshots_takeTheNewDecimals() {
        val iaq = cur("Indoor Air Quality").let { s -> s.copy(itemsHigh = s.itemsHigh!!.map { if (it.isAirReading) it.copy(decimals = null) else it }) }
        val radon = cur("Radon").let { s -> s.copy(items = s.items.map { if (it.type == "num") it.copy(decimals = 1) else it }, itemsHigh = s.itemsHigh!!.map { if (it.type == "num") it.copy(decimals = 1) else it }) }
        val defs = ChecklistEngine.upgradePickers(mapOf("Indoor Air Quality" to iaq, "Radon" to radon), config.sections)
        defs.getValue("Indoor Air Quality").itemsHigh!!.filter { it.isAirReading }.forEach { assertEquals(3, it.numDecimals) }
        assertEquals(2, defs.getValue("Radon").itemsHigh!!.first { it.type == "num" }.numDecimals)
        assertEquals(cur("Radon").items.first { it.type == "num" }.numDecimals, defs.getValue("Radon").items.first { it.type == "num" }.numDecimals)
    }

    /* ---------------------------------------------------------------- walk-through date */

    private fun sel(vararg f: Pair<String, String>) = WizardSelections(fields = mapOf(WizardSelections.F_DATE to "2026-11-30", WizardSelections.F_TIME to "09:00") + f)

    @Test fun walkThrough_dateShownOnlyWhenItDiffers() {
        assertEquals("2:00 PM", sel(WizardSelections.F_WALK_THROUGH to "14:00").walkThroughText)
        assertEquals("2:00 PM", sel(WizardSelections.F_WALK_THROUGH to "14:00", WizardSelections.F_WALK_DATE to "2026-11-30").walkThroughText)
        assertEquals("Dec 2, 2026 2:00 PM", sel(WizardSelections.F_WALK_THROUGH to "14:00", WizardSelections.F_WALK_DATE to "2026-12-02").walkThroughText)
        assertEquals("Dec 2, 2026", sel(WizardSelections.F_WALK_DATE to "2026-12-02").walkThroughText)
        assertEquals("", sel().walkThroughText)
    }

    @Test fun agreement_walkThroughLine_carriesTheDate() {
        val i = AgreementFill.input(sel(WizardSelections.F_WALK_THROUGH to "14:00", WizardSelections.F_WALK_DATE to "2026-12-02"), "Jeremy Heath", emptyMap())
        assertEquals("Dec 2, 2026 2:00 PM", AgreementFill.value("Time of walk through", i))
        assertEquals("Nov 30, 2026 9:00 AM", AgreementFill.value("Date and Time of Inspection", i))
    }

    /* ---------------------------------------------------------------- Summary follows the current category */

    private val f2 = Finding("f1", 2, "Cracked tile", "Bathroom", photoId = "p1", createdAt = 1, custom = "Cracked tile", quick = "")

    @Test fun reflaggedPhoto_updatesItsFinding() {
        val list = listOf(f2, Finding("f2", 3, "Other", "Roof", createdAt = 2))
        val e = Findings.existing(list, "Bathroom", "p1", null)
        assertEquals("f1", e?.id)
        val out = Findings.replace(list, e!!.id, 1, "Cracked tile — Safety", "Cracked tile", "Safety")
        assertEquals(2, out.size)
        assertEquals(1, out.first { it.id == "f1" }.cat)
        assertEquals(1L, out.first { it.id == "f1" }.createdAt)
        assertTrue(out.none { it.cat == 2 })
    }

    @Test fun itemConcern_updatesItsFinding_otherSectionsUntouched() {
        val a = Finding("a", 2, "Roof covering: worn", "Roof", item = "Roof covering", custom = "Roof covering: worn")
        val b = Finding("b", 2, "Roof covering", "Garage", item = "Roof covering")
        assertEquals("a", Findings.existing(listOf(a, b), "Roof", null, "Roof covering")?.id)
        assertNull(Findings.existing(listOf(a, b), "Roof", null, "Gutters"))
        assertNull(Findings.existing(listOf(a, b), "Roof", null, null))
    }

    @Test fun savedDuplicates_onlyThePhotosNewestFindingStays() {
        val newer = Finding("f9", 1, "Cracked tile", "Bathroom", photoId = "p1", createdAt = 5)
        val plain = Finding("f3", 2, "Loose rail", "Deck", createdAt = 3)
        val out = Findings.withoutSuperseded(listOf(f2, plain, newer))
        assertNotNull(out)
        assertEquals(listOf("f3", "f9"), out!!.map { it.id })
        assertNull(Findings.withoutSuperseded(listOf(plain, newer)))
    }
}
