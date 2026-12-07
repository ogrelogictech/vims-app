import Foundation

// Models for shared/data/vims-checklists.json — the single source of truth for
// every checklist section/item, wizard option, builder rule, finding category,
// quick comment, cover option, and plan. Loaded from the app bundle at runtime.
// Nothing in here should be hardcoded elsewhere.

struct ChecklistConfig: Decodable {
    let version: String
    let depths: [DepthDef]
    let depthRules: [String: String]
    let overallCondition: [String]
    let overallConditionDefault: String
    let sectionGroups: [SectionGroupDef]
    let sections: [SectionDef]
    let checklistBuilder: BuilderDef
    let wizard: WizardDef
    let findings: FindingsDef
    var covers: CoversDef
    let subscription: SubscriptionDef
    let support: SupportDef
    let sample: SampleDef
    let formLabels: [String: String]?
    let reportLayouts: ReportLayoutsDef?
    /// v1.3: the property State picker (50 states + DC, in display order) and per-state rules.
    let states: [StateDef]?
    let stateRules: StateRulesDef?
    /// v1.9: sections printed as official-style form pages (Wind Mitigation = OIR-B1-1802, Termite = WDI report).
    let formReports: FormReportsDef?
    /// v1.10: feature switches. `sync` false (Phase 1) hides every sync pill, the Settings Sync section and sync wording,
    /// and stops the automatic sync stub; the code stays behind the flag for Phase 2. Missing = false.
    let features: FeaturesDef?
    /// v1.15 (client Oct 30): how the inspection agreement is filled in from the inspection + its Email button.
    let agreementPrefill: AgreementPrefillDef?
    /// v1.30 (client Dec 7): report photo quality and the notice under the report email's signature.
    let reportDelivery: ReportDeliveryDef?

    /// Data v1.30 `reportDelivery.photos` == "full": report photos go in as before 0.41.2 (lossless; large reports are
    /// sent as a link by the mail app). Missing / anything else = the 0.41.2 JPEG photos.
    var fullQualityReportPhotos: Bool { reportDelivery?.photos == "full" }
    /// Data v1.30 `reportDelivery.emailNotice`: printed after the report email's signature ("" = none).
    var reportEmailNotice: String { reportDelivery?.emailNotice?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" }

    /// Data v1.10 `features.sync` (false / absent in Phase 1).
    var syncEnabled: Bool { features?.sync ?? false }
    /// Data v1.17 `features.reportCopy` (false / absent in Phase 1).
    var reportCopyEnabled: Bool { features?.reportCopy ?? false }
    /// Data v1.18 `features.companyJoin` (false / absent in Phase 1): no Join a company, no join code, no extra-inspector
    /// price. The code stays behind the flag for Phase 2.
    var companyJoinEnabled: Bool { features?.companyJoin ?? false }
    /// Data v1.18 `features.planEditing` (false / absent in Phase 1): master admin Plans & pricing is read-only, store prices.
    var planEditingEnabled: Bool { features?.planEditing ?? false }

    /// Keys of JSON objects whose order matters but that Swift dictionaries lose.
    var unitMixOrder: [String] = []
    var coverCategoryOrder: [String] = []

    private enum CodingKeys: String, CodingKey {
        case version, depths, depthRules, overallCondition, overallConditionDefault, sectionGroups, sections,
             checklistBuilder, wizard, findings, covers, subscription, support, sample, formLabels, reportLayouts,
             states, stateRules, formReports, features, agreementPrefill, reportDelivery
    }

    /// `stateRules[code]`, or nil when the state has no special rules (or no state is set).
    func stateRule(_ code: String?) -> StateRuleDef? {
        guard let code, !code.isEmpty else { return nil }
        return stateRules?.byState[code]
    }
    /// Full state name for a USPS code ("OR" -> "Oregon").
    func stateName(_ code: String?) -> String? {
        guard let code, !code.isEmpty else { return nil }
        return states?.first { $0.code == code }?.name
    }
}

/// `features` (v1.10).
/// v1.30 `reportDelivery` (client Dec 7, 2026).
struct ReportDeliveryDef: Decodable { let photos: String?; let emailNotice: String? }

struct FeaturesDef: Decodable { let sync: Bool?; let reportCopy: Bool?; let companyJoin: Bool?; let planEditing: Bool? }

/// `states[]` entry (v1.3).
struct StateDef: Decodable, Hashable { let code: String; let name: String }

/// `stateRules[code]` (v1.3) — see the JSON `_about`:
/// type → auto-select that inspection type; note → info card under the State field;
/// summaryDisclosure → top of the Summary screen + page 1 of the PDF summary; coverNotice → PDF cover line;
/// docs → state documents given with the inspection agreement (View / Send to client + required acknowledgment).
/// agentCopyDefault (v1.4) → initial value of step 1's "Send the report to the real estate agent" (true when absent).
struct StateRuleDef: Decodable, Hashable {
    let type: String?
    let note: String?
    let summaryDisclosure: String?
    let coverNotice: String?
    let docs: [StateDocDef]?
    let agentCopyDefault: Bool?

