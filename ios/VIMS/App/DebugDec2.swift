#if DEBUG
import Foundation
import UIKit
import PDFKit

// DEBUG only. Client Dec 2 (shared v1.29.0) checks:
//   -dec2Seed       create (once) two inspections with answers stored the way 0.41.x saved them (old keys and options):
//                   "Dana Rafters" at 212 Sheathing Ln, High Detail — Roof's Install Workmanship / Age / Remaining life under
//                   "Parapet", Attic "Roof Sheathing" › "Roof sheathing", Electrical "Brand of panel" = "Zinsco", moisture
//                   readings in Bathroom 1 / Kitchen / Laundry Room / Family Room; and "Sam Breaker" at 48 Breaker Box Rd,
//                   Standard — "Panel brand" = "Zinsco ⚠", "Federal Pacific ⚠", "Eaton". Those sections done, reports
//                   generated. It writes nothing 0.41.x can't, so a 0.41.2 build with this file can run it before an in-place
//                   upgrade. The screen jumper opens Dana Rafters (-dec2Standard: Sam Breaker).
//   -dec2Status     print DEC2TEST lines: what each changed page shows and prints for those inspections, the stored answers
//                   after a section is opened (saved in the new form), pure carry-over cases, company checklist copies saved
//                   before v1.29, and the generated PDF's text (moisture note, Zinsco/GTE with its mark)
extension DebugLaunch {
    static let dec2High = "Dana Rafters"
    static let dec2HighAddress = "212 Sheathing Ln"
    static let dec2Standard = "Sam Breaker"
    static let dec2StandardAddress = "48 Breaker Box Rd"
    static let dec2Note = "14% or less is considered dry."

    /// Answers as 0.41.x (shared v1.28.2) stored them, by section and answer key.
    static let dec2OldHigh: [String: [String: [String]]] = [
        "Roof": ["›Did the Inspector walk the roof": ["No"], "›If not walked, reason": ["Snow Covered"], "›No. Layers": ["1"],
                 "Parapet›Parapet": ["None"], "Parapet›Roof Install Workmanship": ["Sloppy"], "Parapet›Roof Age": ["11 to 17 Years"],
                 "Parapet›Remaining life estimate": ["3 to 5 Years"]],
        "Attic": ["Roof Sheathing›Roof sheathing": ["Visible Cracks", "Water Damage"]],
        "Electrical": ["Hot and Neutral›Brand of panel": ["Zinsco"]],
    ]
    static let dec2OldHighText: [String: [String: String]] = [
        "Bathroom 1": ["Moisture Readings›Wall near Sink": "12", "Moisture Readings›Wall behind Toilet": "18"],
        "Kitchen": ["Sink›Moisture reading around sink (%)": "11"],
        "Laundry Room": ["Sink›Moisture reading around sink (%)": "13"],
        "Family Room": ["Sink›Moisture reading around sink (%)": "9"],
    ]
    static let dec2OldStandard: [String: [String: [String]]] = [
        "Electrical": ["›Panel brand": ["Zinsco ⚠", "Federal Pacific ⚠", "Eaton"]],
        "Roof": ["›Roof Age": ["5 to 10 Years"]],
    ]

