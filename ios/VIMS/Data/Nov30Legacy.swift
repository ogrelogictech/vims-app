import Foundation

/// Client Nov 30 (shared v1.28.0, `_nov30About`): what the app does with answers an inspection saved before the checklist
/// changed (0.40.x and earlier). Answers are keyed by sub-header + question (`ItemKeys`), so a renamed sub-header, a
/// replaced question or a single choice that became a multi choice would otherwise lose or mis-show them. Nothing here
/// changes the stored format; the moves happen when a section is opened or printed (`SectionAnswers.migratingLegacy`) and
/// are saved with the next edit, like the earlier `renamedFrom` / IAQ moves.
///
/// - `replaces` on a non-countChoice item (Landscaping Driveway "Condition" replaces "Cracked / Buckling"; the room pages'
///   "Sub floor" replaces the old single "Sub Floor"): an old answer that is one of the new item's options carries over (a
///   one-item list on a multi item); an old answer naming another item of the section that has a "Yes" option (old "Sub
///   Floor" = "Possible multiple layers") answers that item "Yes"; anything else (Driveway "Cracked / Buckling" Yes / No)
///   has no equivalent and stays where it was, unshown.
/// - `singleToMulti`: an old single answer that is still an option is already the one-item list a multi item reads; one that
///   is no longer an option (Walk Ways "Some Cracks", "Lifting") is not shown or printed, and is kept aside under
///   `<key>#v1.27` instead of being deleted.
/// - `headerRenames`: Plumbing "Leak Detection" became "Leak Detection System"; its four answers move with it.
/// - Removed items (the per-page "Overall condition" item, Bedroom "Du-plex", Walk Ways "Sections Missing" / "Any
///   Displacement") simply stop showing and printing; their stored answers are left alone.
enum Nov30Legacy {
    /// New sub-header → the one it was called before v1.28.0. Header items may also carry `renamedFrom` in later data.
    static let headerRenames: [String: String] = ["Leak Detection System": "Leak Detection"]

    /// Answer keys (sub-header › question) of the items v1.28.0 turned from single into multi choice: Landscaping Walk Ways
    /// "Condition" and the Kitchen / Dining / Laundry / Storage Room "Sub floor".
    static let singleToMulti: Set<String> = ["Walk Ways›Condition", "Sub Floor›Sub floor"]

    /// Where an old single answer that is no longer an option is kept (never shown or printed).
    static func asideKey(_ key: String) -> String { key + "#v1.27" }

    /// "Floor›Sub Floor#1" → "Sub Floor".
    static func question(of key: String) -> String {
        var q = key.components(separatedBy: "›").last ?? key
        if let r = q.range(of: #"#[^#›]*$"#, options: .regularExpression) { q = String(q[..<r.lowerBound]) }
        return q
    }
}

extension SectionAnswers {
    /// `Nov30Legacy.headerRenames`: an answer saved under the old sub-header moves onto the same question under the new one
    /// (choices, value and detail) when that has none; the old key always goes, so a later clear never brings it back.
    func migratingRenamedHeaders(_ keyed: [KeyedItem]) -> SectionAnswers {
        let headers = Set(keyed.compactMap(\.item.header))
        var renames: [(new: String, old: String)] = keyed.compactMap { k in
            guard let h = k.item.header, let old = k.item.renamedFrom, old != h else { return nil }
            return (h, old)
        }
        for (new, old) in Nov30Legacy.headerRenames where !renames.contains(where: { $0.new == new }) { renames.append((new, old)) }
        var out = self
        for r in renames where headers.contains(r.new) && !headers.contains(r.old) {
            for k in keyed where !k.item.isHeader && k.id.hasPrefix(r.new + "›") {
                let oldKey = r.old + k.id.dropFirst(r.new.count)
                if let v = out.choices[oldKey] { if out.choices[k.id]?.isEmpty ?? true { out.choices[k.id] = v }; out.choices[oldKey] = nil }
                if let v = out.text[oldKey] { if out.text[k.id]?.isEmpty ?? true { out.text[k.id] = v }; out.text[oldKey] = nil }
                if let v = out.detail[oldKey] { if out.detail[k.id]?.isEmpty ?? true { out.detail[k.id] = v }; out.detail[oldKey] = nil }
            }
        }
        return out
    }

    /// Data v1.28 `replaces` on a question that isn't a countChoice (see `Nov30Legacy`). Old answers are looked for under any
    /// sub-header (the room pages' old "Sub Floor" sat under "Floor"), on keys the current checklist no longer has.
    func migratingReplacedQuestions(_ keyed: [KeyedItem]) -> SectionAnswers {
        guard keyed.contains(where: { $0.item.kind != .countChoice && !($0.item.replaces ?? []).isEmpty }) else { return self }
        let current = Set(keyed.map(\.id))
        var out = self
        for k in keyed where !k.item.isHeader && k.item.kind != .countChoice {
            guard let labels = k.item.replaces, !labels.isEmpty, [.single, .multi].contains(k.item.kind) else { continue }
            let options = k.item.options ?? []
            let header = k.id.components(separatedBy: "›").first ?? ""
            let oldKeys = out.choices.keys.filter { !current.contains($0) && labels.contains(Nov30Legacy.question(of: $0)) }.sorted()
            for ok in oldKeys {
                let old = out.choices[ok] ?? []
                guard !old.isEmpty else { out.choices[ok] = nil; continue }
                var moved = false
                let carried = old.filter(options.contains)
                if !carried.isEmpty {
                    moved = true
                    if out.choices[k.id]?.isEmpty ?? true { out.choices[k.id] = k.item.kind == .single ? [carried[0]] : carried }
                }
                // An old option that is now an item of its own ("Possible multiple layers" Yes / No) answers that item "Yes".
                for v in old where !options.contains(v) {
                    let targets = keyed.filter { $0.item.q == v && $0.item.kind == .single && ($0.item.options ?? []).contains("Yes") }
                    guard let t = targets.first(where: { $0.id.hasPrefix(header + "›") }) ?? targets.first else { continue }
                    moved = true
                    if out.choices[t.id]?.isEmpty ?? true { out.choices[t.id] = ["Yes"] }
                }
                // No equivalent (Driveway "Cracked / Buckling" Yes / No): left where it was, never shown.
                guard moved else { continue }
                out.choices[ok] = nil
                if let d = out.detail[ok] { if out.detail[k.id]?.isEmpty ?? true { out.detail[k.id] = d }; out.detail[ok] = nil }
            }
        }
        return out
    }

    /// `Nov30Legacy.singleToMulti`: a saved single answer that is no longer one of the multi item's options is set aside
    /// (not shown, not printed, not mixed into a new selection); one that still is reads as a one-item list as stored.
    func migratingSingleToMulti(_ keyed: [KeyedItem]) -> SectionAnswers {
        var out = self
        for k in keyed where k.item.kind == .multi && Nov30Legacy.singleToMulti.contains(k.id) {
            guard let v = out.choices[k.id], v.count == 1, let only = v.first, !(k.item.options ?? []).contains(only) else { continue }
            out.choices[Nov30Legacy.asideKey(k.id)] = v
            out.choices[k.id] = nil
        }
        return out
    }
}
