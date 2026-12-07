import Foundation

/// Section lookups (JSON + admin overrides) and the checklist builder
/// (mirrors `checklistBuilder` in the shared JSON / buildGroups() in the prototype).
struct ChecklistCatalog {
    let config: ChecklistConfig
    let overrides: ChecklistOverrides
    /// The inspection's wizard room counts (`Inspection.counts`) when this catalog is for one inspection
    /// (`AppStore.catalog(for:)`, the report): v1.12 `optionsFromCount` items list "1"…n from them. nil = company checklist
    /// (Manage checklist), which shows the static options.
    var counts: [String: Int]? = nil
    /// Sections in `overrides` that are an inspection's saved checklist (`Inspection.savedSections`), not the company's
    /// copy: they are used as saved — never swapped to a v1.13 `replaces` item (`AppStore.catalog(for:)`).
    var savedNames: Set<String> = []

    static let customGroups = ["Exterior", "Interior", "Utility", "Testing"]

    /// "Bathroom 2" -> "Bathroom", "Cooling System #2" -> "Cooling System" (`checklistBuilder._notes`, client Nov 6)
    static func baseName(_ name: String) -> String {
        if let r = name.range(of: #"\s+#?\d+$"#, options: .regularExpression) { return String(name[..<r.lowerBound]) }
        return name
    }

    func section(_ name: String) -> SectionDef? {
        let base = Self.baseName(name)
        if let o = overrides.sections[base] {
            return withNewJSONItems(o, saved: savedNames.contains(base))
        }
        if let o = overrides.sections[name] { return withNewJSONItems(o, saved: savedNames.contains(name)) }
        return config.sections.first { $0.name == base } ?? config.sections.first { $0.name == name }
    }

    /// An admin-edited section plus the items the shared JSON added after the edit was saved (`baseItems`), each placed
    /// after the JSON item it follows. Overrides saved before data v1.10 have no `baseItems` and are used as saved
    /// (apart from the v1.12 renames / flags below).
    /// Data v1.13 `replaces`: a company copy (`saved == false`) still holding the old receptacle items gets the combined
    /// item in their place; an inspection's saved checklist (`saved`) keeps them, and `adding` never adds the combined
    /// item next to them.
    private func withNewJSONItems(_ o: SectionDef, saved: Bool = false) -> SectionDef {
        guard let json = config.sections.first(where: { $0.name == o.name }) else { return o }
        var out = o
        let jsonAll = json.items + (json.itemsHigh ?? [])
        out.items = Self.syncingJSONChanges(o.items, json: jsonAll)
        if let mh = o.itemsHigh { out.itemsHigh = Self.syncingJSONChanges(mh, json: jsonAll) }
        // Data v1.29 (client Dec 2): moved items, notes, recall marks and renamed options, matched per depth list (sub-headers).
        out.items = Self.syncingDec2(out.items, json: json.items)
        if let mh = out.itemsHigh { out.itemsHigh = Self.syncingDec2(mh, json: json.itemsHigh ?? []) }
        if saved {
            // v1.29.4 `optionsReplace` (client Dec 7): an inspection's saved list takes the current amp options.
            out.items = Self.replacingOptions(out.items, json: json.items)
            if let mh = out.itemsHigh { out.itemsHigh = Self.replacingOptions(mh, json: json.itemsHigh ?? []) }
        }
        if !saved {
            out.items = Self.swappingReplaced(out.items, json: json.items)
            if let mh = out.itemsHigh { out.itemsHigh = Self.swappingReplaced(mh, json: json.itemsHigh ?? []) }
        }
        if var known = o.baseItems.map(Set.init) {
            // A JSON item renamed since the edit (v1.12 `renamedFrom`) is the same item: not new, and still deleted if the
            // admin had deleted it under its old label.
            for it in jsonAll { if let old = it.previousEditKey, known.contains(old) { known.insert(it.editKey) } }
            out.items = Self.adding(json.items, to: out.items, known: known)
            if let jh = json.itemsHigh, !jh.isEmpty { out.itemsHigh = Self.adding(jh, to: out.itemsHigh ?? [], known: known) }
        }
        // Data v1.28 (client Nov 30): once the list holds a replacing question (the room pages' "Sub floor" block), the old
        // question it replaces under another sub-header ("Floor" › "Sub Floor") goes; its answer moves with
        // `SectionAnswers.migratingReplacedQuestions`.
        out.items = Self.droppingReplaced(out.items, json: json.items)
        if let mh = out.itemsHigh { out.itemsHigh = Self.droppingReplaced(mh, json: json.itemsHigh ?? []) }
        return out
    }

    /// Data v1.12 on a company edit saved earlier: an item still under a label the JSON has since renamed (`renamedFrom`,
    /// e.g. Outside Utilities "Compressor size (sq ft)" → "Compressor size (home sq ft)") takes the new label and keeps
    /// the admin's other changes (its answers move with it, `SectionAnswers.migratingRenamed`); and an item matching a
    /// JSON item that gained `optionsFromCount` / `defaultFromRoomNumber` (Bathroom No. / Bedroom No.) picks those up.
    /// Data v1.16 `typeChangedFrom`: a copy (matched by label, after the rename) saved before the type changed and still of
    /// the old type takes the JSON type and placeholder. Answers stay as they are: an old typed date shows and prints as
    /// typed until a date is picked, an old non-numeric value in a `num` item shows the inline error until corrected.
    static func syncingJSONChanges(_ mine: [ItemDef], json: [ItemDef]) -> [ItemDef] {
        var out = mine
        // Data v1.28 (client Nov 30): a sub-header the JSON renamed (Plumbing "Leak Detection" → "Leak Detection System",
        // `Nov30Legacy.headerRenames`) takes the new name in the copy; its answers move with `migratingRenamedHeaders`.
        for j in json {
            guard let h = j.header, let old = j.renamedFrom ?? Nov30Legacy.headerRenames[h], old != h,
                  !out.contains(where: { $0.header == h }), let i = out.firstIndex(where: { $0.header == old }) else { continue }
            out[i].header = h
        }
        // Data v1.28: Walk Ways "Condition" and the "Sub Floor" › "Sub floor" items became multi choice (`Nov30Legacy.singleToMulti`);
        // a copy still holding them as single choice follows (saved single answers read as one-item lists).
        let jh = headers(json), oh = headers(out)
        for (ji, j) in json.enumerated() where j.kind == .multi && Nov30Legacy.singleToMulti.contains("\(jh[ji] ?? "")›\(j.q ?? "")") {
            for i in out.indices where out[i].header == nil && out[i].q == j.q && oh[i] == jh[ji] && out[i].kind == .single && out[i].typeChangedFrom == nil {
                out[i].type = "multi"
                out[i].typeChangedFrom = "single"     // saved with the copy, so an admin's later choice of type is kept
            }
        }
        for j in json where j.header == nil {
            if let old = j.renamedFrom, let q = j.q, !out.contains(where: { $0.editKey == j.editKey }),
               let i = out.firstIndex(where: { $0.header == nil && $0.q == old }) {
                out[i].q = q
                out[i].renamedFrom = old
            }
            if let from = j.typeChangedFrom {
                for i in out.indices where out[i].header == nil && out[i].q == j.q && out[i].typeChangedFrom == nil && (out[i].type ?? "single") == from {
                    out[i].type = j.type
                    out[i].placeholder = j.placeholder
                    out[i].typeChangedFrom = from
                }
            }
            if j.optionsFromCount != nil || j.defaultFromRoomNumber != nil {
                for i in out.indices where out[i].header == nil && out[i].q == j.q && out[i].kind == .single && out[i].optionsFromCount == nil {
                    out[i].optionsFromCount = j.optionsFromCount
                    out[i].defaultFromRoomNumber = out[i].defaultFromRoomNumber ?? j.defaultFromRoomNumber
                }
            }
        }
        return out
    }

    /// Data v1.29 (client Dec 2) on a company edit saved earlier:
    /// - an item the JSON moved to another sub-header (`Dec2Legacy.movedItems`, Roof's Install Workmanship / Age / Remaining
    ///   life out of "Parapet") moves in the copy too, to right after the JSON item it follows (No. Layers), keeping the admin's
    ///   other changes; a copy without it in the old place (deleted, or moved by the admin) is left alone. Answers follow
    ///   (`SectionAnswers.migratingMovedItems`).
    /// - the matching item (same sub-header and question) picks up `note`, `warnOptions` and `optionRenames` when it has none,
    ///   and its options are renamed per `optionRenames` ("Zinsco" → "Zinsco/GTE"; an old option whose new text is already
    ///   listed is dropped). Options the admin removed are not added back, nor are new JSON options (Stab-Lok).
    static func syncingDec2(_ mine: [ItemDef], json: [ItemDef]) -> [ItemDef] {
        var out = mine
        let jh = headers(json)
        for (ji, j) in json.enumerated() where !j.isHeader {
            guard let q = j.q, let old = Dec2Legacy.movedItems.first(where: { $0.value == "\(jh[ji] ?? "")›\(q)" })?.key else { continue }
            let from = Dec2Legacy.split(old)
            let oh = headers(out)
            guard !out.indices.contains(where: { out[$0].header == nil && out[$0].q == q && oh[$0] == jh[ji] }),
                  let i = out.indices.first(where: { out[$0].header == nil && out[$0].q == q && oh[$0] == from.header }) else { continue }
            let item = out.remove(at: i)
            // After the JSON item this one follows (found in the copy under the same sub-header), else where it was.
            var at = i
            for p in stride(from: ji - 1, through: 0, by: -1) {
                let prev = json[p]
                let ph = headers(out)
                if let x = out.indices.last(where: { out[$0].editKey == prev.editKey && (prev.isHeader || ph[$0] == jh[p]) }) { at = x + 1; break }
            }
            out.insert(item, at: min(at, out.count))
        }
        let oh = headers(out)
        for (ji, j) in json.enumerated() where !j.isHeader && (j.note != nil || j.warnOptions != nil || j.optionRenames != nil) {
            for i in out.indices where out[i].header == nil && out[i].q == j.q && oh[i] == jh[ji] {
                if out[i].note == nil { out[i].note = j.note }
                if out[i].warnOptions == nil { out[i].warnOptions = j.warnOptions }
                if out[i].optionRenames == nil { out[i].optionRenames = j.optionRenames }
                guard let renames = out[i].optionRenames, var opts = out[i].options else { continue }
                var renamed: [String] = []
                for o in opts {
                    let n = renames[o] ?? o
                    if !renamed.contains(n) { renamed.append(n) }
                }
                if renamed != opts { opts = renamed; out[i].options = opts }
            }
        }
        return out
    }

    /// v1.29.4 `optionsReplace`: the matching item (same sub-header, question and kind) of an inspection's saved list takes the
    /// JSON's options. Answers are untouched; one no longer listed still prints as saved.
    static func replacingOptions(_ mine: [ItemDef], json: [ItemDef]) -> [ItemDef] {
        var out = mine
        let jh = headers(json), oh = headers(out)
        for (ji, j) in json.enumerated() where !j.isHeader && j.optionsReplace == true {
            for i in out.indices where out[i].header == nil && out[i].q == j.q && oh[i] == jh[ji] && out[i].kind == j.kind && out[i].options != j.options {
                out[i].options = j.options
                out[i].optionsReplace = true
            }
        }
        return out
    }

    static func adding(_ json: [ItemDef], to mine: [ItemDef], known: Set<String>) -> [ItemDef] {
        var out = mine
        for (i, it) in json.enumerated() where !known.contains(it.editKey) && !out.contains(where: { $0.editKey == it.editKey }) {
            // v1.13 `replaces`: never added to a list that still has any of the items it replaces (a started
            // inspection's saved checklist), so in-progress answers are neither hidden nor duplicated.
            if Self.holdsReplaced(by: it, in: out) { continue }
            var at = i == 0 ? 0 : out.count
            for p in stride(from: i - 1, through: 0, by: -1) {
                if let j = out.lastIndex(where: { $0.editKey == json[p].editKey }) { at = j + 1; break }
            }
            out.insert(it, at: at)
        }
        return out
    }

    /// The sub-header each item sits under (nil before the first header).
    static func headers(_ list: [ItemDef]) -> [String?] {
        var h: String?
        return list.map { it in
            if let x = it.header { h = x }
            return h
        }
    }

    /// An old item `c` (an item with `replaces`) stands in for: a question item whose label is in `replaces` — for a v1.13
    /// countChoice any question that isn't the combined type itself (so an old single-choice "Receptacles" with the same
    /// label is still found); for a v1.28 question (Driveway "Condition", "Sub floor") any question but `c` itself.
    static func isReplaced(_ it: ItemDef, by c: ItemDef) -> Bool {
        guard it.header == nil, (c.replaces ?? []).contains(it.q ?? "") else { return false }
        return c.kind == .countChoice ? it.kind != .countChoice : !(it.kind == c.kind && it.q == c.q)
    }

    /// True when `list` still has any item `c` replaces (anywhere in the list: a saved checklist that contains a replaced
    /// label never gets `c`).
    static func holdsReplaced(by c: ItemDef, in list: [ItemDef]) -> Bool {
        guard c.kind == .countChoice, !(c.replaces ?? []).isEmpty else { return false }
        return list.contains { isReplaced($0, by: c) }
    }

    /// Data v1.13 `replaces` on a company checklist copy: under the combined item's sub-header, its old items (found by
    /// label and type, not label alone) are removed and the combined item takes the place of the first one. A copy that
    /// already has the combined item there, or none of the old items, is left as it is.
    static func swappingReplaced(_ mine: [ItemDef], json: [ItemDef]) -> [ItemDef] {
        var out = mine
        let jh = headers(json)
        for (ji, c) in json.enumerated() where !c.isHeader && !(c.replaces ?? []).isEmpty {
            let h = jh[ji]
            let oh = headers(out)
            if out.indices.contains(where: { oh[$0] == h && out[$0].kind == c.kind && out[$0].q == c.q }) { continue }
            let olds = out.indices.filter { oh[$0] == h && isReplaced(out[$0], by: c) }
            guard let first = olds.first else { continue }
            out[first] = c
            for i in olds.dropFirst().reversed() { out.remove(at: i) }
        }
        return out
    }

    /// Data v1.28 `replaces` on a question (not a countChoice): when `mine` holds the replacing question under its JSON
    /// sub-header, the questions it replaces are removed wherever they sit (the room pages' old "Sub Floor" under "Floor").
    /// A list without the replacing question there (an older company edit, Driveway "Condition" never added) keeps them.
    static func droppingReplaced(_ mine: [ItemDef], json: [ItemDef]) -> [ItemDef] {
        var out = mine
        let jh = headers(json)
        for (ji, c) in json.enumerated() where !c.isHeader && c.kind != .countChoice && !(c.replaces ?? []).isEmpty {
            let oh = headers(out)
            guard out.indices.contains(where: { oh[$0] == jh[ji] && out[$0].kind == c.kind && out[$0].q == c.q }) else { continue }
            out.removeAll { isReplaced($0, by: c) }
        }
        return out
    }

    /// Data v1.13: the checklist an inspection created before 0.25.0 was started with, for a section whose live checklist
    /// now has a combined Receptacles item (`replaces`). The company's copy is kept as stored (it still has the old items);
    /// otherwise the shared JSON section with each combined item put back to the v1.12 items it replaced
    /// (`LegacyReceptacles`), `baseItems` = today's JSON keys so later JSON additions still reach it. nil = the section
    /// isn't affected (nothing to keep).
    func legacySnapshot(_ name: String) -> SectionDef? {
        let base = Self.baseName(name)
        guard let json = config.sections.first(where: { $0.name == base }),
              (json.items + (json.itemsHigh ?? [])).contains(where: { $0.kind == .countChoice && !($0.replaces ?? []).isEmpty })
        else { return nil }
        if var o = overrides.sections[base] {
            o.items = Self.restoringLegacy(o.items, section: base)
            o.itemsHigh = o.itemsHigh.map { Self.restoringLegacy($0, section: base) }
            return o
        }
        var d = json
        d.items = Self.restoringLegacy(json.items, section: base)
        d.itemsHigh = json.itemsHigh.map { Self.restoringLegacy($0, section: base) }
        d.baseItems = jsonItemKeys(base)
        return d
    }

    /// Each combined item with `replaces` back to its v1.12 items (when the list doesn't already hold them).
    static func restoringLegacy(_ list: [ItemDef], section: String) -> [ItemDef] {
        var out: [ItemDef] = []
        let hs = headers(list)
        for (i, it) in list.enumerated() {
            if it.kind == .countChoice, !holdsReplaced(by: it, in: list),
               let old = LegacyReceptacles.oldItems(section: section, header: hs[i], q: it.q ?? "") {
                out += old
            } else {
                out.append(it)
            }
        }
        return out
    }

    /// The JSON item keys an admin edit is saved against (`SectionDef.baseItems`).
    func jsonItemKeys(_ name: String) -> [String]? {
        guard let s = config.sections.first(where: { $0.name == name }) else { return nil }
        return (s.items + (s.itemsHigh ?? [])).map(\.editKey)
    }

    func number(_ name: String) -> Int { section(name)?.number ?? 99 }

    /// How a section number is shown (report contents, PDF section bands): "07"; 99 and up mean "no checklist number"
    /// (Phase 2 sections, Planned Maintenance Recommendations, added sections) and show "—" (matches Android / prototype).
    static func numberLabel(_ n: Int) -> String { n >= 99 ? "—" : String(format: "%02d", n) }

    /// The name shown for a section (data v1.8 `title`, e.g. key "Septic" → "Septic System", "Termite" → "Wood Destroying
    /// Organism Inspection"), keeping a numbered instance's suffix ("Bathroom 2"). The key (`name`) is what inspections,
    /// answers, photos and findings store; only lists, headers, the wizard and the report show this.
    func title(_ name: String) -> String {
        let base = Self.baseName(name)
        let t = [overrides.sections[base]?.title, overrides.sections[name]?.title,
                 config.sections.first { $0.name == base }?.title, config.sections.first { $0.name == name }?.title]
            .compactMap { $0?.trimmingCharacters(in: .whitespaces) }.first { !$0.isEmpty }
        guard let t else { return name }
        return config.sections.contains(where: { $0.name == name }) || base == name ? t : t + name.dropFirst(base.count)
    }

    /// v1.9 `formReport` key of a section ("oir-b1-1802", "wdi"), nil for a normal checklist section.
    func formReport(_ name: String) -> String? {
        section(name)?.formReport ?? config.sections.first { $0.name == Self.baseName(name) }?.formReport
    }

    /// Data v1.8 `reportNote`: paragraphs printed after the section's items, before Overall condition (Radon).
    func reportNote(_ name: String) -> [String] {
        (section(name)?.reportNote ?? config.sections.first { $0.name == Self.baseName(name) }?.reportNote ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    }

    func isForm(_ name: String) -> Bool { section(name)?.isForm ?? false }
    /// Data v1.14 `notes` section (Planned Maintenance Recommendations): optional free-text lines, same at every depth.
    func isNotes(_ name: String) -> Bool {
        (section(name)?.isNotes ?? false) || (config.sections.first { $0.name == Self.baseName(name) }?.isNotes ?? false)
    }

    /// The filled lines of a notes section, in checklist order, trimmed (blank lines left out): what the report prints as
    /// its numbered list (renumbered 1, 2, 3 … with no gaps).
    func notesLines(_ name: String, _ a: SectionAnswers?) -> [String] {
        guard let a else { return [] }
        return ItemKeys.keyed(items(name, depth: .standard).items).compactMap { k in
            guard !k.item.isHeader else { return nil }
            let t = (a.text[k.id] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return t.isEmpty ? nil : t
        }
    }
    func isPhotosOnly(_ name: String) -> Bool { section(name)?.isPhotosOnly ?? false }

    /// Badge text for a form section (`formLabels[form]`).
    func formLabel(_ name: String) -> String? {
        if let r = section(name)?.formReport { return config.formReports?.byKey[r]?.title ?? r }
        guard let f = section(name)?.form else { return nil }
        return config.formLabels?[f] ?? f
    }

    /// Report page structure for an inspection type (`reportLayouts.typeToLayout`).
    func reportLayout(for inspType: String) -> ReportLayout {
        let map = config.reportLayouts?.typeToLayout ?? [:]
        let v = (map[inspType] ?? map["*"] ?? "standard").lowercased()
        if v == "texas" { return .texas }
        if v.contains("4 point") || v.contains("4point") || v.contains("fourpoint") { return .fourPoint }
        return .standard
    }

    /// Extra step-1 fields for an inspection type (`wizard.typeFields`).
    func typeFields(for inspType: String) -> [TypeFieldDef] {
        config.wizard.typeFields?.byType[inspType] ?? []
    }

    /// Items for a depth per `depthRules`: High uses itemsHigh when present, otherwise Standard.
    /// State/insurance form sections ignore depth and always use `items` (`_formNotes`); so do v1.14 `notes` sections.
    func items(_ name: String, depth: Depth) -> (items: [ItemDef], usingHigh: Bool) {
        guard let s = section(name) else { return ([], false) }
        if s.isForm || s.isNotes || isNotes(name) { return (resolvingCounts(s.items), false) }
        if depth == .high, let hi = s.itemsHigh, !hi.isEmpty { return (resolvingCounts(hi), true) }
        return (resolvingCounts(s.items), false)
    }

    /// Data v1.12 `optionsFromCount`: "1"…n from this inspection's room count (minimum 1), so the Bathroom No. options
    /// follow the Bathrooms count (also after it's changed in Inspection info). No count (company checklist, or an
    /// inspection without that key) → the item's static options.
    private func resolvingCounts(_ items: [ItemDef]) -> [ItemDef] {
        guard let counts, items.contains(where: { $0.optionsFromCount != nil }) else { return items }
        return items.map { it in
            guard let key = it.optionsFromCount, it.kind == .single, let n = counts[key] else { return it }
            var r = it
            r.options = (1...max(1, n)).map(String.init)
            return r
        }
    }

    /// Data v1.12 `defaultFromRoomNumber`: the answers a numbered room section ("Bathroom 2") starts with — its Bathroom
    /// No. item pre-answered "2" — keyed like `SectionAnswers.choices`. Empty for a section without a number.
    func roomNumberDefaults(_ name: String, depth: Depth) -> [String: [String]] {
        let base = Self.baseName(name)
        guard base != name, let n = Int(name.dropFirst(base.count).trimmingCharacters(in: .whitespaces)) else { return [:] }
        let list = items(name, depth: isForm(name) ? .standard : depth).items
        guard list.contains(where: { $0.defaultFromRoomNumber == true }) else { return [:] }
        var out: [String: [String]] = [:]
        for k in ItemKeys.keyed(list) where k.item.defaultFromRoomNumber == true && k.item.kind == .single
            && (k.item.options ?? []).contains(String(n)) {
            out[k.id] = [String(n)]
        }
        return out
    }

    func photoCategories(_ name: String, depth: Depth) -> [String] {
        guard let s = section(name) else { return ["Overview", "Concerns"] }
        if s.isNotes || isNotes(name) { return [] }     // v1.14 notes sections have no photos
        if s.isForm { return s.photoCategories.isEmpty ? ["Overview", "Concerns"] : s.photoCategories }
        if depth == .high, let hi = s.photoCategoriesHigh, !hi.isEmpty { return hi }
        return s.photoCategories.isEmpty ? ["Overview", "Concerns"] : s.photoCategories
    }

    /// Admin browse list: JSON groups + custom sections appended to their group.
    func adminGroups() -> [(group: String, sections: [String])] {
        config.sectionGroups.map { g in (g.group, g.sections + (overrides.custom[g.group] ?? [])) }
    }

    /// By section number, then name as before, so existing sections keep their place. Numbers in names compare as numbers, so
    /// copies stay in order, and Cooling System #2 sorts as a copy of Outside Utilities, right after it (`_multipleSystemsAbout`).
    func sortedForReport(_ names: [String]) -> [String] {
        let prefix = "Cooling System "
        func key(_ n: String) -> String { n.hasPrefix(prefix + "#") ? "Outside Utilities " + n.dropFirst(prefix.count) : n }
        return names.sorted { a, b in
            let na = number(a), nb = number(b)
            if na != nb { return na < nb }
            return key(a).localizedStandardCompare(key(b)) == .orderedAscending
        }
    }

    // MARK: Builder

    /// `phaseTypes[type]` when the type has its own layout (Phase 1 / Phase 2 / Texas / 4 Point / Tests Only), else
    /// `standardLayout`. Both use the same entry forms: `link`, fixed `sections`, `always`, `optional` (the options
    /// chosen in the wizard, e.g. Tests Only's `"optional": "testOptions"`, in `checklistOrder`), `order` tokens and `sub`. Admin custom
    /// sections are appended to their group in the standard layout, and to a phase layout's `optional` groups (Tests
    /// Only → Testing). Data v1.10 `areasLockedTypes`: the exterior / room / utility choices never add sections.
    func buildGroups(for insp: Inspection) -> [ChecklistGroup] {
        let builder = config.checklistBuilder
        let phase = builder.phaseTypes[insp.inspType]
        let locked = config.wizard.areasLocked(insp.inspType)
        let built = (phase ?? builder.standardLayout).map { e -> ChecklistGroup in
            if let link = e.link {
                return ChecklistGroup(heading: e.heading, icon: e.icon ?? defaultIcon(e), link: link, sections: [], sub: nil)
            }
            var secs: [String] = e.sections ?? []
            secs += expand(order: e.always ?? [], insp, locked: locked)
            if let opt = e.optional { secs += selected(optionKey: opt, insp, locked: locked) }
            if let order = e.order { secs += expand(order: order, insp, locked: locked) }
            if phase == nil || e.optional != nil { secs += overrides.custom[customGroup(for: e)] ?? [] }
            var sub: ChecklistSubGroup?
            if let s = e.sub {
                var ss = expand(order: s.always ?? [], insp, locked: locked)
                if let opt = s.optional { ss += selected(optionKey: opt, insp, locked: locked) }
                ss += s.then ?? []
                ss += overrides.custom["Utility"] ?? []
                sub = ChecklistSubGroup(heading: s.heading, sections: ss)
            }
            return ChecklistGroup(heading: e.heading, icon: phase != nil ? (e.icon ?? defaultIcon(e)) : e.icon,
                                  link: nil, sections: secs, sub: sub)
        }
        // An admin's own section called "Electrical 2" and the second panel's copy have the same key, so one row.
        var seen = Set<String>()
        return built.map { g in
            var g = g
            g.sections = g.sections.filter { seen.insert($0).inserted }
            if let sub = g.sub { g.sub?.sections = sub.sections.filter { seen.insert($0).inserted } }
            return g
        }
    }

    private func defaultIcon(_ e: LayoutEntry) -> String {
        e.link == "summary" ? "list" : "info"
    }

    private func customGroup(for e: LayoutEntry) -> String {
        switch e.optional {
        case "checklistOrder.exterior", "exteriorOptions": return "Exterior"
        case "checklistOrder.tests", "testOptions": return "Testing"
        case "checklistOrder.utility", "utilityOptions": return "Utility"
        default: return e.order != nil ? "Interior" : e.heading
        }
    }

    /// The wizard options chosen for a builder `optional` key. `locked` (areasLockedTypes): exterior, room and utility
    /// choices are kept on the inspection but add nothing; tests always count.
    private func selected(optionKey: String, _ insp: Inspection, locked: Bool = false) -> [String] {
        let w = config.wizard
        let order = config.checklistBuilder.checklistOrder
        let isTests = optionKey == "checklistOrder.tests" || optionKey == "testOptions"
        if locked, !isTests { return [] }
        // v1.19 `_wizardVsChecklistOrder`: sections follow `checklistOrder`, never the wizard's chips (Tests Only too).
        if isTests { return order.tests.filter { insp.tests.contains($0) } }
        switch optionKey {
        // Client Nov 4 (`_chimneyAbout`): Chimney stays in `checklistOrder.exterior`, once, whether it was saved under
        // `exterior` or chosen under Utility & systems.
        case "checklistOrder.exterior", "exteriorOptions":
            return order.exterior.filter { $0 == Inspection.chimneyOption ? insp.hasChimney : insp.exterior.contains($0) }
        case "checklistOrder.utility", "utilityOptions": return order.utility.filter { insp.utilities.contains($0) }
        case "roomOptions": return w.roomOptions.filter { insp.rooms.contains($0) }
        default: return []
        }
    }

    /// "Garage?" -> included when selected; "Bathroom×bathrooms" -> "Bathroom 1".."Bathroom n". Client Nov 6
    /// (`checklistBuilder._notes`): "Electrical×electricalPanels!" -> "Electrical", "Electrical 2".."Electrical n";
    /// "Cooling System×hvacUnits#" -> "Cooling System #2".."Cooling System #n". A locked type's token adds what it did as a
    /// plain entry: a room chip's nothing, an always section one copy, a '#' token nothing. Client Nov 11: a count of 0 adds
    /// no copy at all ('!' and '#'), so HVAC Units 0 leaves out HVAC Mechanical and every Cooling System #n.
    private func expand(order: [String], _ insp: Inspection, locked: Bool = false) -> [String] {
        var out: [String] = []
        for token in order {
            if token.hasSuffix("?") {
                let n = String(token.dropLast())
                if !locked, insp.rooms.contains(n) { out.append(n) }
            } else if let r = token.range(of: "×") {
                let base = String(token[..<r.lowerBound])
                var key = String(token[r.upperBound...])
                let mark = key.last.flatMap { "!#".contains($0) ? $0 : nil }
                if mark != nil { key.removeLast() }
                let def = config.wizard.roomCounts.first { $0.key == key }
                let n = def.map(insp.roomCount) ?? insp.counts[key] ?? 0
                switch mark {
                case "!":
                    let copies = locked ? (def?.syncsRoom == nil ? 1 : 0) : n
                    if copies > 0 { out.append(base) }
                    out += stride(from: 2, through: copies, by: 1).map { "\(base) \($0)" }
                case "#":
                    if !locked { out += stride(from: 2, through: n, by: 1).map { "\(base) #\($0)" } }
                default:
                    if n > 0 { out += (1...n).map { "\(base) \($0)" } }
                }
            } else {
                out.append(token)
            }
        }
        return out
    }
}

// MARK: - Conditional items (data v1.8 `visibleIf`)

enum ItemVisibility {
    /// The items currently shown for these answers: an item with `visibleIf` is kept only while the item it names (the
    /// first item in the same section with that question) matches — `{q, atLeast: n}` / `{q, includes: o}`.
    /// Hidden items are not shown, not validated and not printed (their saved answers are kept, so they come back if the
    /// condition matches again).
    static func visible(_ keyed: [KeyedItem], answers a: SectionAnswers) -> [KeyedItem] {
        guard keyed.contains(where: { $0.item.visibleIf != nil }) else { return keyed }
        return keyed.filter { k in
            guard let rule = k.item.visibleIf else { return true }
            guard let src = keyed.first(where: { $0.item.q == rule.q && !$0.item.isHeader }) else { return false }
            // v1.13 countChoice: matches the selected options (its counts live in `text`).
            if src.item.kind == .countChoice { return rule.matches(a.choices[src.id] ?? []) }
            return rule.matches(a.choices[src.id] ?? (a.text[src.id].map { [$0] } ?? []))
        }
    }
}

// MARK: - Item keys (stable answer keys: header path + question, deduped)

struct KeyedItem: Identifiable {
    let id: String      // answer key
    let item: ItemDef
}

enum ItemKeys {
    static func keyed(_ items: [ItemDef]) -> [KeyedItem] {
        var header = ""
        var seen: [String: Int] = [:]
        return items.enumerated().map { idx, it in
            if let h = it.header {
                header = h
                return KeyedItem(id: "#h\(idx)|\(h)", item: it)
            }
            let base = "\(header)›\(it.q ?? "")"
            let n = seen[base, default: 0]
            seen[base] = n + 1
            return KeyedItem(id: n == 0 ? base : "\(base)#\(n)", item: it)
        }
    }
}