    var requiredDocs: [StateDocDef] { docs ?? [] }
}

/// A state document; `file` is relative to shared/ (e.g. "legal/state/oregon-….pdf").
struct StateDocDef: Decodable, Hashable {
    let name: String
    let file: String

    /// The bundled PDF (shared/legal is a synchronized group, so the file is copied into the app bundle).
    var bundleURL: URL? {
        let base = ((file as NSString).lastPathComponent as NSString).deletingPathExtension
        let ext = (file as NSString).pathExtension.isEmpty ? "pdf" : (file as NSString).pathExtension
        let dir = (file as NSString).deletingLastPathComponent
        return Bundle.main.url(forResource: base, withExtension: ext)
            ?? Bundle.main.url(forResource: base, withExtension: ext, subdirectory: dir)
            ?? Bundle.main.url(forResource: base, withExtension: ext, subdirectory: (dir as NSString).lastPathComponent)
    }
}

/// `formReports[key]` (v1.9): a section's form report — title, page count, the layout notes it follows.
struct FormReportDef: Decodable, Hashable {
    let title: String
    let source: String?
    let pages: Int?
    let layout: String?
}

/// `formReports`: key ("oir-b1-1802", "wdi") -> definition (the object also carries an "_about" string).
struct FormReportsDef: Decodable {
    let byKey: [String: FormReportDef]

    private struct Key: CodingKey {
        var stringValue: String; var intValue: Int? { nil }
        init?(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { nil }
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        var out: [String: FormReportDef] = [:]
        for k in c.allKeys where !k.stringValue.hasPrefix("_") {
            if let v = try? c.decode(FormReportDef.self, forKey: k) { out[k.stringValue] = v }
        }
        byKey = out
    }
}

/// `stateRules`: state code -> rule (the object also carries an "_about" string).
struct StateRulesDef: Decodable {
    let byState: [String: StateRuleDef]

    private struct Key: CodingKey {
        var stringValue: String; var intValue: Int? { nil }
        init?(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { nil }
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        var out: [String: StateRuleDef] = [:]
        for k in c.allKeys where !k.stringValue.hasPrefix("_") {
            if let v = try? c.decode(StateRuleDef.self, forKey: k) { out[k.stringValue] = v }
        }
        byState = out
    }
}

struct DepthDef: Decodable { let id: String; let label: String }

struct SectionGroupDef: Decodable { let group: String; let sections: [String] }

struct SectionDef: Codable, Hashable {
    var name: String
    var number: Int
    var icon: String?
    var photoCategories: [String]
    var photoCategoriesHigh: [String]?
    var items: [ItemDef]
    var itemsHigh: [ItemDef]?
    /// "texas" | "fourPoint": client-supplied state/insurance form (ignores checklist depth, no overall condition)
    var form: String? = nil
    /// Section with no items: opening it goes straight to its photo screen (Pictures pages)
    var photosOnly: Bool? = nil
    /// v1.7 Indoor Air Quality: the section's `airReading` items print as the client's readings table.
    var airQuality: AirQualityDef? = nil
    /// v1.8 `sectionFields.title`: display name in lists, the wizard and the report ("Septic System" for key "Septic").
    /// `name` stays the stable key saved inspections use.
    var title: String? = nil
    /// v1.8 `sectionFields.reportNote`: paragraphs printed after the section's items, before Overall condition (Radon).
    var reportNote: [String]? = nil
    /// v1.9 `formReport` ("oir-b1-1802" Wind Mitigation, "wdi" Termite): printed as form pages (see `formReports`); like
    /// `form`, the section ignores the checklist depth and has no Overall condition row.
    var formReport: String? = nil
    /// Admin overrides only (Manage checklist → Save, since data v1.10): the shared JSON's item keys (`ItemDef.editKey`, both
    /// tiers) when the edit was saved. Items the JSON gains later (e.g. v1.9.2's Phase 2 shower pan items) are then added
    /// to the edited section instead of being hidden by it; items the admin deleted stay deleted. nil on older overrides.
    var baseItems: [String]? = nil
    /// v1.14 `notes` (client Oct 30, "Planned Maintenance Recommendations"): every item is an optional free-text line; the
    /// section ignores the checklist depth (always `items`), has no Overall condition, photos or Concerns / flag, never
    /// blocks completion, counts toward progress only once something is written, and prints only its filled lines as a
    /// numbered list before the Summary (`_notesSectionAbout`).
    var notes: Bool? = nil