    @MainActor
    static func dec2Seed(_ store: AppStore, _ id: UUID) -> UUID {
        guard has("-dec2Seed") || has("-dec2Status") else { return id }
        let want = has("-dec2Standard") ? dec2Standard : dec2High
        if let found = store.inspections.first(where: { $0.clientName == want }) { return found.id }
        guard has("-dec2Seed") else { return id }
        func make(_ client: String, _ address: String, depth: Depth, rooms: [String],
                  choices: [String: [String: [String]]], text: [String: [String: String]]) -> UUID {
            var d = store.newInspectionDraft()
            d.fields["Client name"] = client
            d.fields["Inspection address"] = address
            d.fields["Date"] = "2026-12-02"
            d.fields["Time"] = "09:00"
            d.inspType = "Real Estate Sale"
            d.structure = "Single Family"
            d.depth = depth
            d.rooms = rooms
            d.counts["bathrooms"] = 1
            d.counts["bedrooms"] = 1
            d.counts["kitchens"] = 1
            d.counts["electricalPanels"] = 1
            let nid = store.buildChecklist(from: d)
            store.update(nid) { insp in
                for sec in Set(choices.keys).union(text.keys) {
                    var a = insp.answers[sec] ?? SectionAnswers()
                    for (k, v) in choices[sec] ?? [:] { a.choices[k] = v }
                    for (k, v) in text[sec] ?? [:] { a.text[k] = v }
                    insp.answers[sec] = a
                    insp.status[sec] = .done
                }
            }
            return nid
        }
        let high = make(dec2High, dec2HighAddress, depth: .high, rooms: ["Attic", "Laundry Room", "Kitchen", "Family Room"],
                        choices: dec2OldHigh, text: dec2OldHighText)
        let std = make(dec2Standard, dec2StandardAddress, depth: .standard, rooms: ["Attic"], choices: dec2OldStandard, text: [:])
        Task { @MainActor in
            let a = await store.generateReport(high)
            let b = await store.generateReport(std)
            print("DEC2TEST seeded \(dec2HighAddress) report=\(a != nil), \(dec2StandardAddress) report=\(b != nil)")
        }
        return want == dec2Standard ? std : high
    }

