#if DEBUG
import Foundation
import UIKit
import SwiftUI
import PDFKit

// DEBUG only. Client Nov 30 (shared v1.28.0) checks:
//   -nov30Seed      create (once) "Riley Tandem" at 77 Tandem Way: High Detail, every changed page, answers stored the way
//                   0.40.1 saved them (old keys: Driveway "Cracked / Buckling", single Walk Ways "Condition", room "Floor ›
//                   Sub Floor", Bedroom "Du-plex", per-page "Overall condition", Plumbing "Leak Detection" …), those sections
//                   done, a Landscaping photo flagged Category 2 and then 1 the way 0.40.1 stored it (two findings), and a
//                   generated report. Builds that predate 0.41.0 can run the same seed (it uses nothing new).
//   -nov30Status    print NOV30TEST lines: the carry-over rules on that inspection (section view and report rows), pure
//                   carry-over cases, company checklist copies, IAQ / Radon decimals, Date of walk through (wizard data and
//                   agreement), and the Summary fix (re-flag Category 2 → 1, regenerated report PDF)
//   -fakeCamera     the Photos page's Camera opens a stand-in camera (Take photo / Cancel) on the simulator, which has none
extension DebugLaunch {
    static let nov30Client = "Riley Tandem"
    static let nov30Address = "77 Tandem Way"
    static let nov30Finding = "Nov30 cracked step"
    /// Seeded in this launch: the load-time cleanup (`AppStore.upgradeStarted`) runs at the next launch.
    @MainActor static var nov30SeededNow = false

    /// Answers as 0.40.1 (shared v1.27.1) stored them, by section and answer key.
    static let nov30OldChoices: [String: [String: [String]]] = [
        "Landscaping": ["Driveway›Cracked / Buckling": ["Yes"], "Walk Ways›Condition": ["Large Cracks"],
                        "Walk Ways›Sections Missing": ["Yes"], "Walk Ways›Any Displacement": ["No"],
                        "Sprinkler System›Overall condition": ["Good"]],
        "Exterior Walls": ["Lighting›Overall condition": ["Good"]],
        "Garage": ["Heating›Overall condition": ["Good"]],
        "Attic": ["Thermal Imaging›Overall condition": ["Good"]],
        "Bathroom 1": ["Floor›Sub Floor": ["Possible multiple layers"], "HVAC›Overall condition": ["Poor"]],
        "Bedroom 1": ["Floor›Sub Floor": ["Hollow"], "›Du-plex": ["Du-plex 1"], "Alarms›Overall condition": ["Good"]],
        "Living Room": ["Floor›Sub Floor": ["Concrete"]],
        "Kitchen": ["Sub Floor›Sub floor": ["Solid"], "Sub Floor›Possible multiple layers": ["No"]],
        "Dining Room": ["Sub Floor›Sub floor": ["Hollow"]],
        "Laundry Room": ["Sub Floor›Sub floor": ["Ply Wood"], "Alarms›Overall condition": ["Poor"]],
        "Storage Room": ["Sub Floor›Sub floor": ["Concrete"]],
        "Plumbing": ["Leak Detection›Leak detection system installed": ["Yes"], "Leak Detection›Auto shut-off installed": ["No"]],
    ]