    var isForm: Bool { form != nil || formReport != nil }
    var isPhotosOnly: Bool { photosOnly == true }
    var isNotes: Bool { notes == true }
}

struct ItemDef: Codable, Hashable {
    var q: String?
    var type: String?
    var options: [String]?
    var header: String?
    var placeholder: String?
    /// v1.7 `airReading` (Indoor Air Quality): pollutant code, unit of the measured level, the client's
    /// reference levels and the corrective action printed under the reading in the report table.
    var code: String?
    var unit: String?
    var reference: String?
    var action: String?
    /// v1.8 `itemTypes.visibleIf`: shown only while another item in the same section matches (see `VisibleIf`).
    var visibleIf: VisibleIf? = nil
    /// v1.9 form items: `prefill` (client, street, city, zip, clientPhone, clientEmail, licenseType, initials) fills the
    /// answer when the section is first opened; `formKey` / `formTable` say where the answer prints on the form.
    var prefill: String? = nil
    var formKey: String? = nil
    var formTable: String? = nil
    /// v1.9.1 `num` items: `integer: true` = whole numbers only (number pad, no "."); `decimals: n` = at most n decimal
    /// places (default 2). docs/validation-rules.md "Team QA Oct 22".
    var integer: Bool? = nil
    var decimals: Int? = nil
    /// v1.12 `optionsFromCount` ("bathrooms" / "bedrooms"): a single-choice item whose options are "1"…n, n = the
    /// inspection's room count for that key (minimum 1); `options` is only the fallback when the inspection has no such
    /// count. Resolved per inspection in `ChecklistCatalog.items` (client Oct 29).
    var optionsFromCount: String? = nil
    /// v1.12 `defaultFromRoomNumber`: in a numbered room section ("Bathroom 2") the item starts answered with that
    /// room's number ("2"); still changeable. See `AppStore.prefilled` / `roomNumberDefaults`.
    var defaultFromRoomNumber: Bool? = nil
    /// v1.12 `renamedFrom`: the item's previous question. Answers saved under the old label move onto this item
    /// (`SectionAnswers.migratingRenamed`) and a company edit that still has the old label is renamed with it.
    var renamedFrom: String? = nil
    /// v1.13 `countChoice` (client Oct 30, Receptacles): `options` are buttons; `countOptions` show a whole-number count
    /// field beside them (`countPlaceholder`, 0 – 999, optional); `exclusive` options (None) clear every other choice and
    /// count. Answer: `SectionAnswers.choices[key]` = the selected options, `text[key]` = the counts (see `CountChoice`).
    var countOptions: [String]? = nil
    var exclusive: [String]? = nil
    var countPlaceholder: String? = nil
    /// v1.13 `replaces` (countChoice only): labels of the old items in the same section and sub-header this item replaces.
    /// A company checklist copy still holding them gets this item in their place (`ChecklistCatalog.swappingReplaced`);
    /// a started inspection's saved checklist keeps them and never gets this item added (`ChecklistCatalog.adding`).
    var replaces: [String]? = nil
    /// v1.14 `maxLength` (text items, e.g. the Planned Maintenance lines: 300): the most characters the answer may have.
    var maxLength: Int? = nil
    /// v1.16 `typeChangedFrom` (team QA Nov 2, Septic dates and sludge depth): the item's previous type. A company edit saved
    /// before the change still holds the old type and switches once (`ChecklistCatalog.syncingJSONChanges`). The key is stored
    /// with every copy saved after the change, so an admin's later choice of type in Manage checklist is kept.
    var typeChangedFrom: String? = nil
    /// v1.29 `note` (client Dec 2, moisture readings "14% or less is considered dry."): a short help line shown under the
    /// question, above the input (small, muted), and printed under the item's answer on the report.
    var note: String? = nil
    /// v1.29 `warnOptions` (client Dec 2, panel brands with a permanent recall): these options show a red recall warning mark
    /// inside their option button (`RecallMark`), and the report prints the same mark after the answer.
    var warnOptions: [String]? = nil
    /// v1.29 `optionRenames` {old option: new option} (client Dec 2: "Zinsco" → "Zinsco/GTE", Standard "Zinsco ⚠" /
    /// "Federal Pacific ⚠" lost the inline ⚠): a saved answer holding an old option reads, prints and saves as the new one
    /// (`SectionAnswers.migratingOptionRenames`).
    var optionRenames: [String: String]? = nil
    /// v1.29.4 `optionsReplace` (client Dec 7, the amp lists): an inspection's saved copy of the item (`Inspection.savedSections`)
    /// takes the current option list, even when options were removed. Saved answers stay and print as saved. A company's
    /// customized checklist keeps its own list.
    var optionsReplace: Bool? = nil