    @MainActor
    static func dec2Status(_ store: AppStore, _ id: UUID) {
        guard has("-dec2Status") else { return }
        let cfg = store.config
        var failures = 0
        func check(_ name: String, _ ok: Bool, _ detail: String = "") {
            if !ok { failures += 1 }
            print("DEC2TEST \(ok ? "PASS" : "FAIL") \(name)\(detail.isEmpty ? "" : " | \(detail)")")
        }
        print("DEC2TEST data=\(cfg.version) app=\(Bundle.main.infoDictionary?["CFBundleShortVersionString"] ?? "?") (\(Bundle.main.infoDictionary?["CFBundleVersion"] ?? "?"))")
        check("data 1.29.0 or later", cfg.version.compare("1.29.0", options: .numeric) != .orderedAscending, cfg.version)

        // 0. The data itself.
        func jsonItems(_ name: String, high: Bool) -> [KeyedItem] {
            guard let s = cfg.sections.first(where: { $0.name == name }) else { return [] }
            return ItemKeys.keyed(high ? (s.itemsHigh ?? []) : s.items)
        }
        let noted = cfg.sections.flatMap { s in (s.items + (s.itemsHigh ?? [])).compactMap { $0.noteText } }
        check("six moisture readings carry the note", noted.count == 6 && noted.allSatisfy { $0 == dec2Note }, "\(noted.count)")
        check("Roof High 'Builder Restrictions', Standard 'Builder restrictions'",
              jsonItems("Roof", high: true).contains { ($0.item.options ?? []).contains("Builder Restrictions") }
              && jsonItems("Roof", high: false).contains { ($0.item.options ?? []).contains("Builder restrictions") })
        let amps = ["60", "100", "125", "150", "200", "200+", "Unable to determine amperage"]
        check("amp options 60…200+, Unable to determine amperage on Outside Utilities 'AMP rating' (High) and Electrical 'Amp load' (both depths)",
              jsonItems("Outside Utilities", high: true).first { $0.item.q == "AMP rating" }?.item.options == amps
              && jsonItems("Electrical", high: true).first { $0.item.q == "Amp load" }?.item.options == amps
              && jsonItems("Electrical", high: false).first { $0.item.q == "Amp load" }?.item.options == amps
              && jsonItems("Outside Utilities", high: false).first { $0.item.q == "AMP Rating" }?.item.options == amps)
        // v1.29.4 `optionsReplace` (client Dec 7): an inspection's saved Outside Utilities list from before takes the current one.
        if let json = cfg.sections.first(where: { $0.name == "Outside Utilities" }) {
            var oldHigh = json.itemsHigh ?? []
            for i in oldHigh.indices where oldHigh[i].q == "AMP rating" { oldHigh[i].options = ["60", "100", "125", "150", "200", "400", "Other"]; oldHigh[i].optionsReplace = nil }
            var oldStd = json.items
            for i in oldStd.indices where oldStd[i].q == "AMP Rating" { oldStd[i].options = ["Reviewed", "N/A", "Concerns"]; oldStd[i].optionsReplace = nil }
            let h = ChecklistCatalog.replacingOptions(ChecklistCatalog.syncingDec2(oldHigh, json: json.itemsHigh ?? []), json: json.itemsHigh ?? [])
            let st = ChecklistCatalog.replacingOptions(oldStd, json: json.items)
            check("saved Outside Utilities amp lists take the current list (High and Standard)",
                  h.first { $0.q == "AMP rating" }?.options == amps && st.first { $0.q == "AMP Rating" }?.options == amps,
                  "\(h.first { $0.q == "AMP rating" }?.options ?? []) / \(st.first { $0.q == "AMP Rating" }?.options ?? [])")
        }

        // 1. The seeded (or upgraded) inspections: what each changed page shows and prints.
        func view(_ insp: Inspection, _ sec: String) -> (keyed: [KeyedItem], a: SectionAnswers) {
            let keyed = ItemKeys.keyed(store.catalog(for: insp).items(sec, depth: insp.depth).items)
            return (keyed, (insp.answers[sec] ?? SectionAnswers()).migratingLegacy(keyed))
        }
        func rows(_ data: ReportData?, _ name: String) -> [ReportRow] { data?.sections.first { $0.name == name }?.rows ?? [] }
        func flat(_ r: [ReportRow]) -> [String] {
            r.map { row in
                switch row.kind { case .header(let h): return "# \(h)"; case .line(let q, let v): return "\(q)=\(v)" }
            }
        }
        if let insp = store.inspections.first(where: { $0.clientName == dec2High }) {
            print("DEC2TEST inspection \(insp.addressLine1) version=\(insp.checklistVersion ?? "nil") depth=\(insp.depth.rawValue)")
            for (sec, old) in dec2OldHigh.sorted(by: { $0.key < $1.key }) {
                print("DEC2TEST stored \(sec): \(old.keys.sorted().map { "\($0)=\((insp.answers[sec]?.choices[$0] ?? []).joined(separator: "+"))" }.joined(separator: "; "))")
            }
            let roof = view(insp, "Roof")
            let ids = roof.keyed.map(\.id)
            check("Roof: Install Workmanship / Age / Remaining life right after No. Layers, before Parapet",
                  ids.firstIndex(of: "›No. Layers").map { Array(ids[($0 + 1)...($0 + 3)]) == ["›Roof Install Workmanship", "›Roof Age", "›Remaining life estimate"] && ids[$0 + 4].hasSuffix("|Parapet") } ?? false,
                  ids.prefix(12).joined(separator: ", "))
            check("Roof: old Parapet answers carried", roof.a.choices["›Roof Install Workmanship"] == ["Sloppy"] && roof.a.choices["›Roof Age"] == ["11 to 17 Years"]
                  && roof.a.choices["›Remaining life estimate"] == ["3 to 5 Years"] && roof.a.choices["Parapet›Roof Age"] == nil && roof.a.choices["Parapet›Parapet"] == ["None"])
            let attic = view(insp, "Attic")
            let ai = attic.keyed.map(\.id)
            check("Attic: Roof Sheathing › Sheathing type, then Roof Sheathing Condition › Roof sheathing condition",
                  ai.firstIndex(of: "Roof Sheathing›Sheathing type").map { i in ai.count > i + 2 && ai[i + 1].hasSuffix("|Roof Sheathing Condition") && ai[i + 2] == "Roof Sheathing Condition›Roof sheathing condition" } ?? false
                  && attic.keyed.first { $0.id == "Roof Sheathing›Sheathing type" }.map { $0.item.kind == .multi && $0.item.options == ["Ply-Wood", "OSB", "RBS", "ZIP"] } ?? false)
            check("Attic: old 'Roof sheathing' answer on the condition item, not on Sheathing type",
                  attic.a.choices["Roof Sheathing Condition›Roof sheathing condition"] == ["Visible Cracks", "Water Damage"]
                  && attic.a.choices["Roof Sheathing›Sheathing type"] == nil && attic.a.choices["Roof Sheathing›Roof sheathing"] == nil)
            let elec = view(insp, "Electrical")
            let brand = elec.keyed.first { $0.id == "Hot and Neutral›Brand of panel" }
            check("Electrical (High): 'Zinsco' reads as 'Zinsco/GTE'", elec.a.choices["Hot and Neutral›Brand of panel"] == ["Zinsco/GTE"])
            check("Electrical (High): warned options + Stab-Lok", brand.map { $0.item.warnOptions == ["Square D", "Challenger", "Zinsco/GTE", "Federal Pacific", "Stab-Lok", "Pushmatic"] && ($0.item.options ?? []).contains("Stab-Lok") && !($0.item.options ?? []).contains("Zinsco") } ?? false)
            let bath = view(insp, "Bathroom 1")
            check("Bathroom 1: the three wall readings carry the note, values kept",
                  bath.keyed.filter { $0.id.hasPrefix("Moisture Readings›") && $0.item.noteText == dec2Note }.count == 3 && bath.a.text["Moisture Readings›Wall near Sink"] == "12")
            for s in ["Kitchen", "Laundry Room", "Family Room"] {
                let v = view(insp, s)
                check("\(s): moisture reading has the note", v.keyed.first { $0.id == "Sink›Moisture reading around sink (%)" }?.item.noteText == dec2Note && v.a.text["Sink›Moisture reading around sink (%)"] != nil)
            }
            for s in dec2OldHigh.keys.sorted() {
                let v = view(insp, s)
                if v.a.migratingLegacy(v.keyed) != v.a { check("\(s): carry-over idempotent", false) }
            }
            // The report prints the moved answers, the note and the recall mark.
            let data = store.reportData(insp.id)
            print("DEC2TEST report Roof: \(flat(rows(data, "Roof")).prefix(12).joined(separator: " | "))")
            print("DEC2TEST report Attic: \(flat(rows(data, "Attic")).joined(separator: " | "))")
            let roofRows = flat(rows(data, "Roof"))
            check("report Roof: Roof Install Workmanship=Sloppy before the Parapet band",
                  (roofRows.firstIndex(of: "Roof Install Workmanship=Sloppy") ?? 99) < (roofRows.firstIndex(of: "# Parapet") ?? -1))
            let atticRows = flat(rows(data, "Attic"))
            check("report Attic: Roof Sheathing Condition › Roof sheathing condition=Visible Cracks, Water Damage, no Sheathing type",
                  atticRows.contains("# Roof Sheathing Condition") && atticRows.contains("Roof sheathing condition=Visible Cracks, Water Damage")
                  && !atticRows.contains { $0.hasPrefix("Sheathing type") || $0.hasPrefix("Roof sheathing=") })
            let er = rows(data, "Electrical").first { if case .line(let q, _) = $0.kind { return q == "Brand of panel" }; return false }
            check("report Electrical: Brand of panel=Zinsco/GTE with a mark after it",
                  er.map { r in if case .line(_, let v) = r.kind { return v == "Zinsco/GTE" && r.marks == [10] }; return false } ?? false)
            let mr = rows(data, "Bathroom 1").first { if case .line(let q, _) = $0.kind { return q == "Wall near Sink" }; return false }
            check("report Bathroom 1: Wall near Sink=12 with the note", mr?.note == dec2Note)
            let unmarked = rows(data, "Roof").allSatisfy { $0.marks.isEmpty && $0.note == nil }
            check("report: rows without note / warnOptions carry neither", unmarked)
        } else {
            print("DEC2TEST no \(dec2High) inspection (run with -dec2Seed)")
        }
        var stdID: UUID?
        if let insp = store.inspections.first(where: { $0.clientName == dec2Standard }) {
            stdID = insp.id
            let elec = view(insp, "Electrical")
            let item = elec.keyed.first { $0.id == "›Panel brand" }?.item
            check("Electrical (Standard): 'Zinsco ⚠' / 'Federal Pacific ⚠' read as the new options",
                  elec.a.choices["›Panel brand"] == ["Zinsco/GTE", "Federal Pacific", "Eaton"], (elec.a.choices["›Panel brand"] ?? []).joined(separator: ", "))
            check("Electrical (Standard): no inline ⚠, Challenger and Stab-Lok listed",
                  item.map { !($0.options ?? []).contains { $0.contains("⚠") } && ($0.options ?? []).contains("Challenger") && ($0.options ?? []).contains("Stab-Lok") } ?? false)
            let r = rows(store.reportData(insp.id), "Electrical").first { if case .line(let q, _) = $0.kind { return q == "Panel brand" }; return false }
            check("report Electrical (Standard): 'Zinsco/GTE, Federal Pacific, Eaton', marks after the first two",
                  r.map { x in if case .line(_, let v) = x.kind { return v == "Zinsco/GTE, Federal Pacific, Eaton" && x.marks == [10, 27] }; return false } ?? false)
        }

        // 2. Opening a section saves its answers in the new form (the section screen's load + save path).
        for (client, secs) in [(dec2High, ["Roof", "Attic", "Electrical"]), (dec2Standard, ["Electrical"])] {
            guard let insp = store.inspections.first(where: { $0.clientName == client }) else { continue }
            for sec in secs {
                let keyed = ItemKeys.keyed(store.catalog(for: insp).items(sec, depth: insp.depth).items)
                store.setAnswers(insp.id, sec, store.prefilled(store.answers(insp.id, sec).migratingLegacy(keyed), insp.id, sec))
            }
        }
        if let insp = store.inspections.first(where: { $0.clientName == dec2High }) {
            let s = { (sec: String, key: String) in insp.answers[sec]?.choices[key] }
            check("saved: Roof under the new keys", s("Roof", "›Roof Age") == ["11 to 17 Years"] && s("Roof", "Parapet›Roof Age") == nil)
            check("saved: Attic condition, old key gone", s("Attic", "Roof Sheathing Condition›Roof sheathing condition") == ["Visible Cracks", "Water Damage"] && s("Attic", "Roof Sheathing›Roof sheathing") == nil && s("Attic", "Roof Sheathing›Sheathing type") == nil)
            check("saved: Brand of panel Zinsco/GTE", s("Electrical", "Hot and Neutral›Brand of panel") == ["Zinsco/GTE"])
        }
        if let i = stdID, let insp = store.inspection(i) {
            check("saved: Panel brand in the new form", insp.answers["Electrical"]?.choices["›Panel brand"] == ["Zinsco/GTE", "Federal Pacific", "Eaton"])
        }

        // 3. Carry-over rules on hand-made answers.
        let attic = ItemKeys.keyed(store.catalog.items("Attic", depth: .high).items)
        var both = SectionAnswers()
        both.choices["Roof Sheathing›Roof sheathing"] = ["Intact"]
        both.choices["Roof Sheathing Condition›Roof sheathing condition"] = ["Separation"]
        let m = both.migratingLegacy(attic)
        check("old 'Roof sheathing' never overwrites a condition given since; old key dropped",
              m.choices["Roof Sheathing Condition›Roof sheathing condition"] == ["Separation"] && m.choices["Roof Sheathing›Roof sheathing"] == nil && m.choices["Roof Sheathing›Sheathing type"] == nil)
        var typeOnly = SectionAnswers()
        typeOnly.choices["Roof Sheathing›Sheathing type"] = ["OSB"]
        typeOnly.choices["Roof Sheathing›Roof sheathing"] = ["Fire Damage"]
        let t = typeOnly.migratingLegacy(attic)
        check("Sheathing type kept, old sheathing goes to the condition", t.choices["Roof Sheathing›Sheathing type"] == ["OSB"] && t.choices["Roof Sheathing Condition›Roof sheathing condition"] == ["Fire Damage"])
        let elecHigh = ItemKeys.keyed(store.catalog.items("Electrical", depth: .high).items)
        var dup = SectionAnswers(); dup.choices["Hot and Neutral›Brand of panel"] = ["Zinsco"]
        check("Zinsco → Zinsco/GTE idempotent", dup.migratingLegacy(elecHigh).migratingLegacy(elecHigh).choices["Hot and Neutral›Brand of panel"] == ["Zinsco/GTE"])
        let elecStd = ItemKeys.keyed(store.catalog.items("Electrical", depth: .standard).items)
        var twice = SectionAnswers(); twice.choices["›Panel brand"] = ["Zinsco ⚠", "Zinsco/GTE", "GE"]
        check("old + new option together: listed once", twice.migratingLegacy(elecStd).choices["›Panel brand"] == ["Zinsco/GTE", "GE"])
        let roof = ItemKeys.keyed(store.catalog.items("Roof", depth: .high).items)
        var newer = SectionAnswers(); newer.choices["Parapet›Roof Age"] = ["25+ Years"]; newer.choices["›Roof Age"] = ["0 to 5 Years"]
        check("old Parapet › Roof Age never overwrites a newer answer", newer.migratingLegacy(roof).choices["›Roof Age"] == ["0 to 5 Years"] && newer.migratingLegacy(roof).choices["Parapet›Roof Age"] == nil)
        check("fresh answers unchanged", SectionAnswers().migratingLegacy(attic) == SectionAnswers())

        // 4. Company checklist copies saved before v1.29 (Manage checklist edits).
        func oldShape(_ name: String, high: Bool = true, _ make: ([ItemDef]) -> [ItemDef]) -> SectionDef? {
            guard var s = cfg.sections.first(where: { $0.name == name }) else { return nil }
            if high { s.itemsHigh = make(s.itemsHigh ?? []) } else { s.items = make(s.items) }
            s.baseItems = (s.items + (s.itemsHigh ?? [])).map(\.editKey).filter { !["Sheathing type", "#Roof Sheathing Condition", "Roof sheathing condition"].contains($0) } + ["Roof sheathing"]
            return s
        }
        var o = ChecklistOverrides()
        o.sections["Roof"] = oldShape("Roof") { list in
            var l = list
            let moved = l.filter { ["Roof Install Workmanship", "Roof Age", "Remaining life estimate"].contains($0.q ?? "") }
            l.removeAll { moved.map(\.q).contains($0.q) }
            if let c = l.firstIndex(where: { $0.header == "Chimney" }) { l.insert(contentsOf: moved, at: c) }
            return l
        }
        o.sections["Attic"] = oldShape("Attic") { list in
            var l = list.filter { $0.q != "Sheathing type" && $0.header != "Roof Sheathing Condition" }
            if let i = l.firstIndex(where: { $0.q == "Roof sheathing condition" }) { l[i].q = "Roof sheathing"; l[i].renamedFrom = nil }
            return l
        }
        o.sections["Electrical"] = oldShape("Electrical", high: false) { list in
            list.map { i in
                guard i.q == "Panel brand" else { return i }
                var x = ItemDef.question("Panel brand", type: "multi", options: ["Square D", "Cutler Hammer", "Eaton", "Siemens", "GE", "Murray", "Zinsco ⚠", "Federal Pacific ⚠", "Pushmatic", "Other"])
                x.warnOptions = nil
                return x
            }
        }
        o.sections["Bathroom"] = oldShape("Bathroom") { $0.map { var i = $0; i.note = nil; return i } }
        let copies = ChecklistCatalog(config: cfg, overrides: o)
        let cr = ItemKeys.keyed(copies.items("Roof", depth: .high).items).map(\.id)
        check("copy Roof: the three items moved up after No. Layers",
              cr.firstIndex(of: "›No. Layers").map { Array(cr[($0 + 1)...($0 + 3)]) } == ["›Roof Install Workmanship", "›Roof Age", "›Remaining life estimate"] && !cr.contains("Parapet›Roof Age"),
              cr.prefix(12).joined(separator: ", "))
        let ca = ItemKeys.keyed(copies.items("Attic", depth: .high).items).map(\.id)
        check("copy Attic: Sheathing type added, Roof sheathing renamed under the new header",
              ca.firstIndex(of: "Roof Sheathing›Sheathing type").map { i in ca.count > i + 2 && ca[i + 1].hasSuffix("|Roof Sheathing Condition") && ca[i + 2] == "Roof Sheathing Condition›Roof sheathing condition" } ?? false,
              ca.filter { $0.contains("heathing") }.joined(separator: ", "))
        let ce = copies.items("Electrical", depth: .standard).items.first { $0.q == "Panel brand" }
        check("copy Electrical: options renamed, warnOptions picked up",
              ce.map { $0.options == ["Square D", "Cutler Hammer", "Eaton", "Siemens", "GE", "Murray", "Zinsco/GTE", "Federal Pacific", "Pushmatic", "Other"] && $0.isWarned("Zinsco/GTE") && $0.isWarned("Square D") } ?? false,
              (ce?.options ?? []).joined(separator: ", "))
        check("copy Bathroom: notes picked up", copies.items("Bathroom", depth: .high).items.filter { $0.noteText == dec2Note }.count == 3)

        // Dec 7 (data v1.30 `reportDelivery`): full-quality report photos again + notice under the report email's signature.
        let dec7Notice = "This inspection report is for the home buyers and their real estate agent only (In NH the buyer only). It should not be distributed beyond those parties without written consent."
        check("Dec 7: reportDelivery.photos = full", cfg.fullQualityReportPhotos)
        if let any = store.inspections.first {
            check("Dec 7: report data uses full-quality photos", store.reportData(any.id)?.fullQualityPhotos == true)
            let mail = store.reportMailDraft(any, pdf: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("dec7.pdf"))
            print("DEC2TEST dec7 mail body: \(mail.body.replacingOccurrences(of: "\n", with: " ⏎ "))")
            check("Dec 7: report email ends with the notice, after the signature", mail.body.hasSuffix("\n\n" + dec7Notice)
                  && mail.body.contains("\(store.company.name)") && !mail.body.hasPrefix(dec7Notice))
        }
        check("Dec 7: notice text from the data", cfg.reportEmailNotice == dec7Notice, cfg.reportEmailNotice)

        // 5. The generated PDF's text.
        guard let hi = store.inspections.first(where: { $0.clientName == dec2High }) else { print("DEC2TEST done failures=\(failures)"); return }
        Task { @MainActor in
            _ = await store.generateReport(hi.id)
            if let url = store.reportURL(hi.id), let text = PDFDocument(url: url)?.string {
                let flatText = text.replacingOccurrences(of: "\n", with: " ")
                check("PDF: moisture note printed under each of the 5 answered readings", flatText.components(separatedBy: dec2Note).count - 1 == 5, "\(flatText.components(separatedBy: dec2Note).count - 1)")
                check("PDF: Zinsco/GTE with its mark, no plain 'Zinsco ⚠'", flatText.contains("Zinsco/GTE\u{202F}▲") || flatText.contains("Zinsco/GTE ▲") || flatText.contains("Zinsco/GTE▲"),
                      flatText.range(of: "Brand of panel").map { String(flatText[$0.lowerBound...].prefix(60)) } ?? "")
                check("PDF: Roof sheathing condition printed", flatText.contains("Roof sheathing condition"))
            } else { check("PDF readable", false) }
            if let s = stdID {
                _ = await store.generateReport(s)
                if let url = store.reportURL(s), let text = PDFDocument(url: url)?.string {
                    let line = text.replacingOccurrences(of: "\n", with: " ")
                    print("DEC2TEST pdf standard: \(line.range(of: "Panel brand").map { String(line[$0.lowerBound...].prefix(80)) } ?? "")")
                    check("PDF (Standard): no 'Zinsco ⚠'", !line.contains("Zinsco ⚠") && line.contains("Zinsco/GTE"))
                }
            }
            print("DEC2TEST done failures=\(failures)")
        }
    }
}
#endif