    @MainActor
    static func nov30Seed(_ store: AppStore, _ id: UUID) -> UUID {
        guard has("-nov30Seed") || has("-nov30Status") else { return id }
        if let found = store.inspections.first(where: { $0.clientName == nov30Client }) { return found.id }
        guard has("-nov30Seed") else { return id }
        var d = store.newInspectionDraft()
        d.fields["Client name"] = nov30Client
        d.fields["Inspection address"] = nov30Address
        d.fields["Date"] = "2026-11-30"
        d.fields["Time"] = "09:00"
        d.inspType = "Real Estate Sale"
        d.structure = "Single Family"
        d.depth = .high
        d.rooms = ["Attic", "Garage", "Living Room", "Dining Room", "Laundry Room", "Kitchen", "Storage Room"]
        d.counts["bathrooms"] = 1
        d.counts["bedrooms"] = 1
        d.counts["kitchens"] = 1
        d.tests = ["Radon", "Indoor Air Quality"]
        let nid = store.buildChecklist(from: d)
        nov30SeededNow = true
        store.update(nid) { insp in
            for (sec, choices) in nov30OldChoices {
                var a = insp.answers[sec] ?? SectionAnswers()
                for (k, v) in choices { a.choices[k] = v }
                insp.answers[sec] = a
                insp.status[sec] = .done
            }
            var radon = insp.answers["Radon"] ?? SectionAnswers()
            radon.text["›Measured level (pCi/L)"] = "4.1"
            insp.answers["Radon"] = radon
            insp.status["Radon"] = .done
            insp.status["Outside Utilities"] = .done
        }
        // A Landscaping photo flagged Category 2, then flagged again as Category 1: 0.40.1 kept both findings.
        let cat = store.catalog(for: nid).photoCategories("Landscaping", depth: .high).first ?? "Overview"
        let img = UIGraphicsImageRenderer(size: CGSize(width: 640, height: 480)).image { ctx in
            UIColor(red: 0.35, green: 0.55, blue: 0.35, alpha: 1).setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 640, height: 480))
        }
        if let ref = store.addPhoto(nid, section: "Landscaping", category: cat, image: img) {
            store.update(nid) { insp in
                let text = "Walk Ways: \(nov30Finding)"
                insp.findings.append(Finding(category: 2, text: text, section: "Landscaping", photoID: ref.id, custom: text, quick: ""))
                insp.findings.append(Finding(category: 1, text: text, section: "Landscaping", photoID: ref.id, custom: text, quick: ""))
                if let i = insp.photos["Landscaping"]?[cat]?.firstIndex(where: { $0.id == ref.id }) { insp.photos["Landscaping"]?[cat]?[i].flag = 1 }
            }
        }
        Task { @MainActor in
            let info = await store.generateReport(nid)
            print("NOV30TEST seeded \(nov30Address) report=\(info != nil) findings=\(store.inspection(nid)?.findings.map(\.category) ?? [])")
        }
        return nid
    }

    @MainActor
    static func nov30Status(_ store: AppStore, _ id: UUID) {
        guard has("-nov30Status") else { return }
        let cfg = store.config
        var failures = 0
        func check(_ name: String, _ ok: Bool, _ detail: String = "") {
            if !ok { failures += 1 }
            print("NOV30TEST \(ok ? "PASS" : "FAIL") \(name)\(detail.isEmpty ? "" : " | \(detail)")")
        }
        print("NOV30TEST data=\(cfg.version) app=\(Bundle.main.infoDictionary?["CFBundleShortVersionString"] ?? "?") (\(Bundle.main.infoDictionary?["CFBundleVersion"] ?? "?"))")
        check("data 1.28.0 or later", cfg.version.compare("1.28.0", options: .numeric) != .orderedAscending, cfg.version)

        // 1. The seeded (or upgraded) inspection: what each changed page shows and prints.
        if let insp = store.inspections.first(where: { $0.clientName == nov30Client }) {
            let cat = store.catalog(for: insp)
            func view(_ sec: String) -> (keyed: [KeyedItem], a: SectionAnswers) {
                let keyed = ItemKeys.keyed(cat.items(sec, depth: insp.depth).items)
                return (keyed, (insp.answers[sec] ?? SectionAnswers()).migratingLegacy(keyed))
            }
            func has(_ sec: String, _ key: String) -> Bool { view(sec).keyed.contains { $0.id == key } }
            print("NOV30TEST inspection \(insp.addressLine1) version=\(insp.checklistVersion ?? "nil") depth=\(insp.depth.rawValue) sections=\(insp.leafSections.count)")
            for (sec, old) in nov30OldChoices.sorted(by: { $0.key < $1.key }) {
                print("NOV30TEST stored \(sec): \(old.keys.sorted().map { "\($0)=\((insp.answers[sec]?.choices[$0] ?? []).joined(separator: "+"))" }.joined(separator: "; "))")
            }
            let land = view("Landscaping")
            check("Landscaping: Driveway Condition is multi, replaces Cracked / Buckling", land.keyed.first { $0.id == "Driveway›Condition" }.map { $0.item.kind == .multi && $0.item.replaces == ["Cracked / Buckling"] } ?? false)
            check("Landscaping: Cracked / Buckling Yes not carried, kept unshown", (land.a.choices["Driveway›Condition"] ?? []).isEmpty && land.a.choices["Driveway›Cracked / Buckling"] == ["Yes"] && !has("Landscaping", "Driveway›Cracked / Buckling"))
            check("Landscaping: Walk Ways Condition 'Large Cracks' → one-item multi", land.a.choices["Walk Ways›Condition"] == ["Large Cracks"] && land.keyed.first { $0.id == "Walk Ways›Condition" }?.item.kind == .multi)
            check("Landscaping: Sections Missing / Any Displacement / Overall condition item gone", !has("Landscaping", "Walk Ways›Sections Missing") && !has("Landscaping", "Walk Ways›Any Displacement") && !has("Landscaping", "Sprinkler System›Overall condition"))
            check("Landscaping: Wall / Retaining Wall offer Cinder Block", land.keyed.filter { ($0.item.options ?? []).contains("Cinder Block") }.count >= 2)
            check("Landscaping: Driveway type has no Sections missing", !(land.keyed.first { $0.item.q == "Driveway type" }?.item.options ?? []).contains("Sections missing"))
            let bath = view("Bathroom 1"), bed = view("Bedroom 1"), living = view("Living Room")
            check("Bathroom: old 'Possible multiple layers' → Possible multiple layers = Yes", bath.a.choices["Sub Floor›Possible multiple layers"] == ["Yes"] && (bath.a.choices["Sub Floor›Sub floor"] ?? []).isEmpty && bath.a.choices["Floor›Sub Floor"] == nil)
            check("Bathroom: Location without Du-plex", !(bath.keyed.first { $0.id == "›Location" }?.item.options ?? []).contains { $0.hasPrefix("Du-plex") })
            check("Bedroom: old 'Hollow' → Sub floor [Hollow]", bed.a.choices["Sub Floor›Sub floor"] == ["Hollow"] && bed.a.choices["Floor›Sub Floor"] == nil)
            check("Bedroom: Du-plex item gone, old Sub Floor item gone", !has("Bedroom 1", "›Du-plex") && !has("Bedroom 1", "Floor›Sub Floor") && has("Bedroom 1", "Sub Floor›Possible multiple layers"))
            check("Living Room: old 'Concrete' → Sub floor [Concrete]", living.a.choices["Sub Floor›Sub floor"] == ["Concrete"])
            let kitchen = view("Kitchen")
            check("Kitchen: Sub floor is multi, 'Solid' reads as [Solid], PML No kept", kitchen.a.choices["Sub Floor›Sub floor"] == ["Solid"] && kitchen.keyed.first { $0.id == "Sub Floor›Sub floor" }?.item.kind == .multi && kitchen.a.choices["Sub Floor›Possible multiple layers"] == ["No"])
            for s in ["Dining Room", "Laundry Room", "Storage Room"] {
                check("\(s): Sub floor multi with the old answer", view(s).keyed.first { $0.id == "Sub Floor›Sub floor" }?.item.kind == .multi && !(view(s).a.choices["Sub Floor›Sub floor"] ?? []).isEmpty, (view(s).a.choices["Sub Floor›Sub floor"] ?? []).joined())
            }
            let laundry = view("Laundry Room").keyed.map(\.id)
            check("Laundry: Sink item right above Faucet functional", laundry.firstIndex(of: "Sink›Sink").map { laundry.indices.contains($0 + 1) && laundry[$0 + 1] == "Sink›Faucet functional" } ?? false)
            let plumb = view("Plumbing")
            check("Plumbing: answers moved to 'Leak Detection System'", plumb.a.choices["Leak Detection System›Leak detection system installed"] == ["Yes"] && plumb.a.choices["Leak Detection System›Auto shut-off installed"] == ["No"] && plumb.a.choices["Leak Detection›Leak detection system installed"] == nil)
            check("Plumbing: Sewer outflow pipe has Not visible", plumb.keyed.contains { ($0.item.options ?? []).contains("Not visible") })
            let ou = view("Outside Utilities").keyed
            check("Outside Utilities: Service line multi after Electric service, AMP 125, Rain water collection system before tanks",
                  ou.first { $0.item.q == "Service line" }?.item.kind == .multi && ou.contains { ($0.item.options ?? []).contains("125") }
                  && (ou.firstIndex { $0.item.q == "Rain water collection system" }.map { ou[$0 + 1].item.q == "Rain water collection – number of tanks" } ?? false))
            check("Outside Utilities keeps its per-page Overall condition items", ou.contains { $0.item.q == "Overall condition" })
            check("Garage: Manual operation multi, Wiring without Romex, no Overall condition item",
                  view("Garage").keyed.first { $0.item.q == "Manual operation" }?.item.kind == .multi && !view("Garage").keyed.contains { ($0.item.options ?? []).contains("Romex") } && !view("Garage").keyed.contains { $0.item.q == "Overall condition" })
            check("Attic: Roof vents open present", view("Attic").keyed.contains { $0.item.q == "Roof vents open" })
            check("Exterior Walls: Foundation type has Cinder Block", view("Exterior Walls").keyed.contains { ($0.item.options ?? []).contains("Cinder Block") })
            check("Radon: Measured level 2 decimals, 4.1 kept", view("Radon").keyed.first { $0.item.q == "Measured level (pCi/L)" }?.item.numDecimals == 2 && view("Radon").a.text["›Measured level (pCi/L)"] == "4.1")
            check("IAQ: every reading has 3 decimals", view("Indoor Air Quality").keyed.filter { $0.item.kind == .airReading }.allSatisfy { $0.item.decimals == 3 })
            // Moves are stable (a second pass changes nothing).
            for s in nov30OldChoices.keys.sorted() {
                let v = view(s)
                if v.a.migratingLegacy(v.keyed) != v.a { check("\(s): carry-over idempotent", false) }
            }
            // The report prints the moved answers, not the removed items.
            if let data = store.reportData(insp.id) {
                func rows(_ name: String) -> [String] {
                    (data.sections.first { $0.name == name }?.rows ?? []).map { r in
                        switch r.kind { case .header(let h): return "# \(h)"; case .line(let q, let v): return "\(q)=\(v)" }
                    }
                }
                print("NOV30TEST report Landscaping: \(rows("Landscaping").joined(separator: " | "))")
                print("NOV30TEST report Bathroom 1: \(rows("Bathroom 1").joined(separator: " | "))")
                print("NOV30TEST report Bedroom 1: \(rows("Bedroom 1").joined(separator: " | "))")
                print("NOV30TEST report Plumbing: \(rows("Plumbing").joined(separator: " | "))")
                check("report Landscaping: Condition=Large Cracks, no Cracked / Buckling, no Overall condition line",
                      rows("Landscaping").contains("Condition=Large Cracks") && !rows("Landscaping").contains { $0.hasPrefix("Cracked") || $0.hasPrefix("Overall condition") || $0.hasPrefix("Sections Missing") })
                check("report Bathroom 1: Possible multiple layers=Yes under Sub Floor", rows("Bathroom 1").contains("# Sub Floor") && rows("Bathroom 1").contains("Possible multiple layers=Yes") && !rows("Bathroom 1").contains { $0.hasPrefix("Overall condition") })
                check("report Bedroom 1: Sub floor=Hollow, no Du-plex", rows("Bedroom 1").contains("Sub floor=Hollow") && !rows("Bedroom 1").contains { $0.hasPrefix("Du-plex") })
                check("report Plumbing: Leak Detection System lines", rows("Plumbing").contains("# Leak Detection System") && rows("Plumbing").contains("Leak detection system installed=Yes"))
                check("report Kitchen: Sub floor=Solid", rows("Kitchen").contains("Sub floor=Solid"))
                // Summary (item 5): the upgraded inspection lists the photo once, under its current category.
                let photoFindings = insp.findings.filter { $0.photoID != nil }
                if nov30SeededNow {
                    print("NOV30TEST info seeded in this launch: the superseded-finding cleanup runs at the next launch (\(photoFindings.map { "\($0.category)" }.joined(separator: ",")))")
                } else {
                check("upgrade: the photo's superseded Category 2 finding is gone", photoFindings.count == 1 && photoFindings.first?.category == 1, photoFindings.map { "\($0.category)" }.joined(separator: ","))
                check("report data: Category 2 has no copy of it", !data.findings.contains { $0.category == 2 && $0.text.contains(nov30Finding) })
                }
            }
        } else {
            print("NOV30TEST no \(nov30Client) inspection (run with -nov30Seed)")
        }

        // 2. Carry-over rules on hand-made answers.
        let land = ItemKeys.keyed(store.catalog.items("Landscaping", depth: .high).items)
        func walk(_ v: [String]) -> SectionAnswers { var a = SectionAnswers(); a.choices["Walk Ways›Condition"] = v; return a.migratingLegacy(land) }
        check("Walk Ways 'Some Cracks' (no longer an option): not shown, kept aside", walk(["Some Cracks"]).choices["Walk Ways›Condition"] == nil && walk(["Some Cracks"]).choices["Walk Ways›Condition#v1.27"] == ["Some Cracks"])
        check("Walk Ways 'Lifting': not shown", walk(["Lifting"]).choices["Walk Ways›Condition"] == nil)
        check("Walk Ways 'Like New' carries", walk(["Like New"]).choices["Walk Ways›Condition"] == ["Like New"])
        check("Walk Ways multi answer untouched", walk(["Small Cracks", "Displacement"]).choices["Walk Ways›Condition"] == ["Small Cracks", "Displacement"])
        let bed = ItemKeys.keyed(store.catalog.items("Bedroom", depth: .high).items)
        var both = SectionAnswers()
        both.choices["Floor›Sub Floor"] = ["Possible multiple layers"]
        both.choices["Sub Floor›Possible multiple layers"] = ["No"]
        check("Sub Floor 'Possible multiple layers' never overwrites an answer given since", both.migratingLegacy(bed).choices["Sub Floor›Possible multiple layers"] == ["No"])
        var newer = SectionAnswers()
        newer.choices["Floor›Sub Floor"] = ["Solid"]
        newer.choices["Sub Floor›Sub floor"] = ["Concrete", "Ply Wood"]
        check("old Sub Floor never overwrites the new multi answer", newer.migratingLegacy(bed).choices["Sub Floor›Sub floor"] == ["Concrete", "Ply Wood"])
        var none = SectionAnswers(); none.choices["Driveway›Cracked / Buckling"] = ["No"]
        check("Cracked / Buckling No: nothing carried, kept", none.migratingLegacy(land).choices["Driveway›Condition"] == nil && none.migratingLegacy(land).choices["Driveway›Cracked / Buckling"] == ["No"])
        check("fresh answers unchanged", SectionAnswers().migratingLegacy(bed) == SectionAnswers())

        // 3. Company checklist copies saved before v1.28 (Manage checklist edits).
        func oldShape(_ name: String, _ make: ([ItemDef]) -> [ItemDef]) -> SectionDef? {
            guard var s = cfg.sections.first(where: { $0.name == name }) else { return nil }
            s.itemsHigh = make(s.itemsHigh ?? [])
            s.baseItems = (s.items + (s.itemsHigh ?? [])).map(\.editKey)
            return s
        }
        var o = ChecklistOverrides()
        o.sections["Bedroom"] = oldShape("Bedroom") { list in
            var l = list.filter { !($0.header == "Sub Floor" || $0.q == "Sub floor" || $0.q == "Possible multiple layers") }
            if let f = l.firstIndex(where: { $0.header == "Floor" }) {
                l.insert(.question("Sub Floor", options: ["Hollow", "Solid", "Concrete", "Ply Wood", "Possible multiple layers"]), at: f + 1)
            }
            return l
        }
        o.sections["Plumbing"] = oldShape("Plumbing") { $0.map { var i = $0; if i.header == "Leak Detection System" { i.header = "Leak Detection" }; return i } }
        o.sections["Landscaping"] = oldShape("Landscaping") { list in
            list.map { i in
                guard i.q == "Condition", i.replaces != nil else { return i }
                return .question("Cracked / Buckling", options: ["Yes", "No"])
            }
        }
        o.sections["Kitchen"] = oldShape("Kitchen") { $0.map { var i = $0; if i.q == "Sub floor" { i.type = "single" }; return i } }
        let copies = ChecklistCatalog(config: cfg, overrides: o)
        let cb = ItemKeys.keyed(copies.items("Bedroom", depth: .high).items).map(\.id)
        check("copy Bedroom: Sub Floor block added, old Sub Floor item dropped", cb.contains("Sub Floor›Sub floor") && cb.contains("Sub Floor›Possible multiple layers") && !cb.contains("Floor›Sub Floor"))
        let cp = copies.items("Plumbing", depth: .high).items
        check("copy Plumbing: header renamed, not doubled", cp.filter { $0.header == "Leak Detection System" }.count == 1 && !cp.contains { $0.header == "Leak Detection" })
        let cl = ItemKeys.keyed(copies.items("Landscaping", depth: .high).items)
        check("copy Landscaping: Cracked / Buckling swapped for Condition in place", cl.contains { $0.id == "Driveway›Condition" && $0.item.kind == .multi } && !cl.contains { $0.item.q == "Cracked / Buckling" })
        check("copy Kitchen: Sub floor follows to multi", copies.items("Kitchen", depth: .high).items.first { $0.q == "Sub floor" }?.kind == .multi)

        // 4. Decimals (High Detail items carry v1.28's `decimals`; the Standard items print what the data says).
        func numItems(_ name: String, high: Bool) -> [ItemDef] {
            guard let s = cfg.sections.first(where: { $0.name == name }) else { return [] }
            return (high ? (s.itemsHigh ?? []) : s.items).filter { $0.kind == .airReading || $0.kind == .num }
        }
        if let r = numItems("Indoor Air Quality", high: true).first(where: { $0.kind == .airReading }) {
            let k = FieldKind.number(.airReading(r))
            check("IAQ level (High): 0.653 accepted, a 4th decimal refused", k.filter("0.653") == "0.653" && k.filter("0.6534") == "0.653", k.filter("0.6534"))
            check("IAQ level: 0.653 valid", Validator.error(for: "0.653", rule: .opt(.number(.airReading(r)), "Level")) == nil)
        } else { check("IAQ readings found", false) }
        if let r = numItems("Indoor Air Quality", high: false).first(where: { $0.kind == .airReading }) {
            let k = FieldKind.number(.airReading(r))
            print("NOV30TEST info IAQ Standard decimals=\(r.decimals.map(String.init) ?? "nil") 0.6534→\(k.filter("0.6534"))")
            check("IAQ level (Standard): 0.653 accepted", k.filter("0.653") == "0.653")
        }
        if let radon = numItems("Radon", high: true).first(where: { $0.q == "Measured level (pCi/L)" }) {
            let k = FieldKind.number(.checklistItem(radon))
            check("Radon level (High): 0.25 accepted, a 3rd decimal refused", k.filter("0.25") == "0.25" && k.filter("0.257") == "0.25", k.filter("0.257"))
        }
        if let radon = numItems("Radon", high: false).first(where: { $0.q == "Measured level (pCi/L)" }) {
            print("NOV30TEST info Radon Standard decimals=\(radon.decimals.map(String.init) ?? "nil") 0.25→\(FieldKind.number(.checklistItem(radon)).filter("0.25"))")
        }

        // 5. Date of walk through.
        let step1 = cfg.wizard.step1.map(\.label)
        let di = step1.firstIndex(of: "Date of walk through"), ti = step1.firstIndex(of: "Time of walk through")
        check("wizard step 1: Date of walk through (optional date) right before Time of walk through",
              di != nil && ti == di! + 1 && cfg.wizard.step1[di!].type == "date" && cfg.wizard.step1[di!].optional == true)
        guard let doc = InspectionAgreement.bundled else { print("NOV30TEST done failures=\(failures + 1)"); return }
        let base = AgreementContent.vims(doc, company: store.company.name, stateCode: "UT", stateName: { cfg.stateName($0) ?? $0 })
        func walkLine(_ make: (inout Inspection) -> Void) -> String {
            var d = store.newInspectionDraft()
            d.fields["Date"] = "2026-11-30"; d.fields["Time"] = "09:00"
            make(&d)
            let lines = store.agreementFill(d).apply(to: base).formLines.map(AgreementFill.plain)
            return lines.first { $0.contains("walk through") } ?? ""
        }
        let same = walkLine { $0.fields[Inspection.walkThroughField] = "14:15"; $0.fields[Inspection.walkThroughDateField] = "2026-11-30" }
        let other = walkLine { $0.fields[Inspection.walkThroughField] = "14:15"; $0.fields[Inspection.walkThroughDateField] = "2026-12-01" }
        let blank = walkLine { $0.fields[Inspection.walkThroughField] = "14:15" }
        let dateOnly = walkLine { $0.fields[Inspection.walkThroughDateField] = "2026-12-01" }
        print("NOV30TEST walk: \(other)")
        check("walk-through same day: time only", same.hasSuffix("Time of walk through 2:15 PM"), same)
        check("walk-through blank date: time only", blank.hasSuffix("Time of walk through 2:15 PM"), blank)
        check("walk-through another day: date beside the time", other.hasSuffix("Time of walk through Dec 1, 2026 2:15 PM"), other)
        check("walk-through date without a time: the date", dateOnly.hasSuffix("Time of walk through Dec 1, 2026"), dateOnly)
        check("walk-through nothing set: blank stays", walkLine { _ in }.contains("walk through ____"))

        // 6. Summary: re-flag a photo finding from Category 2 to 1 after the report is done (same calls as the markup sheet).
        if let i = store.inspections.first(where: { $0.clientName == nov30Client }), let photo = i.photos["Landscaping"]?.values.flatMap({ $0 }).first {
            let pcat = i.photos["Landscaping"]?.first { $0.value.contains { $0.id == photo.id } }?.key ?? ""
            store.addFinding(i.id, category: 2, custom: "\(nov30Finding) re-flag", section: "Landscaping", photo: (pcat, photo.id))
            Task { @MainActor in
                _ = await store.generateReport(i.id)
                store.addFinding(i.id, category: 1, custom: "\(nov30Finding) re-flag", section: "Landscaping", photo: (pcat, photo.id))
                let now = store.inspection(i.id)!
                let mine = now.findings.filter { $0.photoID == photo.id }
                check("re-flag 2 → 1: one finding, Category 1, photo flag 1", mine.count == 1 && mine.first?.category == 1
                      && now.photos["Landscaping"]?[pcat]?.first { $0.id == photo.id }?.flag == 1, mine.map { "\($0.category)" }.joined(separator: ","))
                check("Summary Category 2 no longer lists it", !now.findings.contains { $0.category == 2 && $0.photoID == photo.id })
                _ = await store.generateReport(i.id)
                if let url = store.reportURL(i.id), let text = PDFDocument(url: url)?.string {
                    let flat = text.replacingOccurrences(of: "\n", with: " ")
                    let summary = flat.range(of: "Summary of Findings", options: .backwards).map { String(flat[$0.upperBound...]) } ?? ""
                    let c1 = summary.range(of: "Category 1"), c2 = summary.range(of: "Category 2")
                    let hit = summary.range(of: "re-flag")
                    print("NOV30TEST pdf summary: \(summary.prefix(400))")
                    check("regenerated PDF: listed once, under Category 1", c1 != nil && c2 != nil && hit != nil && hit!.lowerBound > c1!.upperBound && hit!.lowerBound < c2!.lowerBound
                          && summary.components(separatedBy: "re-flag").count == 2)
                } else { check("regenerated PDF readable", false) }
                // Items: a Concern flagged again changes that item's finding too.
                store.addFinding(i.id, category: 3, custom: "first", section: "Bedroom 1", item: "Ceiling")
                store.addFinding(i.id, category: 1, custom: "second", section: "Bedroom 1", item: "Ceiling")
                let item = store.inspection(i.id)!.findings.filter { $0.section == "Bedroom 1" && $0.item == "Ceiling" }
                check("item Concern flagged again: one finding, the new category and text", item.count == 1 && item.first?.category == 1 && item.first?.custom == "Ceiling: second")
                // A plain section finding is always a new one.
                let plain = { store.inspection(i.id)!.findings.filter { $0.section == "Bedroom 1" && $0.item == nil && $0.photoID == nil }.count }
                let before = plain()
                store.addFinding(i.id, category: 2, custom: "a", section: "Bedroom 1")
                store.addFinding(i.id, category: 2, custom: "b", section: "Bedroom 1")
                check("section findings still add", plain() == before + 2)
                print("NOV30TEST done failures=\(failures)")
            }
        } else {
            print("NOV30TEST done failures=\(failures)")
        }
    }
}