    /// The trimmed `note`, nil when there is none.
    var noteText: String? {
        let t = (note ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? nil : t
    }

    /// True when `option` carries the v1.29 recall warning mark.
    func isWarned(_ option: String) -> Bool { (warnOptions ?? []).contains(option) }

    /// Decimal places a `num` answer may have while typing: 0 for `integer`, else `decimals`, else 2.
    var numDecimals: Int { integer == true ? 0 : max(0, decimals ?? 2) }

    var isHeader: Bool { header != nil }
    /// Identity of an item across JSON versions and admin edits: its header or question.
    var editKey: String { header.map { "#" + $0 } ?? (q ?? "") }
    /// The `editKey` this item had before a v1.12 `renamedFrom` rename (nil when it was never renamed).
    var previousEditKey: String? { header == nil ? renamedFrom : nil }
    var kind: ItemKind {
        if header != nil { return .header }
        switch type ?? "single" {
        case "multi": return .multi
        case "num": return .num
        case "text": return .text
        case "date": return .date
        case "time": return .time
        case "airReading": return .airReading
        case "countChoice": return .countChoice
        default: return .single
        }
    }

    static func question(_ q: String, type: String = "single", options: [String]) -> ItemDef {
        ItemDef(q: q, type: type, options: options, header: nil, placeholder: nil)
    }
}

/// v1.8 `visibleIf` on an item: `{q, atLeast: n}` — that single-choice answer read as a number is ≥ n (Lead "Sample N
/// location"); `{q, includes: option}` — that answer (single or multi) includes the option (Meth "Other area tested").
/// Hidden items are not validated and not printed. `q` names an item in the same section (first match by question).
struct VisibleIf: Codable, Hashable {
    var q: String
    var atLeast: Double? = nil
    var includes: String? = nil

    /// `selected`: the options currently chosen on item `q`.
    func matches(_ selected: [String]) -> Bool {
        if let n = atLeast {
            return selected.contains { Double($0.trimmingCharacters(in: .whitespaces)).map { $0 >= n } ?? false }
        }
        if let o = includes { return selected.contains(o) }
        return true
    }
}

/// `airReading` answer: the optional "Level measured" in `SectionAnswers.text[key]`, the 1–6 rating in `choices[key]`.
/// `countChoice` answer (v1.13): the selected options in `choices[key]`, the counts in `text[key]` (`CountChoice`).
enum ItemKind { case single, multi, num, text, date, time, airReading, countChoice, header }

/// Section-level `airQuality` block (v1.7): the report table's legend, column heads and corrective-action prefix.
struct AirQualityDef: Codable, Hashable {
    var legend: String?
    var ratings: [String: String]?
    var columns: [String]?
    var actionPrefix: String?

