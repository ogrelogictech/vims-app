import Foundation

/// Client Dec 2 (shared v1.29.0, `_dec2About`): what the app does with answers an inspection saved before the checklist
/// changed (0.41.x). Like `Nov30Legacy`, nothing here changes the stored format; the moves happen when a section is opened
/// or printed (`SectionAnswers.migratingLegacy`) and are saved with the next edit.
///
/// - Roof (High Detail): Roof Install Workmanship, Roof Age and Remaining life estimate moved up to right after No. Layers,
///   out of the "Parapet" sub-header, so their answer keys lost the "Parapet" part (`movedItems`).
/// - Attic (High Detail): the old "Roof Sheathing" › "Roof sheathing" item is now "Roof Sheathing Condition" › "Roof sheathing
///   condition" (`renamedFrom: "Roof sheathing"`): both the question and its sub-header changed, so `migratingRenamed` also
///   finds the old label under another sub-header. The new "Roof Sheathing" › "Sheathing type" has no `renamedFrom` and
///   never takes an old answer.
/// - Electrical panel brand: `optionRenames` ("Zinsco" → "Zinsco/GTE"; Standard "Zinsco ⚠" / "Federal Pacific ⚠" →
///   "Zinsco/GTE" / "Federal Pacific"): a saved old option reads as the new one (`migratingOptionRenames`).
/// - Roof "Build Restrictions", moisture `note`, Sheathing type, Stab-Lok / Challenger and `warnOptions` are new; nothing to move.
enum Dec2Legacy {
    /// Old answer key (sub-header › question) → new, for items v1.29 moved to another sub-header.
    static let movedItems: [String: String] = [
        "Parapet›Roof Install Workmanship": "›Roof Install Workmanship",
        "Parapet›Roof Age": "›Roof Age",
        "Parapet›Remaining life estimate": "›Remaining life estimate",
    ]

    /// "Parapet›Roof Age" → ("Parapet", "Roof Age"); "›Roof Age" → (nil, "Roof Age").
    static func split(_ key: String) -> (header: String?, q: String) {
        let parts = key.components(separatedBy: "›")
        let h = parts.count > 1 ? parts[0] : ""
        return (h.isEmpty ? nil : h, parts.last ?? key)
    }

    /// "Roof Sheathing›Roof sheathing#1" → "#1"; no duplicate suffix → "".
    static func dupSuffix(_ key: String) -> String {
        let q = key.components(separatedBy: "›").last ?? key
        if let r = q.range(of: #"#\d+$"#, options: .regularExpression) { return String(q[r]) }
        return ""
    }
}

extension SectionAnswers {
    /// `Dec2Legacy.movedItems`: an answer saved under the old key moves onto the new one (choices, value and detail) when the
    /// current list has the new key and not the old one (a company copy that still has the item in its old place keeps it);
    /// the old key always goes, so a later clear never brings it back.
    func migratingMovedItems(_ keyed: [KeyedItem]) -> SectionAnswers {
        let current = Set(keyed.map(\.id))
        var out = self
        for (old, new) in Dec2Legacy.movedItems where current.contains(new) && !current.contains(old) {
            out.moveAnswer(from: old, to: new)
        }
        return out
    }

    /// Data v1.29 `optionRenames` on a single / multi item: each saved old option is replaced by its new text (a list that
    /// already holds the new one keeps it once, in place). Idempotent.
    func migratingOptionRenames(_ keyed: [KeyedItem]) -> SectionAnswers {
        var out = self
        for k in keyed where [.single, .multi].contains(k.item.kind) {
            guard let renames = k.item.optionRenames, !renames.isEmpty, let saved = out.choices[k.id], !saved.isEmpty else { continue }
            var mapped: [String] = []
            for v in saved {
                let n = renames[v] ?? v
                if !mapped.contains(n) { mapped.append(n) }
            }
            if mapped != saved { out.choices[k.id] = mapped }
        }
        return out
    }

    /// Moves `old`'s choices / value / detail onto `new` when `new` has none; `old` is removed either way.
    mutating func moveAnswer(from old: String, to new: String) {
        guard old != new else { return }
        if let v = choices[old] { if choices[new]?.isEmpty ?? true { choices[new] = v }; choices[old] = nil }
        if let v = text[old] { if text[new]?.isEmpty ?? true { text[new] = v }; text[old] = nil }
        if let v = detail[old] { if detail[new]?.isEmpty ?? true { detail[new] = v }; detail[old] = nil }
    }

    /// Every stored answer key (choices, values, details).
    var storedKeys: Set<String> { Set(choices.keys).union(text.keys).union(detail.keys) }
}