/// -fakeCamera: the simulator has no camera, so the Photos page's Camera opens this stand-in (same callback as
/// `CameraPicker`: an image, or nil for Cancel). Each shot is a numbered test card.
struct DebugFakeCamera: View {
    let category: String
    let onDone: (UIImage?) -> Void
    @Environment(\.dismiss) private var dismiss
    static var shots = 0

    var body: some View {
        VStack(spacing: 24) {
            Text("Test camera").font(.title2.bold()).foregroundStyle(.white)
            Text(category).foregroundStyle(.white.opacity(0.8))
            Spacer()
            Button("Take photo") {
                Self.shots += 1
                let n = Self.shots
                let img = UIGraphicsImageRenderer(size: CGSize(width: 800, height: 600)).image { ctx in
                    UIColor(hue: CGFloat(n % 7) / 7, saturation: 0.5, brightness: 0.7, alpha: 1).setFill()
                    ctx.fill(CGRect(x: 0, y: 0, width: 800, height: 600))
                    ("Test photo \(n)" as NSString).draw(at: CGPoint(x: 60, y: 260), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 72), .foregroundColor: UIColor.white])
                }
                dismiss()
                onDone(img)
            }
            .font(.title3.bold()).padding().frame(maxWidth: .infinity).background(Color.white).foregroundStyle(.black)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            Button("Cancel") { dismiss(); onDone(nil) }
                .font(.title3).foregroundStyle(.white).frame(minHeight: 44)
        }
        .padding(30)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.black.ignoresSafeArea())
    }
}
#endif