    var levelHead: String { columns?.first ?? "Level Measured" }
    var ratingHead: String { (columns?.count ?? 0) > 1 ? columns![1] : "Air Quality Rating" }
    var prefix: String { actionPrefix ?? "Corrective action if needed — " }
    /// "1 & 2 Good · 3 Mild · …" spaced like the client's form ("1 & 2 Good   3 Mild   …").
    var legendLine: String { (legend ?? "").replacingOccurrences(of: " · ", with: "     ") }
}

struct BuilderDef: Decodable {
    let phaseTypes: [String: [LayoutEntry]]
    /// v1.19 `_wizardVsChecklistOrder`: the order of the optional sections, separate from the wizard's chip order.
    let checklistOrder: ChecklistOrderDef
    let standardLayout: [LayoutEntry]
}

struct ChecklistOrderDef: Decodable {
    let exterior: [String]
    let utility: [String]
    let tests: [String]
}

struct LayoutEntry: Decodable {
    let heading: String
    let link: String?
    let icon: String?
    let sections: [String]?
    let always: [String]?
    let optional: String?
    let order: [String]?
    let sub: SubLayout?
}

struct SubLayout: Decodable {
    let heading: String
    let always: [String]?
    let optional: String?
    let then: [String]?
}

struct WizardDef: Decodable {
    let steps: [String]
    let inspectionTypes: [String]
    let componentOptions: [String]
    let structureTypes: [String]
    let structureSideEffects: [String: [String: String]]
    let unitMixDefault: [String: Int]
    let step1: [WizardEntry]
    let step2: [WizardEntry]
    let exteriorOptions: [String]
    let roomOptions: [String]
    let utilityOptions: [String]
    let testOptions: [String]
    let roomCounts: [RoomCountDef]
    let defaults: WizardDefaults
    let typeFields: TypeFieldsDef?
    /// v1.10 (client Oct 25): types no longer offered for new inspections ("Code"). Saved inspections keep theirs.
    let retiredInspectionTypes: [String]?
    /// v1.10: types whose wizard step 3 locks the exterior, interior room and utility options (counts stay editable).
    let areasLockedTypes: [String]?

    func isRetired(_ type: String) -> Bool { (retiredInspectionTypes ?? []).contains(type) }
    func areasLocked(_ type: String) -> Bool { !type.isEmpty && (areasLockedTypes ?? []).contains(type) }
}

struct TypeFieldDef: Decodable, Hashable { let label: String; let key: String; let placeholder: String? }

/// `wizard.typeFields`: inspection type -> extra step-1 fields (the object also carries an "_about" string).
struct TypeFieldsDef: Decodable {
    let byType: [String: [TypeFieldDef]]

    private struct Key: CodingKey {
        var stringValue: String; var intValue: Int? { nil }
        init?(stringValue: String) { self.stringValue = stringValue }
        init?(intValue: Int) { nil }
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Key.self)
        var out: [String: [TypeFieldDef]] = [:]
        for k in c.allKeys where !k.stringValue.hasPrefix("_") {
            if let v = try? c.decode([TypeFieldDef].self, forKey: k) { out[k.stringValue] = v }
        }
        byType = out
    }
}

/// `reportLayouts`: only the type -> layout map is needed at runtime (the page lists document report.html).
struct ReportLayoutsDef: Decodable {
    let typeToLayout: [String: String]?
}

enum ReportLayout: String { case standard, texas, fourPoint }

struct WizardEntry: Decodable, Hashable {
    let kind: String          // field | chips | dynamic
    let label: String
    let type: String?         // text | tel | email | date | time | textarea
    let placeholder: String?
    let id: String?
    let single: Bool?
    let options: [String]?
    let `default`: String?
    /// v1.9.1: "Type of inspection" (`wtype`) must be chosen — nothing is preselected.
    var required: Bool? = nil
    /// v1.19: License state and Time of walk through start empty and can be cleared.
    var optional: Bool? = nil
}

struct RoomCountDef: Decodable {
    let key: String
    let label: String
    /// Client Nov 6 (`wizard._roomCountsAbout`): the stepper's minimum, on the Kitchen and system counts only.
    var min: Int? = nil
    /// The Interior rooms chip this count mirrors (Kitchen).
    var syncsRoom: String? = nil

    /// The Nov 6 counts have a `min` (0 for all four since client Nov 11); they lock with the areas, stop at 12 and read a
    /// saved inspection's missing value as 1 (Kitchen from its chip). Bedrooms, Bathrooms and Hallways stay as they were:
    /// editable on a locked type, 0 – 20.
    var locksWithAreas: Bool { min != nil }
    var range: ClosedRange<Int> { min.map { $0...StepperLimits.systemCountMax } ?? StepperLimits.roomCount }
}

struct WizardDefaults: Decodable {
    /// Data v1.9.1 (team QA Oct 22): null — nothing is preselected; Type of inspection is required on step 1.
    let inspType: String?
    let loan: String?
    let structure: String
    let depth: String
    let bedrooms: Int
    let bathrooms: Int
    let hallways: Int
    /// Client Nov 6 (`wizard._roomCountsAbout`).
    let kitchens: Int
    let hvacUnits: Int
    let waterHeaters: Int
    let electricalPanels: Int
    let rooms: [String: Int]
    let exterior: [String: Int]
    let utilOpt: [String: Int]
    let tests: [String: Int]
}

struct FindingsDef: Decodable {
    let categories: [FindingCategoryDef]
    let quickComments: [String]
}

struct FindingCategoryDef: Decodable, Hashable { let id: Int; let label: String; let note: String }

/// from/to: app UI swatch gradient. light/mid/deep/solid (v1.6): the client's cover design fills —
/// page fill (Framed), Shaded gradient stops, Framed glow (deep), Solid fill.
struct CoverColorDef: Decodable, Hashable {
    let name: String
    let from: String
    let to: String
    let light: String?
    let mid: String?
    let deep: String?
    let solid: String?
}

struct CoversDef: Decodable {
    let colors: [CoverColorDef]
    let categories: [String: [String]]
    /// v1.8: Shaded, Framed, Solid — in that order (Solid is a style, no longer a category).
    let styles: [String]
    /// v1.8: the Theme picker's "No picture" choice (stored as an empty `option`).
    let noThemeOption: String?
    let `default`: CoverDefault
    /// v1.6: the client's cover layout (inches on US Letter) and the theme artwork per image option.
    let layout: CoverLayoutDef?
    let themeArt: [String: ThemeArtDef]?

    var noPictureLabel: String { noThemeOption ?? "No picture" }

    /// The theme artwork for a cover choice (nil for "No picture" or an unknown option). Any style, Solid included,
    /// can carry a picture (client Oct 17).
    func art(for c: CoverChoice) -> ThemeArtDef? {
        c.option.isEmpty ? nil : themeArt?[c.option]
    }
}

/// `covers.layout` — the client's "Cover - Master example". Every rect is [x, y, w, h] in inches, origin top-left.
struct CoverLayoutDef: Decodable {
    struct Box: Decodable { let rect: [Double] }
    struct Title: Decodable { let text: String; let centerY: Double; let size: Double }
    struct Fields: Decodable { let top: Double; let lineGap: Double; let left: Double; let right: Double }
    struct PhotoBox: Decodable { let rect: [Double]; let border: Double }
    struct Footer: Decodable {
        /// v1.8: the footer's fixed box on every cover — `left` (bottom-left, never past the page center line) and
        /// `right` (the mirror box, used when the theme picture sits on the left, e.g. 4th of July). [x, y, w, h] inches.
        struct FooterBox: Decodable { let left: [Double]; let right: [Double] }
        let centerY: Double
        let size: Double
        let text: String
        var box: FooterBox? = nil
    }

    var pageBox: [Double] = [0.5, 0.68, 7.48, 9.52]
    var logo = Box(rect: [0.6, 0.75, 1.6, 1.1])
    var companyInfo = Box(rect: [4.3, 0.8, 3.55, 1.1])
    var title = Title(text: "Inspection Report", centerY: 2.17, size: 20)
    var fields = Fields(top: 2.62, lineGap: 0.47, left: 1.3, right: 7.2)
    var photoBox = PhotoBox(rect: [1.2, 5.1, 6.08, 4.15], border: 1.25)
    var footer = Footer(centerY: 9.65, size: 11,
                        text: "This inspection report was prepared by {companyName}.\nAny reproduction or distribution without written consent is prohibited.",
                        box: .init(left: [0.55, 9.3, 3.7, 0.85], right: [4.25, 9.3, 3.7, 0.85]))

    static let fallback = CoverLayoutDef()
    init() {}
}

/// `covers.themeArt[option]` — a transparent artwork (shared/covers/*.webp) placed at `rect` (inches) on the cover.
struct ThemeArtDef: Decodable, Hashable {
    let file: String
    let rect: [Double]

    /// shared/covers is a synchronized group, so the file is copied into the app bundle.
    var bundleURL: URL? {
        let base = ((file as NSString).lastPathComponent as NSString).deletingPathExtension
        let ext = (file as NSString).pathExtension.isEmpty ? "webp" : (file as NSString).pathExtension
        return Bundle.main.url(forResource: base, withExtension: ext)
            ?? Bundle.main.url(forResource: base, withExtension: ext, subdirectory: "covers")
    }
}

struct CoverDefault: Decodable { let color: String; let category: String; let option: String; let style: String }

struct SubscriptionDef: Decodable {
    let trialDays: Int
    let plans: [PlanDef]
    let extraInspectorMonthly: Double
    /// v1.11 (client Oct 28): each additional inspector on a yearly subscription. Optional (older data has none).
    let extraInspectorYearly: Double?
    /// v1.11: ["monthly", "yearly"]. Informational; a plan offers Yearly when it has `priceYearly`.
    let billingPeriods: [String]?
    /// v1.18: Phase 1 subscriptions are store in-app purchases. Prices always come from the store at runtime.
    let store: StoreDef?
}

/// `subscription.store` (v1.18). The access, offline and plans-screen rules are text in the JSON; `AppStore` and
/// `StoreKitSubscriptionService` implement them.
struct StoreDef: Decodable {
    let ios: IOSStoreDef?
    let storeAppID: String?
    let testAppID: String?
}

struct IOSStoreDef: Decodable {
    let subscriptionGroup: String
    let monthly: String
    let yearly: String
    let reportCredit: String

    var all: [String] { [monthly, yearly, reportCredit] }
    var subscriptionIDs: Set<String> { [monthly, yearly] }
}

struct PlanDef: Codable, Hashable {
    var id: String
    var name: String
    /// Monthly price (or the per-report price when `perReport`).
    var price: Double
    var desc: String
    var unit: String?
    var perReport: Bool?
    /// v1.11: yearly price; nil = no yearly option (Pay per report).
    var priceYearly: Double? = nil
    /// v1.11: shown with a "Coming soon" label but not selectable (Portal + App until Phase 2).
    var comingSoon: Bool? = nil

    var isComingSoon: Bool { comingSoon == true }
    var isPerReport: Bool { perReport == true }
    /// Offers the Monthly / Yearly choice.
    var hasYearly: Bool { !isPerReport && priceYearly != nil }
    /// A company can pick it on the Subscribe screen.
    var isSelectable: Bool { !isComingSoon }
}

struct SupportDef: Decodable {
    let feedbackEmail: String
    /// v1.2: default for the platform owner's report-quality BCC.
    let reportBcc: ReportBccDef?
    /// v1.3: present → every emailed report is CC'd to the signed-in inspector's own email.
    let ccInspector: CCInspectorDef?
    /// v1.5: VIMS platform owner emails (case-insensitive) — see `PlatformOwner`. TODO(backend): server-owned.
    let platformOwners: [String]?
    /// v1.9.2: old shipped defaults the stored platform settings are migrated away from (`PlatformSettings.migrated`).
    let replacedDefaults: ReplacedDefaultsDef?
    /// v1.9.2: the client's vimsinspect.com mailboxes (informational; nothing reads it at runtime).
    let domainEmails: [String: String]?
    /// v1.18: how a platform-owner account proves it (hash only, see `OwnerCode`). Missing = nothing can verify.
    let ownerCode: OwnerCodeDef?
}

struct OwnerCodeDef: Decodable, Sendable {
    let saltHex: String
    let iterations: Int
    let hashHex: String
}

struct ReplacedDefaultsDef: Decodable {
    let feedbackEmail: [String]?
    let reportBccEmail: [String]?
}

struct CCInspectorDef: Decodable {}

struct ReportBccDef: Decodable { let on: Bool; let email: String }

struct SampleDef: Decodable {
    let company: SampleCompany
    let inspectors: [SampleInspector]
    let findings: [SampleFinding]
}
struct SampleCompany: Decodable { let name: String; let code: String }
struct SampleInspector: Decodable { let name: String; let email: String; let owner: Bool? }
struct SampleFinding: Decodable { let cat: Int; let txt: String; let sec: String }

// MARK: - Loader

enum ChecklistLoader {
    enum LoadError: Error { case missing }

    static func load(bundle: Bundle = .main) throws -> ChecklistConfig {
        guard let url = bundle.url(forResource: "vims-checklists", withExtension: "json") else { throw LoadError.missing }
        let data = try Data(contentsOf: url)
        var cfg = try JSONDecoder().decode(ChecklistConfig.self, from: data)
        // Recover key order for the two objects where display order matters.
        if let root = OrderedJSON.parse(data) {
            cfg.unitMixOrder = root.keys(at: ["wizard", "unitMixDefault"]) ?? Array(cfg.wizard.unitMixDefault.keys).sorted()
            cfg.coverCategoryOrder = root.keys(at: ["covers", "categories"]) ?? Array(cfg.covers.categories.keys).sorted()
        } else {
            cfg.unitMixOrder = Array(cfg.wizard.unitMixDefault.keys).sorted()
            cfg.coverCategoryOrder = Array(cfg.covers.categories.keys).sorted()
        }
        return cfg
    }
}

/// Minimal JSON parser that keeps object key order (JSONDecoder does not).
indirect enum OrderedJSON {
    case object([(String, OrderedJSON)])
    case array([OrderedJSON])
    case scalar

    func keys(at path: [String]) -> [String]? {
        var node = self
        for p in path {
            guard case .object(let pairs) = node, let next = pairs.first(where: { $0.0 == p })?.1 else { return nil }
            node = next
        }
        if case .object(let pairs) = node { return pairs.map { $0.0 } }
        return nil
    }

    static func parse(_ data: Data) -> OrderedJSON? {
        var p = Parser(bytes: [UInt8](data))
        return p.value()
    }

    private struct Parser {
        let bytes: [UInt8]
        var i = 0

        mutating func ws() { while i < bytes.count, [0x20, 0x0A, 0x0D, 0x09].contains(bytes[i]) { i += 1 } }

        mutating func value() -> OrderedJSON? {
            ws()
            guard i < bytes.count else { return nil }
            switch bytes[i] {
            case UInt8(ascii: "{"):
                i += 1
                var pairs: [(String, OrderedJSON)] = []
                ws()
                if i < bytes.count, bytes[i] == UInt8(ascii: "}") { i += 1; return .object(pairs) }
                while i < bytes.count {
                    ws()
                    guard let k = string() else { return nil }
                    ws()
                    guard i < bytes.count, bytes[i] == UInt8(ascii: ":") else { return nil }
                    i += 1
                    guard let v = value() else { return nil }
                    pairs.append((k, v))
                    ws()
                    if i < bytes.count, bytes[i] == UInt8(ascii: ",") { i += 1; continue }
                    if i < bytes.count, bytes[i] == UInt8(ascii: "}") { i += 1; return .object(pairs) }
                    return nil
                }
                return nil
            case UInt8(ascii: "["):
                i += 1
                var arr: [OrderedJSON] = []
                ws()
                if i < bytes.count, bytes[i] == UInt8(ascii: "]") { i += 1; return .array(arr) }
                while i < bytes.count {
                    guard let v = value() else { return nil }
                    arr.append(v)
                    ws()
                    if i < bytes.count, bytes[i] == UInt8(ascii: ",") { i += 1; continue }
                    if i < bytes.count, bytes[i] == UInt8(ascii: "]") { i += 1; return .array(arr) }
                    return nil
                }
                return nil
            case UInt8(ascii: "\""):
                return string() == nil ? nil : .scalar
            default:
                // number / true / false / null
                while i < bytes.count, ![UInt8(ascii: ","), UInt8(ascii: "}"), UInt8(ascii: "]"), 0x20, 0x0A, 0x0D, 0x09].contains(bytes[i]) { i += 1 }
                return .scalar
            }
        }

        mutating func string() -> String? {
            guard i < bytes.count, bytes[i] == UInt8(ascii: "\"") else { return nil }
            let start = i
            i += 1
            while i < bytes.count {
                if bytes[i] == UInt8(ascii: "\\") { i += 2; continue }
                if bytes[i] == UInt8(ascii: "\"") { i += 1; break }
                i += 1
            }
            let slice = Data(bytes[start..<i])
            return try? JSONDecoder().decode(String.self, from: slice)
        }
    }
}
