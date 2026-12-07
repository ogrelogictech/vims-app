import UIKit
import ImageIO

// On-device PDF report following report.html: branded cover → property information →
// beginning notes → per-section data pages (checklist-number order) → photo pages →
// categorized summary. US Letter, drawn with UIGraphicsPDFRenderer.

struct ReportRow {
    enum Kind { case header(String), line(String, String) }
    let kind: Kind
    /// Data v1.29 `note` (client Dec 2, moisture readings): printed under the answer, small and muted.
    var note: String? = nil
    /// Data v1.29 `warnOptions`: UTF-16 offsets in the line's value right after each warned option, where the recall
    /// warning mark prints (vector, `RecallMark.draw`).
    var marks: [Int] = []
}

struct ReportPhoto {
    let url: URL
    let caption: String
    let flag: Int?
    let comment: String?
}

struct ReportSection {
    let number: Int
    /// The stable section key (findings / photos refer to it); `title` is what prints (data v1.8 `title`).
    let name: String
    var title: String
    let rows: [ReportRow]
    var airTable: AirQualityTable? = nil
    /// Data v1.8 `reportNote` (Radon): paragraphs after the items, before Overall condition.
    var reportNote: [String] = []
    /// v1.9 `formReport` sections (Wind Mitigation, Termite) print as form pages instead of the checklist page.
    var form: FormReportData? = nil
    let overall: String?
    let comments: String
    let findings: [Finding]
    let photos: [ReportPhoto]
}

/// A v1.14 `notes` section in the report (client Oct 30, "Planned Maintenance Recommendations"): only the filled lines, in
/// checklist order, printed as a numbered list 1, 2, 3 … after the last checklist section and before the Summary.
struct ReportNotesList {
    let number: Int
    let name: String
    let title: String
    let lines: [String]
}

/// Indoor Air Quality readings in the client's report format (data v1.7 `airReading` items + the section's
/// `airQuality` block; report.html page 7 `.aqhead` / `.aqrow`). Every reading prints, blank when not taken.
struct AirQualityTable {
    struct Row {
        let code: String
        let pollutant: String      // "HCHO – Formaldehyde"
        let level: String          // "0.03 mg/m³", or "" (blank underline)
        let rating: String         // "2", or ""
        let reference: String
        let action: String         // without the prefix
    }
    let def: AirQualityDef
    let rows: [Row]

    static func make(_ items: [KeyedItem], answers a: SectionAnswers, def: AirQualityDef?) -> AirQualityTable? {
        let rows: [Row] = items.filter { $0.item.kind == .airReading }.map { k in
            let code = k.item.code ?? ""
            let q = k.item.q ?? code
            let level = a.airLevel(k.id).trimmingCharacters(in: .whitespaces)
            let unit = k.item.unit ?? ""
            return Row(code: code,
                       pollutant: code.isEmpty || q.hasPrefix(code) ? q : "\(code) – \(q)",
                       level: level.isEmpty ? "" : (unit.isEmpty ? level : "\(level) \(unit)"),
                       rating: a.airRating(k.id) ?? "",
                       reference: k.item.reference ?? "", action: k.item.action ?? "")
        }
        return rows.isEmpty ? nil : AirQualityTable(def: def ?? AirQualityDef(), rows: rows)
    }
}

struct ReportData {
    var companyName: String
    var companyAddressLines: [String]
    var companyEmail: String
    var logo: UIImage?          // nil -> initials badge
    var clientName: String
    var addressLine1: String
    var addressRest: String
    var date: String
    var agent: String
    var inspector: String
    var cover: CoverChoice
    var coverPalette: CoverPalette
    var coverArt: ThemeArtDef?
    var coverLayout: CoverLayoutDef
    var coverPhoto: URL?
    var propertyInfo: [(String, String)]
    var services: [String]
    var beginning: [(String, String)]
    var concerns: String
    var hazards: String
    var sections: [ReportSection]
    /// Data v1.14 notes sections with at least one filled line (standard layout; left out when every line is blank).
    var notesLists: [ReportNotesList] = []
    var findings: [Finding]
    var categories: [FindingCategoryDef]
    var reviewURL: String
    /// Data v1.30 `reportDelivery.photos` = "full" (client Dec 7): photos as before 0.41.2, not the 0.41.2 JPEGs.
    var fullQualityPhotos = false
    /// Section key → display title (data v1.8 `title`: "Septic" → "Septic System") for finding lines.
    var sectionTitles: [String: String] = [:]

    func title(_ section: String) -> String { sectionTitles[section] ?? section }

    // Texas / 4 Point additions (reportLayouts)
    var layout: ReportLayout = .standard
    var license: String = ""
    var sponsorName: String = ""
    var sponsorLicense: String = ""
    var insuredName: String = ""
    var policyNumber: String = ""
    var yearBuilt: String = ""
    var companyPhone: String = ""
    var formSections: [FormSectionData] = []
    var pictures: [ReportPhoto] = []

    // Property state rules (data v1.3 stateRules)
    /// summaryDisclosure: boxed at the top of page 1 of the Summary (standard + Texas layouts).
    var summaryDisclosure: String = ""
    var summaryDisclosureTitle: String = ""
    /// coverNotice: extra line under the ownership notice on the cover (all layouts).
    var coverNotice: String = ""

    static func make(_ insp: Inspection, config cfg: ChecklistConfig, overrides: ChecklistOverrides,
                     company: CompanyProfile, repo: FileStore, logo: UIImage?) -> ReportData {
        // The inspection's saved checklist (`savedSections`, merged into `overrides` by `AppStore.catalog(for:)`) prints as
        // saved — v1.13 never swaps its old receptacle items for the combined one.
        let cat = ChecklistCatalog(config: cfg, overrides: overrides, counts: insp.counts,
                                   savedNames: Set((insp.savedSections ?? [:]).keys))
        let colorDef = cfg.covers.colors.first { $0.name == insp.cover.color } ?? cfg.covers.colors[0]

        func v(_ label: String) -> String {
            let s = insp.field(label)
            return s.isEmpty ? "—" : s
        }

        var dateStr = "—"
        if let d = Fmt.parse(insp.field("Date"), "yyyy-MM-dd") { dateStr = Fmt.date(d, "MM/dd/yyyy") }

        var stories = v("Stories")
        if stories == "Other", !insp.storiesOther.isEmpty { stories = "Other — \(insp.storiesOther)" }
        var garage = v("Garage")
        if garage != "None", garage != "—" { garage += " · \(insp.field("Number of cars")) cars" }
        let sqft = insp.field("Total sq ft")
        let val = insp.field("Valuation ($)")
        let lot = insp.field("Lot size (acres)")
        var type = insp.inspType
        if type == "Component", !insp.components.isEmpty { type += " — " + insp.components.joined(separator: ", ") }
        var property = insp.structure
        if property == "Multi-Unit" {
            let mix = cfg.unitMixOrder.compactMap { k in (insp.unitMix[k] ?? 0) > 0 ? "\(insp.unitMix[k]!)× \(k)" : nil }
            if !mix.isEmpty { property += " (" + mix.joined(separator: ", ") + ")" }
        }

        var info: [(String, String)] = [
            ("Type of inspection", type), ("Type of loan", v("Type of loan")),
            ("Property type", property), ("Construction style", v("Construction style")),
            ("Year of construction", v("Year of construction")), ("Total square footage", sqft.isEmpty ? "—" : "\(Validator.number(sqft).map { Fmt.grouped($0) } ?? sqft) sq ft"),
            ("Valuation", val.isEmpty ? "—" : (Validator.number(val).map { "$" + Fmt.grouped($0) } ?? val)), ("Lot size", lot.isEmpty ? "—" : "\(lot) acres"),
            ("Stories", stories), ("Basement", v("Basement")),
            ("Garage", garage), ("Car port", v("Car port"))
        ]
        if !cfg.checklistBuilder.phaseTypes.keys.contains(insp.inspType) {
            for rc in cfg.wizard.roomCounts { info.append((rc.label, "\(insp.roomCount(rc))")) }
            info.append(("Checklist depth", insp.depth.label))
        }

        let beginning: [(String, String)] = [
            ("Property status", v("Property status")), ("Weather", v("Weather & site conditions")),
            ("Temperature", insp.field("Temperature (°F)").isEmpty ? "—" : "\(insp.field("Temperature (°F)"))°F"),
            ("Power is on", v("Power is on")), ("Gas is on", v("Gas is on")), ("Water is on", v("Water is on"))
        ]

        // Sections: completed ones, in master-checklist number order. v1.14 notes sections (Planned Maintenance) print
        // apart, before the Summary, when a line is filled (whatever their status: they never block completion).
        let done = insp.leafSections.filter { insp.status[$0] == .done && !cat.isNotes($0) }
        let ordered = cat.sortedForReport(done)
        var sections: [ReportSection] = []
        for name in ordered {
            var a = insp.answers[name] ?? SectionAnswers()
            var rows: [ReportRow] = []
            var airTable: AirQualityTable?
            if insp.depth == .fast && !cat.isForm(name) {
                if !a.present.isEmpty { rows.append(ReportRow(kind: .line("Items reviewed", a.present.joined(separator: ", ")))) }
            } else {
                let items = ItemKeys.keyed(cat.items(name, depth: cat.isForm(name) ? .standard : insp.depth).items)
                a = a.migratingLegacy(items)
                // Indoor Air Quality readings print as their own table after the other lines (High: Report Information).
                airTable = AirQualityTable.make(items, answers: a, def: cat.section(name)?.airQuality)
                var pendingHeader: String?
                // Hidden conditional items (v1.8 `visibleIf`) are not printed.
                for k in ItemVisibility.visible(items, answers: a) {
                    if let h = k.item.header { pendingHeader = h; continue }
                    if k.item.kind == .airReading { continue }
                    var value = ""
                    var marks: [Int] = []
                    switch k.item.kind {
                    case .single, .multi:
                        let selected = a.choices[k.id] ?? []
                        value = selected.joined(separator: ", ")
                        // v1.29 `warnOptions` (client Dec 2): the recall mark prints right after each warned option.
                        var offset = 0
                        for (i, o) in selected.enumerated() {
                            offset += (o as NSString).length
                            if k.item.isWarned(o) { marks.append(offset) }
                            if i < selected.count - 1 { offset += 2 }
                        }
                    // v1.13 countChoice (client Oct 30): "GFCI (4), Standard (6)", "GFCI" (no count) or "None".
                    case .countChoice: value = CountChoice(a, key: k.id).summary
                    // Same text as the wizard's Date / Time on the cover ("October 12, 2026", "10:15 AM"); an older
                    // free-text answer that can't be read as a date / time prints as typed.
                    case .date:
                        let raw = a.text[k.id] ?? ""
                        value = Fmt.answerDate(raw).map { Fmt.date($0, "MMMM d, yyyy") } ?? raw
                    case .time:
                        let raw = a.text[k.id] ?? ""
                        value = Fmt.answerTime(raw).map { Fmt.date($0, "h:mm a") } ?? raw
                    default: value = a.text[k.id] ?? ""
                    }
                    if let det = a.detail[k.id], !det.isEmpty { value = value.isEmpty ? det : "\(value) — \(det)" }
                    guard !value.isEmpty else { continue }
                    if let h = pendingHeader { rows.append(ReportRow(kind: .header(h))); pendingHeader = nil }
                    rows.append(ReportRow(kind: .line(k.item.q ?? "", value), note: k.item.noteText, marks: marks))
                }
            }
            var photos: [ReportPhoto] = []
            let secPhotos = insp.photos[name] ?? [:]
            let cats = cat.photoCategories(name, depth: insp.depth)
            for c in cats + secPhotos.keys.filter({ !cats.contains($0) }).sorted() {
                for p in secPhotos[c] ?? [] {
                    photos.append(ReportPhoto(url: repo.url(for: p.file), caption: c, flag: p.flag, comment: p.comment))
                }
            }
            var form: FormReportData?
            if let key = cat.formReport(name) {
                form = FormReportData.make(key: key, def: cfg.formReports?.byKey[key], items: cat.items(name, depth: .standard).items,
                                           answers: insp.answers[name] ?? SectionAnswers(), insp: insp,
                                           inspector: insp.field("Inspector").isEmpty ? company.inspectorName : insp.field("Inspector"))
            }
            sections.append(ReportSection(number: cat.number(name), name: name, title: cat.title(name), rows: rows, airTable: airTable,
                                          reportNote: cat.reportNote(name), form: form, overall: form == nil ? a.overall : nil,
                                          comments: a.comments, findings: insp.findings.filter { $0.section == name }, photos: photos))
        }

        // Cover photo: a "Front" photo if one exists, else the first photo anywhere.
        var coverPhoto: URL?
        let preferred = ["Exterior Walls", "Landscaping"]
        outer: for s in preferred + insp.leafSections {
            for (c, arr) in (insp.photos[s] ?? [:]).sorted(by: { $0.key < $1.key }) where c.lowercased().contains("front") {
                if let p = arr.first { coverPhoto = repo.url(for: p.originalFile ?? p.file); break outer }
            }
        }
        if coverPhoto == nil {
            for s in insp.leafSections {
                if let p = (insp.photos[s] ?? [:]).values.first(where: { !$0.isEmpty })?.first { coverPhoto = repo.url(for: p.file); break }
            }
        }

        let addrParts = company.address.split(separator: ",", maxSplits: 1).map { $0.trimmingCharacters(in: .whitespaces) }
        let inspectorName = insp.field("Inspector").isEmpty ? company.inspectorName : insp.field("Inspector")

        var data = ReportData(
            companyName: company.name,
            companyAddressLines: addrParts,
            companyEmail: company.email,
            logo: logo,
            clientName: insp.clientName.isEmpty ? "—" : insp.clientName,
            addressLine1: insp.addressLine1,
            addressRest: insp.addressRest,
            date: dateStr,
            agent: insp.field("Real estate agent name").isEmpty ? "—" : insp.field("Real estate agent name"),
            inspector: inspectorName,
            cover: insp.cover,
            coverPalette: CoverPalette(colorDef),
            coverArt: cfg.covers.art(for: insp.cover),
            coverLayout: cfg.covers.layout ?? .fallback,
            coverPhoto: coverPhoto,
            propertyInfo: info,
            services: insp.tests,
            beginning: beginning,
            concerns: insp.field("Buyer's areas of concern"),
            hazards: insp.field("Apparent hazards observed before inspection"),
            sections: sections,
            findings: insp.findings,
            categories: cfg.findings.categories,
            reviewURL: company.reviewURL
        )
        data.fullQualityPhotos = cfg.fullQualityReportPhotos

        data.notesLists = cat.sortedForReport(insp.leafSections.filter { cat.isNotes($0) }).compactMap { name in
            let lines = cat.notesLines(name, insp.answers[name])
            return lines.isEmpty ? nil : ReportNotesList(number: cat.number(name), name: name, title: cat.title(name), lines: lines)
        }

        data.sectionTitles = Dictionary(uniqueKeysWithValues: Set(insp.leafSections + insp.findings.map(\.section)).map { ($0, cat.title($0)) })

        // Per-type fields and form pages
        data.layout = cat.reportLayout(for: insp.inspType)
        data.license = insp.inspectorLicense
        data.sponsorName = insp.field("sponsorName")
        data.sponsorLicense = insp.field("sponsorLicense")
        data.insuredName = insp.field("insuredName")
        data.policyNumber = insp.field("policyNumber")
        data.yearBuilt = insp.field("Year of construction")
        data.companyPhone = Validator.displayPhone(company.phone)
        if let rule = cfg.stateRule(insp.state) {
            data.summaryDisclosure = rule.summaryDisclosure ?? ""
            data.summaryDisclosureTitle = "\(cfg.stateName(insp.state) ?? insp.stateCode) disclosure"
            data.coverNotice = rule.coverNotice ?? ""
        }
        if data.layout != .standard {
            let formNames = insp.leafSections.filter { cat.isForm($0) && !cat.isPhotosOnly($0) }
            data.formSections = cat.sortedForReport(formNames).map { name in
                FormSectionData.make(name: name, items: cat.items(name, depth: .standard).items, answers: insp.answers[name] ?? SectionAnswers())
            }
            // Pictures pages: the photos-only section first, then photos taken inside the form sections.
            let picSecs = insp.leafSections.filter { cat.isPhotosOnly($0) } + formNames
            for s in picSecs {
                let secPhotos = insp.photos[s] ?? [:]
                let cats = cat.photoCategories(s, depth: .standard)
                let short = FormSectionData.shortTitle(s)
                for c in cats + secPhotos.keys.filter({ !cats.contains($0) }).sorted() {
                    for p in secPhotos[c] ?? [] {
                        let cap = cat.isPhotosOnly(s) ? c : "\(short) — \(c)"
                        data.pictures.append(ReportPhoto(url: repo.url(for: p.file), caption: cap, flag: p.flag, comment: p.comment))
                    }
                }
            }
        }
        return data
    }
}

/// The client's cover fills for one cover color (covers.colors light/mid/deep/solid; older data falls back to from/to).
struct CoverPalette {
    let light: UIColor, mid: UIColor, deep: UIColor, solid: UIColor

    init(_ c: CoverColorDef) {
        light = UIColor(hexString: c.light ?? "#FFFFFF")
        mid = UIColor(hexString: c.mid ?? c.from)
        deep = UIColor(hexString: c.deep ?? c.from)
        solid = UIColor(hexString: c.solid ?? c.from)
    }
}

/// Theme artwork images (shared/covers/*.webp, bundled), decoded once and reused by the PDF cover and the picker.
enum CoverArtImages {
    private static let cache = NSCache<NSString, UIImage>()

    static func image(_ art: ThemeArtDef) -> UIImage? {
        if let hit = cache.object(forKey: art.file as NSString) { return hit }
        guard let url = art.bundleURL, let img = UIImage(contentsOfFile: url.path) else { return nil }
        cache.setObject(img, forKey: art.file as NSString)
        return img
    }
}

/// A state/insurance form section resolved against its answers, for the Texas and 4-Point pages.
struct FormSectionData {
    struct Row {
        let q: String
        let kind: ItemKind
        let options: [String]
        let selected: [String]
        let text: String
    }
    struct Group {
        let title: String?
        let rows: [Row]
    }
    let name: String
    let title: String
    let groups: [Group]

    static func shortTitle(_ name: String) -> String {
        for prefix in ["Texas — ", "4-Point — "] where name.hasPrefix(prefix) { return String(name.dropFirst(prefix.count)) }
        return name
    }

    static func make(name: String, items: [ItemDef], answers a: SectionAnswers) -> FormSectionData {
        var groups: [Group] = []
        var title: String?
        var rows: [Row] = []
        for k in ItemVisibility.visible(ItemKeys.keyed(items), answers: a) {
            if let h = k.item.header {
                if title != nil || !rows.isEmpty { groups.append(Group(title: title, rows: rows)) }
                title = h; rows = []
                continue
            }
            var text = k.item.kind == .countChoice ? CountChoice(a, key: k.id).summary : (a.text[k.id] ?? "")
            if k.item.kind == .date, let d = Fmt.parse(text, "yyyy-MM-dd") { text = Fmt.date(d, "MM/dd/yyyy") }
            if k.item.kind == .time, let d = Fmt.parse(text, "HH:mm") { text = Fmt.date(d, "h:mm a") }
            if let det = a.detail[k.id], !det.isEmpty { text = text.isEmpty ? det : "\(text) — \(det)" }
            rows.append(Row(q: k.item.q ?? "", kind: k.item.kind, options: k.item.options ?? [], selected: a.choices[k.id] ?? [], text: text))
        }
        if title != nil || !rows.isEmpty { groups.append(Group(title: title, rows: rows)) }
        return FormSectionData(name: name, title: shortTitle(name), groups: groups)
    }
}

/// Report photos as small JPEGs (0.41.2, client: a report must email as a normal Gmail attachment, under 25 MB).
/// Drawing the decoded photo made UIGraphicsPDFRenderer embed it as a raw bitmap (Flate): ~1.5 MB a grid photo and 4 MB
/// for the cover, so 50 photos came to 74 MB. Each photo is now cut to the part its box shows, scaled to `ppi` for the
/// box's printed size (never past the stored photo's pixels), JPEG-encoded and drawn from that JPEG data, so the PDF
/// embeds the JPEG itself (DCT). Markup is already burned into the stored photo, so it shrinks with it. The stored
/// photos are never changed; the JPEGs live only for one render (both passes of a two-pass report reuse them).
final class ReportPhotoCache {
    /// Grid photos: sharp printed, still fine at 2× on a tablet. The cover is one photo, so it gets more.
    static let ppi: CGFloat = tuned("reportPhotoPPI", 200)
    static let quality: CGFloat = tuned("reportPhotoQuality", 0.65)
    static let coverPPI: CGFloat = tuned("reportCoverPPI", 240)
    static let coverQuality: CGFloat = tuned("reportCoverQuality", 0.8)
    /// A photo with unusually fine detail (gravel, insulation, a busy markup) is encoded again at lower quality when its
    /// JPEG passes this many bytes per pixel (~95 KB for a standard-report grid photo), so 200 of them stay under 18 MB.
    static let maxBytesPerPixel: CGFloat = tuned("reportPhotoMaxBPP", 0.3)

    /// DEBUG: `-reportPhotoPPI 220 -reportPhotoQuality 0.65` (launch arguments) try other values with -pdfSizeTest.
    private static func tuned(_ key: String, _ value: CGFloat) -> CGFloat {
        #if DEBUG
        let v = UserDefaults.standard.double(forKey: key)
        if v > 0 { return CGFloat(v) }
        #endif
        return value
    }

    /// Client Dec 7 (data v1.30 `reportDelivery.photos` = "full"): the photo is decoded to `fullMaxPixel` on its long side
    /// (900 photo pages, 700 form pictures, 1,800 cover: the pre-0.41.2 sizes), cropped to the box and drawn as a bitmap,
    /// so the PDF stores it losslessly as before 0.41.2. Large reports then go out as a mail link instead of an attachment.
    let full: Bool

    init(full: Bool = false) { self.full = full }

    private var made: [String: UIImage] = [:]

    /// `url` aspect-filled into a box of `size` points, as a JPEG-backed image of the visible crop (draw it in the box).
    func image(_ url: URL, fill size: CGSize, ppi: CGFloat = ReportPhotoCache.ppi, quality: CGFloat = ReportPhotoCache.quality,
               fullMaxPixel: CGFloat = 900) -> UIImage? {
        guard size.width > 0, size.height > 0 else { return nil }
        if full { return original(url, fill: size, maxPixel: fullMaxPixel) }
        let want = CGSize(width: size.width * ppi / 72, height: size.height * ppi / 72)
        let key = "\(url.path)#\(Int(want.width))x\(Int(want.height))q\(Int(quality * 100))"
        if let hit = made[key] { return hit }
        guard let src = CGImageSourceCreateWithURL(url as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary),
              let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
              var w = (props[kCGImagePropertyPixelWidth] as? NSNumber).map({ CGFloat($0.doubleValue) }),
              var h = (props[kCGImagePropertyPixelHeight] as? NSNumber).map({ CGFloat($0.doubleValue) }), w > 0, h > 0
        else { return nil }
        if let o = (props[kCGImagePropertyOrientation] as? NSNumber)?.intValue, o >= 5 { swap(&w, &h) }   // EXIF 5–8: rotated
        // Scale that makes the photo cover the box at `ppi`; above 1 the stored photo is smaller, so the box gets fewer
        // pixels instead of an upscale.
        let cover = max(want.width / w, want.height / h)
        let px = CGSize(width: max(1, (want.width / max(cover, 1)).rounded()), height: max(1, (want.height / max(cover, 1)).rounded()))
        // Decode at the scale the crop needs (ImageIO's downscale), so the crop below is drawn 1:1.
        let decodeScale = min(cover, 1)
        let thumbOpts = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: ceil(max(w, h) * decodeScale)
        ] as CFDictionary
        guard let decoded = CGImageSourceCreateThumbnailAtIndex(src, 0, thumbOpts) else { return nil }
        let dw = CGFloat(decoded.width), dh = CGFloat(decoded.height)
        let fill = max(px.width / dw, px.height / dh)
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = 1
        fmt.opaque = true
        let crop = UIGraphicsImageRenderer(size: px, format: fmt).image { rc in
            rc.cgContext.interpolationQuality = .high
            let sz = CGSize(width: dw * fill, height: dh * fill)
            UIImage(cgImage: decoded).draw(in: CGRect(x: (px.width - sz.width) / 2, y: (px.height - sz.height) / 2, width: sz.width, height: sz.height))
        }
        let cap = Int(px.width * px.height * Self.maxBytesPerPixel)
        var q = quality
        var data = crop.jpegData(compressionQuality: q)
        while let d = data, d.count > cap, q > 0.45 {
            q -= 0.1
            data = crop.jpegData(compressionQuality: q)
        }
        guard let jpeg = data, let provider = CGDataProvider(data: jpeg as CFData),
              let cg = CGImage(jpegDataProviderSource: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent)
        else { return nil }
        let img = UIImage(cgImage: cg)
        made[key] = img
        return img
    }

    fileprivate func madeImage(_ key: String) -> UIImage? { made[key] }
    fileprivate func remember(_ img: UIImage, _ key: String) { made[key] = img }
}

extension ReportPhotoCache {
    /// Full quality: downsampled to `maxPixel` (never upscaled), then the centered part with the box's aspect, not rescaled.
    private func original(_ url: URL, fill size: CGSize, maxPixel: CGFloat) -> UIImage? {
        let key = "\(url.path)#full\(Int(maxPixel))#\(Int(size.width * 100))x\(Int(size.height * 100))"
        if let hit = madeImage(key) { return hit }
        guard let img = ImageTools.downsample(url, maxPixel: maxPixel), let cg = img.cgImage else { return nil }
        let w = CGFloat(cg.width), h = CGFloat(cg.height), aspect = size.width / size.height
        let crop: CGRect = w / h > aspect
            ? CGRect(x: ((w - h * aspect) / 2).rounded(.down), y: 0, width: max(1, (h * aspect).rounded()), height: h)
            : CGRect(x: 0, y: ((h - w / aspect) / 2).rounded(.down), width: w, height: max(1, (w / aspect).rounded()))
        let out = cg.cropping(to: crop).map { UIImage(cgImage: $0) } ?? img
        remember(out, key)
        return out
    }
}

enum ReportRenderer {
    static let pageSize = CGSize(width: 612, height: 792)

    static func render(_ data: ReportData) -> (pdf: Data, pageCount: Int) {
        let meta: [String: Any] = [
            kCGPDFContextTitle as String: "Inspection Report — \(data.addressLine1)",
            kCGPDFContextAuthor as String: data.companyName,
            kCGPDFContextCreator as String: "VIMS"
        ]
        let fmt = UIGraphicsPDFRendererFormat()
        fmt.documentInfo = meta
        var pages = 0
        var formPages: [String: Int] = [:]
        let photoCache = ReportPhotoCache(full: data.fullQualityPhotos)
        func draw(total: Int, formTotals: [String: Int] = [:]) -> Data {
            // A fresh renderer per pass: a UIGraphicsPDFRenderer produced empty data when reused.
            let renderer = UIGraphicsPDFRenderer(bounds: CGRect(origin: .zero, size: pageSize), format: fmt)
            return renderer.pdfData { ctx in
                let w = Writer(ctx: ctx, data: data, photos: photoCache)
                w.totalPages = total
                w.formTotals = formTotals
                w.cover()
                switch data.layout {
                case .standard:
                    w.propertyInformation()
                    w.beginningNotes()
                    // v1.9 form reports (Wind Mitigation OIR-B1-1802, WDI): the form pages, then that section's pictures.
                    for s in data.sections {
                        if let f = s.form {
                            w.formReport(s, f)
                            if !s.photos.isEmpty { w.photos(s) }
                        } else {
                            w.section(s)
                        }
                    }
                    for s in data.sections where !s.photos.isEmpty && s.form == nil { w.photos(s) }
                    // v1.14: Planned Maintenance Recommendations — after the last checklist section, right before the Summary.
                    for n in data.notesLists { w.notesList(n) }
                    w.summary()
                case .texas:
                    w.trecInfoPage()
                    for f in data.formSections { w.trecChecklist(f) }
                    w.picturePages()
                    w.summary(subtitle: "Findings grouped by category")
                case .fourPoint:
                    w.fourPointForm()
                    w.picturePages()
                }
                pages = w.page
                formPages = w.formPagesUsed
            }
        }
        var pdf = draw(total: 0)
        // A second pass knows "Page X of Y" (Texas / 4-Point, and a form report's own "Page X of 4").
        if data.layout != .standard { pdf = draw(total: pages) } else if !formPages.isEmpty { pdf = draw(total: 0, formTotals: formPages) }
        return (pdf, pages)
    }

    // MARK: - Writer

    final class Writer {
        let ctx: UIGraphicsPDFRendererContext
        let d: ReportData
        var page = 0
        var totalPages = 0
        /// Texas checklist/TREC pages have no running header (they reproduce the TREC form).
        var headerless = false
        /// Form report pages (OIR-B1-1802) draw their own header/footer: set while one is printed, so an automatic page
        /// break (`ensure`) starts another form page.
        var pageStarter: (() -> Void)?
        /// Pages each form report used (first pass) / their totals for "Page X of N" (second pass).
        var formPagesUsed: [String: Int] = [:]
        var formTotals: [String: Int] = [:]
        var y: CGFloat = 0
        let m: CGFloat = 40
        var contentW: CGFloat { ReportRenderer.pageSize.width - m * 2 }
        var bottomLimit: CGFloat { ReportRenderer.pageSize.height - 58 }

        // palette
        let ink = UIColor(hex: 0x17222E), ink2 = UIColor(hex: 0x3F4E5E), ink3 = UIColor(hex: 0x5F6D7D)
        let line = UIColor(hex: 0xDDE5EE), line2 = UIColor(hex: 0xEEF2F7)
        let brand = UIColor(hex: 0x2F5EC9), brandDeep = UIColor(hex: 0x1E3D94), paper2 = UIColor(hex: 0xF4F7FA)

        let photoCache: ReportPhotoCache

        init(ctx: UIGraphicsPDFRendererContext, data: ReportData, photos: ReportPhotoCache = ReportPhotoCache()) {
            self.ctx = ctx; self.d = data; self.photoCache = photos
        }

        var cg: CGContext { ctx.cgContext }

        // MARK: primitives

        @discardableResult
        func text(_ s: String, _ font: UIFont, _ color: UIColor, x: CGFloat, y: CGFloat, w: CGFloat,
                  align: NSTextAlignment = .left, lineSpacing: CGFloat = 1.5) -> CGFloat {
            let p = NSMutableParagraphStyle()
            p.alignment = align
            p.lineSpacing = lineSpacing
            p.lineBreakMode = .byWordWrapping
            let a = NSAttributedString(string: s, attributes: [.font: font, .foregroundColor: color, .paragraphStyle: p])
            let r = a.boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
            a.draw(with: CGRect(x: x, y: y, width: w, height: ceil(r.height)), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
            return ceil(r.height)
        }

        func measure(_ s: String, _ font: UIFont, w: CGFloat, lineSpacing: CGFloat = 1.5) -> CGFloat {
            let p = NSMutableParagraphStyle()
            p.lineSpacing = lineSpacing
            let a = NSAttributedString(string: s, attributes: [.font: font, .paragraphStyle: p])
            return ceil(a.boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        }

        func fill(_ r: CGRect, _ c: UIColor, radius: CGFloat = 0) {
            c.setFill()
            UIBezierPath(roundedRect: r, cornerRadius: radius).fill()
        }

        func stroke(_ r: CGRect, _ c: UIColor, radius: CGFloat = 0, width: CGFloat = 0.75) {
            c.setStroke()
            let p = UIBezierPath(roundedRect: r.insetBy(dx: width / 2, dy: width / 2), cornerRadius: radius)
            p.lineWidth = width
            p.stroke()
        }

        func hline(_ y: CGFloat, x: CGFloat, w: CGFloat, _ c: UIColor, width: CGFloat = 0.6) {
            fill(CGRect(x: x, y: y, width: w, height: width), c)
        }

        func gradient(_ r: CGRect, _ from: UIColor, _ to: UIColor, radius: CGFloat = 0) {
            cg.saveGState()
            UIBezierPath(roundedRect: r, cornerRadius: radius).addClip()
            let colors = [from.cgColor, to.cgColor] as CFArray
            if let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) {
                cg.drawLinearGradient(g, start: CGPoint(x: r.minX, y: r.minY), end: CGPoint(x: r.maxX, y: r.maxY), options: [])
            }
            cg.restoreGState()
        }

        func image(_ img: UIImage, fit r: CGRect) {
            let s = img.size
            let scale = min(r.width / max(s.width, 1), r.height / max(s.height, 1))
            let sz = CGSize(width: s.width * scale, height: s.height * scale)
            img.draw(in: CGRect(x: r.midX - sz.width / 2, y: r.midY - sz.height / 2, width: sz.width, height: sz.height))
        }

        /// Company logo, or an initials badge on the brand color when none was uploaded.
        func logoMark(_ r: CGRect) {
            if let logo = d.logo { image(logo, fit: r); return }
            gradient(r, UIColor(hex: 0x5580E6), UIColor(hex: 0x1E3D94), radius: r.width * 0.22)
            let initials = Fmt.initials(d.companyName)
            let f = VFont.uDisplay(r.height * 0.4, .bold)
            text(initials, f, .white, x: r.minX, y: r.midY - f.lineHeight / 2, w: r.width, align: .center, lineSpacing: 0)
        }

        var brandParts: (String, String) {
            let words = d.companyName.split(separator: " ").map(String.init)
            if words.count >= 2, let last = words.last, ["Inspections", "Inspection", "Services", "LLC", "Inc."].contains(last) {
                return (words.dropLast().joined(separator: " "), last)
            }
            return (d.companyName, "")
        }

        // MARK: page furniture

        func newContentPage() {
            if let starter = pageStarter { starter(); return }
            ctx.beginPage()
            page += 1
            if headerless { y = 40 } else { runningHeader(); y = 96 }
            footer()
        }

        /// Called after an automatic page break so form pages can repeat their column headers.
        var onPageBreak: (() -> Void)?

        func ensure(_ h: CGFloat) {
            if y + h > bottomLimit { newContentPage(); onPageBreak?() }
        }

        func runningHeader() {
            let logoR = CGRect(x: m, y: 30, width: 34, height: 34)
            logoMark(logoR)
            let (b1, b2) = brandParts
            text(b1, VFont.uDisplay(12.5, .heavy), brandDeep, x: m + 42, y: 33, w: 250)
            if !b2.isEmpty { text(b2, VFont.uUI(8.5), ink3, x: m + 42, y: 49, w: 250) }
            var ay: CGFloat = 30
            ay += text(d.companyName, VFont.uUI(8.5, .semibold), ink, x: m + contentW - 240, y: ay, w: 240, align: .right, lineSpacing: 0)
            for l in d.companyAddressLines + [d.companyEmail] where !l.isEmpty {
                ay += text(l, VFont.uUI(7.8), ink2, x: m + contentW - 240, y: ay, w: 240, align: .right, lineSpacing: 0)
            }
            fill(CGRect(x: m, y: 76, width: contentW, height: 1.5), brand)
        }

        var pageOf: String { totalPages > 0 ? "Page \(page) of \(totalPages)" : "Page \(page)" }

        func footer() {
            let fy = ReportRenderer.pageSize.height - 44
            switch d.layout {
            case .texas:
                hline(fy, x: m, w: contentW, ink, width: 0.8)
                text("REI 7-6 (8/9/21)  ·  Promulgated by the Texas Real Estate Commission  ·  (512) 936-3000  ·  www.trec.texas.gov",
                     VFont.uUI(7), ink2, x: m, y: fy + 7, w: contentW - 90)
                text(pageOf, VFont.uUI(7), ink2, x: m + contentW - 90, y: fy + 7, w: 90, align: .right)
                return
            case .fourPoint:
                hline(fy, x: m, w: contentW, line)
                text("4-Point Inspection · \(d.addressLine1) · \(d.date)", VFont.uUI(7.5), ink3, x: m, y: fy + 8, w: 380)
                text(pageOf, VFont.uUI(7.5), ink3, x: m + contentW - 120, y: fy + 8, w: 120, align: .right)
                return
            case .standard:
                break
            }
            hline(fy, x: m, w: contentW, line)
            text(d.clientName, VFont.uUI(7.8, .bold), ink, x: m, y: fy + 8, w: 360)
            text("\(d.addressLine1) · \(d.date)", VFont.uUI(7.5), ink3, x: m, y: fy + 19, w: 360)
            text("Page \(page)", VFont.uUI(7.5), ink3, x: m + contentW - 120, y: fy + 8, w: 120, align: .right)
        }

        func pageTitle(_ title: String, _ sub: String) {
            text(title, VFont.uDisplay(15, .heavy), ink, x: m, y: y, w: contentW)
            y += 21
            text(sub, VFont.uUI(9), ink3, x: m, y: y, w: contentW)
            y += 22
        }

        func blockLabel(_ s: String) {
            ensure(30)
            y += 12
            text(s.uppercased(), VFont.uDisplay(9.5, .bold), brandDeep, x: m, y: y, w: contentW)
            y += 17
        }

        func note(_ s: String) {
            let h = measure(s, VFont.uUI(9), w: contentW - 20) + 16
            ensure(h)
            fill(CGRect(x: m, y: y, width: contentW, height: h), paper2, radius: 6)
            stroke(CGRect(x: m, y: y, width: contentW, height: h), line, radius: 6)
            text(s, VFont.uUI(9), ink2, x: m + 10, y: y + 8, w: contentW - 20)
            y += h
        }

        func infoGrid(_ pairs: [(String, String)]) {
            let colW = (contentW - 20) / 2
            var i = 0
            while i < pairs.count {
                let rowPairs = Array(pairs[i..<min(i + 2, pairs.count)])
                let h = rowPairs.map { max(measure($0.1, VFont.uUI(9.2, .semibold), w: colW * 0.55), 11) }.max()! + 12
                ensure(h)
                for (j, p) in rowPairs.enumerated() {
                    let x = m + CGFloat(j) * (colW + 20)
                    text(p.0, VFont.uUI(9.2), ink3, x: x, y: y + 6, w: colW * 0.45)
                    text(p.1, VFont.uUI(9.2, .semibold), ink, x: x + colW * 0.45, y: y + 6, w: colW * 0.55, align: .right)
                    hline(y + h - 0.6, x: x, w: colW, line2)
                }
                y += h
                i += 2
            }
        }

        // MARK: pages

        // MARK: cover — the client's design ("Cover - Master example", Oct 9 2026; covers.layout, report.html coverPage())

        /// Times New Roman like the client's Word covers (bold for labels, title, footer).
        func times(_ size: CGFloat, bold: Bool = false) -> UIFont {
            UIFont(name: bold ? "TimesNewRomanPS-BoldMT" : "TimesNewRomanPSMT", size: size)
                ?? UIFont(descriptor: UIFont.systemFont(ofSize: size, weight: bold ? .bold : .regular).fontDescriptor.withDesign(.serif)
                          ?? UIFont.systemFont(ofSize: size).fontDescriptor, size: size)
        }

        /// One line, cut with an ellipsis when it does not fit (cover field values).
        func oneLine(_ s: String, _ font: UIFont, x: CGFloat, y: CGFloat, w: CGFloat, align: NSTextAlignment = .left) {
            let p = NSMutableParagraphStyle()
            p.alignment = align
            p.lineBreakMode = .byTruncatingTail
            (s as NSString).draw(in: CGRect(x: x, y: y, width: max(w, 0), height: font.lineHeight + 2),
                                 withAttributes: [.font: font, .foregroundColor: UIColor.black, .paragraphStyle: p])
        }

        func cover() {
            ctx.beginPage()
            page += 1
            let L = d.coverLayout, pal = d.coverPalette
            func inch(_ v: Double) -> CGFloat { CGFloat(v * 72) }
            func rect(_ a: [Double]) -> CGRect {
                a.count == 4 ? CGRect(x: inch(a[0]), y: inch(a[1]), width: inch(a[2]), height: inch(a[3])) : .zero
            }
            let W = ReportRenderer.pageSize.width
            let box = rect(L.pageBox)

            // page box: Framed = light + soft deep glow, Shaded = light→mid→deep top to bottom, Solid = solid fill
            switch d.cover.style {
            case "Shaded":
                cg.saveGState()
                UIBezierPath(rect: box).addClip()
                let colors = [pal.light, pal.light, pal.mid, pal.deep, pal.deep].map(\.cgColor) as CFArray
                if let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 0.18, 0.56, 0.83, 1]) {
                    cg.drawLinearGradient(g, start: CGPoint(x: box.midX, y: box.minY), end: CGPoint(x: box.midX, y: box.maxY), options: [])
                }
                cg.restoreGState()
            case "Solid":
                fill(box, pal.solid)
            default:
                // CSS box-shadow 0 0 0.32in 0.06in deep: only the blurred shadow is wanted, so the shape is drawn
                // off the page and its shadow offset back under the box.
                let far: CGFloat = 4000
                cg.saveGState()
                cg.setShadow(offset: CGSize(width: far, height: 0), blur: inch(0.32), color: pal.deep.cgColor)
                fill(box.insetBy(dx: -inch(0.06), dy: -inch(0.06)).offsetBy(dx: -far, dy: 0), pal.deep)
                cg.restoreGState()
                fill(box, pal.light)
            }
            stroke(box, .black, width: 0.75)

            // company logo (top-left, aspect-fit) and company info (top-right, centered in its box)
            let logoR = rect(L.logo.rect)
            if let logo = d.logo {
                let s = logo.size
                let k = min(logoR.width / max(s.width, 1), logoR.height / max(s.height, 1))
                logo.draw(in: CGRect(x: logoR.minX, y: logoR.minY, width: s.width * k, height: s.height * k))
            } else {
                let side = min(logoR.width, logoR.height) * 0.8
                logoMark(CGRect(x: logoR.minX + 4, y: logoR.minY + 4, width: side, height: side))
            }
            let infoR = rect(L.companyInfo.rect)
            var iy = infoR.minY
            iy += text(d.companyName, times(10.5, bold: true), .black, x: infoR.minX, y: iy, w: infoR.width, align: .center, lineSpacing: 1)
            for l in d.companyAddressLines + [d.companyPhone, d.companyEmail] where !l.isEmpty && iy < infoR.maxY - 9 {
                iy += text(l, times(9.5), .black, x: infoR.minX, y: iy, w: infoR.width, align: .center, lineSpacing: 1)
            }

            // title
            let title = d.layout == .texas ? "Property Inspection Report" : d.layout == .fourPoint ? "4-Point Inspection Report" : L.title.text
            let tf = times(CGFloat(L.title.size), bold: true)
            oneLine(title, tf, x: 0, y: inch(L.title.centerY) - tf.lineHeight / 2, w: W, align: .center)

            // fields: bold labels, values on an underline. The address continuation (and the row after it) sit closer.
            let four = d.layout == .fourPoint
            let rows: [(String, String)] = four ? [
                ("Insured / Applicant", d.insuredName.isEmpty ? d.clientName : d.insuredName),
                ("Application / Policy #", d.policyNumber.isEmpty ? "—" : d.policyNumber),
                ("Address Inspected", d.addressLine1), ("", d.addressRest),
                ("Actual Year Built", d.yearBuilt.isEmpty ? "—" : d.yearBuilt), ("Date Inspected", d.date)
            ] : [
                ("Client Name", d.clientName), ("Address of Inspection", d.addressLine1), ("", d.addressRest),
                ("Date of Inspection", d.date), ("Real Estate Agent", d.agent)
            ]
            let lf = times(13, bold: true), vf = times(13)
            let fx = inch(L.fields.left), fr = inch(L.fields.right)
            // 4-Point has one more row than the client's master; tighten its gaps so the block still ends above the photo.
            let gap = inch(four ? L.fields.lineGap * 0.83 : L.fields.lineGap)
            let shortGap = gap * 0.766   // 0.36in for the 0.47in master gap
            let pad: CGFloat = 3.6       // value inset from the start of its underline
            func underline(_ x: CGFloat, _ w: CGFloat, _ rowY: CGFloat) {
                hline(rowY + lf.lineHeight + 1.2, x: x, w: w, .black, width: 0.75)
            }
            var fy = inch(L.fields.top)
            var lastVX = fx
            for (i, (l, v)) in rows.enumerated() {
                // Client Oct 17 (`fields.addressLine2`): the 2nd address line is symmetrical with the first — its
                // underline starts and ends exactly under the first line's value underline, not under the label.
                var vx = lastVX
                if !l.isEmpty {
                    oneLine(l, lf, x: fx, y: fy, w: fr - fx)
                    vx = fx + (l as NSString).size(withAttributes: [.font: lf]).width + 5
                }
                lastVX = vx
                underline(vx, fr - vx, fy)
                oneLine(v, vf, x: vx + pad, y: fy, w: fr - vx - pad * 2)
                let nextIsCont = i + 1 < rows.count && rows[i + 1].0.isEmpty
                fy += (l.isEmpty || nextIsCont) ? shortGap : gap
            }
            do {   // Name of Inspector + License # on one line (all report types)
                let licW = inch(1.445)
                let nl = ("Name of Inspector" as NSString).size(withAttributes: [.font: lf]).width + 5
                let ll = ("License #" as NSString).size(withAttributes: [.font: lf]).width + 5
                let lx = fr - licW - ll
                let nameEnd = lx - inch(0.12)
                oneLine("Name of Inspector", lf, x: fx, y: fy, w: nl)
                underline(fx + nl, nameEnd - fx - nl, fy)
                oneLine(d.inspector, vf, x: fx + nl + pad, y: fy, w: nameEnd - fx - nl - pad * 2)
                oneLine("License #", lf, x: lx, y: fy, w: ll)
                underline(lx + ll, licW, fy)
                oneLine(d.license, vf, x: lx + ll + pad, y: fy, w: licW - pad * 2)
            }

            // footer: ownership notice (+ the state's cover notice, e.g. Oregon). Client Oct 17 (`footer.box`): the same box
            // on every cover — bottom-left, never past the page center line, sized like the Hobbies – F1 Racing cover;
            // the mirror box on the right when the theme picture sits on the left (4th of July). Drawn above the art.
            let art = d.coverArt
            let boxes = L.footer.box ?? CoverLayoutDef.fallback.footer.box!
            let artOnLeft = (art?.rect.first ?? 8) < 2.0
            let fbox = rect(artOnLeft ? boxes.right : boxes.left)
            let footX = fbox.minX, footW = fbox.width
            // Client Oct 16: the signed-in company's name (Company profile) is underlined. A long company name steps
            // the size down (to 9 pt) so the notice stays inside its box.
            var size = CGFloat(L.footer.size)
            var ownership = ownershipAttr(L.footer.text, times(size, bold: true))
            while size > 9, measureAttr(ownership, w: footW) > fbox.height {
                size -= 0.5
                ownership = ownershipAttr(L.footer.text, times(size, bold: true))
            }
            let nf = times(9.5, bold: true)
            let ownH = measureAttr(ownership, w: footW)
            let noticeH = d.coverNotice.isEmpty ? 0 : measureCentered(d.coverNotice, nf, w: footW) + 4
            let footH = ownH + noticeH
            let footY = min(fbox.midY - footH / 2, box.maxY - 6 - footH)

            // property photo: aspect-fill and clipped; the box gives way when a long footer (Oregon notice) needs the room
            var pb = rect(L.photoBox.rect)
            if pb.maxY > footY - 5 { pb.size.height = max(footY - 5 - pb.minY, pb.height * 0.6) }
            if let url = d.coverPhoto,
               let photo = photoCache.image(url, fill: pb.size, ppi: ReportPhotoCache.coverPPI, quality: ReportPhotoCache.coverQuality,
                                            fullMaxPixel: 1800) {
                fill(pb, .white)
                photo.draw(in: pb)
            } else {
                text("Picture of\nProperty.", times(9), .black, x: box.minX + 4, y: pb.minY + 1, w: pb.minX - box.minX - 8, lineSpacing: 0)
            }
            let bw = CGFloat(L.photoBox.border)
            stroke(pb, .black, width: bw)

            // theme artwork over the page and the photo box, clipped to the page box
            if let a = art, a.rect.count == 4, let img = CoverArtImages.image(a) {
                cg.saveGState()
                UIBezierPath(rect: box).addClip()
                img.draw(in: rect(a.rect))
                cg.restoreGState()
            }
            // the footer text stays in front where wide art still reaches it (the client's Fall / 4th of July covers)
            ownership.draw(with: CGRect(x: footX, y: footY, width: footW, height: ownH + 2), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
            if !d.coverNotice.isEmpty { textCentered(d.coverNotice, nf, x: footX, y: footY + ownH + 4, w: footW) }
        }

        private func centeredAttr(_ s: String, _ font: UIFont) -> NSAttributedString {
            let p = NSMutableParagraphStyle()
            p.alignment = .center
            p.lineBreakMode = .byWordWrapping
            p.lineHeightMultiple = 1.08
            return NSAttributedString(string: s, attributes: [.font: font, .foregroundColor: UIColor.black, .paragraphStyle: p])
        }

        /// Cover ownership notice: `{companyName}` → the company's name, underlined; the rest as `centeredAttr`.
        private func ownershipAttr(_ template: String, _ font: UIFont) -> NSAttributedString {
            let parts = template.components(separatedBy: "{companyName}")
            let a = NSMutableAttributedString()
            for (i, part) in parts.enumerated() {
                if i > 0 {
                    let name = NSMutableAttributedString(attributedString: centeredAttr(d.companyName, font))
                    name.addAttribute(.underlineStyle, value: NSUnderlineStyle.single.rawValue, range: NSRange(location: 0, length: name.length))
                    a.append(name)
                }
                a.append(centeredAttr(part, font))
            }
            return a
        }

        private func measureAttr(_ a: NSAttributedString, w: CGFloat) -> CGFloat {
            ceil(a.boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        }

        func measureCentered(_ s: String, _ font: UIFont, w: CGFloat) -> CGFloat {
            ceil(centeredAttr(s, font).boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude),
                                                    options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        }

        func textCentered(_ s: String, _ font: UIFont, x: CGFloat, y: CGFloat, w: CGFloat) {
            let a = centeredAttr(s, font)
            a.draw(with: CGRect(x: x, y: y, width: w, height: measureCentered(s, font, w: w) + 2),
                   options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
        }

        func propertyInformation() {
            newContentPage()
            pageTitle("Property Information", "Inspection details & property description")
            infoGrid(d.propertyInfo)
            blockLabel("Additional inspection services")
            note(d.services.isEmpty ? "None selected" : d.services.joined(separator: " · "))
        }

        func beginningNotes() {
            newContentPage()
            pageTitle("Beginning Notes", "Conditions at the time of inspection")
            infoGrid(d.beginning)
            blockLabel("Buyer’s areas of concern")
            note(d.concerns.isEmpty ? "None noted." : d.concerns)
            blockLabel("Apparent hazards observed before inspection")
            note(d.hazards.isEmpty ? "None noted." : d.hazards)
        }

        func sectionTitle(_ number: Int, _ name: String) {
            ensure(44)
            let r = CGRect(x: m, y: y, width: contentW, height: 28)
            fill(r, brand, radius: 7)
            let num = ChecklistCatalog.numberLabel(number)     // "—" for 99+ (no checklist number)
            let nw = (num as NSString).size(withAttributes: [.font: VFont.uDisplay(11, .heavy)]).width + 12
            fill(CGRect(x: m + 10, y: y + 6, width: nw, height: 16), UIColor.white.withAlphaComponent(0.2), radius: 5)
            text(num, VFont.uDisplay(11, .heavy), .white, x: m + 10, y: y + 7, w: nw, align: .center)
            text(name, VFont.uDisplay(12, .bold), .white, x: m + 18 + nw, y: y + 6.5, w: contentW - nw - 30)
            y += 38
        }

        func section(_ s: ReportSection) {
            newContentPage()
            sectionTitle(s.number, s.title)
            if s.rows.isEmpty && s.airTable == nil && s.reportNote.isEmpty {
                note("No line items were recorded for this section.")
            }
            for r in s.rows {
                switch r.kind {
                case .header(let h):
                    ensure(40)
                    y += 6
                    let hr = CGRect(x: m, y: y, width: contentW, height: 20)
                    fill(hr, paper2, radius: 4)
                    fill(CGRect(x: m, y: y, width: 2.5, height: 20), brand)
                    text(h, VFont.uDisplay(9.5, .bold), brandDeep, x: m + 10, y: y + 4, w: contentW - 20)
                    y += 26
                case .line(let k, let v):
                    let kw = contentW * 0.52, vw = contentW * 0.48 - 8
                    let vf = VFont.uUI(9.2, .semibold)
                    // Data v1.29 (client Dec 2): recall marks after warned options, the item's note under the answer.
                    let marked = r.marks.isEmpty ? nil : MarkedAnswer(v, marks: r.marks, font: vf, color: ink, width: vw)
                    let noteFont = VFont.uUI(7.6)
                    let vh = marked?.height ?? measure(v, vf, w: vw)
                    let nh = r.note.map { measure($0, noteFont, w: vw, lineSpacing: 1) + 2 } ?? 0
                    let h = max(measure(k, VFont.uUI(9.2), w: kw - 8), vh + nh) + 11
                    ensure(h)
                    text(k, VFont.uUI(9.2), ink2, x: m + 4, y: y + 5, w: kw - 8)
                    if let marked { marked.draw(at: CGPoint(x: m + kw, y: y + 5)) } else { text(v, vf, ink, x: m + kw, y: y + 5, w: vw) }
                    if let note = r.note { text(note, noteFont, ink3, x: m + kw, y: y + 5 + vh + 2, w: vw, lineSpacing: 1) }
                    hline(y + h - 0.6, x: m, w: contentW, line2)
                    y += h
                }
            }
            if let t = s.airTable {
                if !s.rows.isEmpty { y += 10 }
                airQuality(t)
            }
            if !s.reportNote.isEmpty { reportNote(s.reportNote) }
            if let o = s.overall {
                ensure(40)
                y += 10
                let r = CGRect(x: m, y: y, width: contentW, height: 26)
                fill(r, UIColor(hex: 0xE7F4EE), radius: 6)
                stroke(r, UIColor(hex: 0xBFE3D0), radius: 6)
                text("Overall condition", VFont.uUI(9.5), ink, x: m + 12, y: y + 7, w: 200)
                text(o, VFont.uUI(9.5, .bold), UIColor(hex: 0x1F7A52), x: m + contentW - 212, y: y + 7, w: 200, align: .right)
                y += 26
            }
            if !s.comments.isEmpty {
                blockLabel("Comments")
                note(s.comments)
            }
            if !s.findings.isEmpty {
                blockLabel("Findings")
                for f in s.findings { findingLine(f, number: nil) }
            }
        }

        /// Data v1.14 `notes` section (client Oct 30): its title band, then only the filled lines as a numbered list (1, 2,
        /// 3 … renumbered, no gaps), each wrapping to show the whole entry.
        func notesList(_ n: ReportNotesList) {
            newContentPage()
            sectionTitle(n.number, n.title)
            let f = VFont.uUI(9.6), nf = VFont.uUI(9.6, .bold)
            let numW: CGFloat = 22, gap: CGFloat = 8
            let tw = contentW - numW - gap - 8
            for (i, line) in n.lines.enumerated() {
                let h = measure(line, f, w: tw) + 12
                ensure(h)
                text("\(i + 1).", nf, brandDeep, x: m + 4, y: y + 6, w: numW, align: .right)
                text(line, f, ink, x: m + 4 + numW + gap, y: y + 6, w: tw)
                hline(y + h - 0.6, x: m, w: contentW, line2)
                y += h
            }
        }

        /// Data v1.8 `reportNote` (client Oct 17, Radon): the section's explanatory paragraphs under its lines (the
        /// measured level) and above Overall condition. Generic: any section with a reportNote prints it here.
        func reportNote(_ paragraphs: [String]) {
            let f = VFont.uUI(9.2)
            y += 10
            for p in paragraphs {
                let h = measure(p, f, w: contentW - 8, lineSpacing: 2)
                ensure(h + 6)
                text(p, f, ink2, x: m + 4, y: y, w: contentW - 8, lineSpacing: 2)
                y += h + 6
            }
        }

        // MARK: Indoor Air Quality table (client's format, Oct 12 2026)

        private var aqLevelW: CGFloat { 112 }
        private var aqRatingW: CGFloat { 104 }
        private var aqPollutantW: CGFloat { contentW - aqLevelW - aqRatingW - 12 }
        private let aqPollutantFont = VFont.uUI(10)
        private let aqSubFont = VFont.uUI(7.6)

        private func aqRowHeight(_ r: AirQualityTable.Row, prefix: String) -> CGFloat {
            let half = (contentW - 14) / 2
            let top = max(measure(r.pollutant, aqPollutantFont, w: aqPollutantW, lineSpacing: 1), 16)
            let sub = max(r.reference.isEmpty ? 0 : measure(r.reference, aqSubFont, w: half, lineSpacing: 1),
                          r.action.isEmpty ? 0 : measure(prefix + r.action, aqSubFont, w: half, lineSpacing: 1))
            return 8 + top + (sub > 0 ? 5 + sub : 0) + 8
        }

        /// Legend (top-right) and the "Level Measured" / "Air Quality Rating" column heads; repeated after a page break.
        private func aqHead(_ def: AirQualityDef, legend: Bool) {
            if legend, !def.legendLine.isEmpty {
                text(def.legendLine, VFont.uUI(8.6, .semibold), ink, x: m, y: y, w: contentW, align: .right, lineSpacing: 0)
                y += 18
            }
            let hf = VFont.uUI(8.4, .bold)
            let lx = m + aqPollutantW + 6
            text(def.levelHead, hf, ink2, x: lx, y: y, w: aqLevelW, align: .center, lineSpacing: 0)
            text(def.ratingHead, hf, ink2, x: lx + aqLevelW + 6, y: y, w: aqRatingW, align: .center, lineSpacing: 0)
            y += 14
            hline(y, x: m, w: contentW, line)
            y += 1
        }

        func airQuality(_ t: AirQualityTable) {
            let prefix = t.def.prefix
            let headH: CGFloat = (t.def.legendLine.isEmpty ? 0 : 18) + 15
            ensure(headH + (t.rows.first.map { aqRowHeight($0, prefix: prefix) } ?? 0))
            aqHead(t.def, legend: true)
            let previous = onPageBreak
            onPageBreak = { [unowned self] in self.aqHead(t.def, legend: false) }
            defer { onPageBreak = previous }
            let half = (contentW - 14) / 2
            for r in t.rows {
                let h = aqRowHeight(r, prefix: prefix)
                ensure(h)
                let top = y + 8
                // pollutant: code bold, " – name" regular
                let p = NSMutableParagraphStyle(); p.lineSpacing = 1
                let a = NSMutableAttributedString(string: r.pollutant, attributes: [.font: aqPollutantFont, .foregroundColor: ink, .paragraphStyle: p])
                if !r.code.isEmpty, r.pollutant.hasPrefix(r.code) {
                    a.addAttribute(.font, value: VFont.uUI(10, .bold), range: NSRange(location: 0, length: (r.code as NSString).length))
                }
                let ph = max(measure(r.pollutant, aqPollutantFont, w: aqPollutantW, lineSpacing: 1), 16)
                a.draw(with: CGRect(x: m + 4, y: top, width: aqPollutantW - 4, height: ph + 2), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
                // level on an underline (blank underline when not measured)
                let lx = m + aqPollutantW + 6
                if !r.level.isEmpty {
                    text(r.level, VFont.uUI(9.6), ink, x: lx + 6, y: top, w: aqLevelW - 12, align: .center, lineSpacing: 0)
                }
                hline(top + 15.5, x: lx + 14, w: aqLevelW - 28, ink3, width: 0.7)
                // rating, bold
                if !r.rating.isEmpty {
                    text(r.rating, VFont.uUI(11.5, .bold), ink, x: lx + aqLevelW + 6, y: top - 1.5, w: aqRatingW, align: .center, lineSpacing: 0)
                }
                // reference (left) and corrective action (right), small
                let sy = top + ph + 5
                if !r.reference.isEmpty { text(r.reference, aqSubFont, ink2, x: m + 4, y: sy, w: half - 4, lineSpacing: 1) }
                if !r.action.isEmpty { text(prefix + r.action, aqSubFont, ink2, x: m + half + 14, y: sy, w: half - 4, align: .right, lineSpacing: 1) }
                hline(y + h - 0.6, x: m, w: contentW, line2)
                y += h
            }
        }

        /// stateRules summaryDisclosure (Oklahoma) — report.html okBox(): note with an amber left rule.
        func stateDisclosure() {
            let tw = contentW - 26
            let titleF = VFont.uUI(9.5, .bold), bodyF = VFont.uUI(9.2)
            let h = 10 + measure(d.summaryDisclosureTitle, titleF, w: tw) + 3 + measure(d.summaryDisclosure, bodyF, w: tw) + 10
            ensure(h)
            let r = CGRect(x: m, y: y, width: contentW, height: h)
            fill(r, paper2, radius: 6)
            stroke(r, line, radius: 6)
            fill(CGRect(x: m, y: y, width: 3, height: h), UIColor(hex: 0xC98A1A))
            var ty = y + 10
            ty += text(d.summaryDisclosureTitle, titleF, ink, x: m + 14, y: ty, w: tw) + 3
            text(d.summaryDisclosure, bodyF, ink2, x: m + 14, y: ty, w: tw)
            y += h + 14
        }

        /// Section pages: "Cat N" badge + "custom — quick". Summary of Findings: the per-category number and the same
        /// line as the app's Summary screen (client Oct 16) — **Section** — custom comment — quick comment.
        func findingLine(_ f: Finding, number: Int?) {
            let lead: CGFloat = 26
            let label = number.map(String.init) ?? "Cat \(f.category)"
            if number == nil {
                let body = f.detail
                let h = measure(body, VFont.uUI(9.2), w: contentW - lead - 20) + 12
                ensure(h)
                let c = [UIColor(hex: 0xD0584A), UIColor(hex: 0xC98A1A), UIColor(hex: 0x2F9E6B)][max(0, min(2, f.category - 1))]
                fill(CGRect(x: m + 4, y: y + 6, width: 30, height: 13), c, radius: 6.5)
                text(label, VFont.uUI(7, .bold), .white, x: m + 4, y: y + 7.5, w: 30, align: .center)
                text(body, VFont.uUI(9.2), ink2, x: m + 42, y: y + 5, w: contentW - 50)
                hline(y + h - 0.6, x: m, w: contentW, line2)
                y += h
            } else {
                let p = NSMutableParagraphStyle(); p.lineSpacing = 1.5
                let a = NSMutableAttributedString(string: d.title(f.section), attributes: [.font: VFont.uUI(9.2, .bold), .foregroundColor: ink, .paragraphStyle: p])
                a.append(NSAttributedString(string: f.lineParts.map { " — \($0)" }.joined(), attributes: [.font: VFont.uUI(9.2), .foregroundColor: ink2, .paragraphStyle: p]))
                let w = contentW - lead - 24
                let h = ceil(a.boundingRect(with: CGSize(width: w, height: .greatestFiniteMagnitude),
                                            options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height) + 12
                ensure(h)
                text(label, VFont.uUI(9.2, .bold), ink, x: m + 12, y: y + 5, w: 20)
                a.draw(with: CGRect(x: m + 12 + lead, y: y + 5, width: w, height: h), options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
                hline(y + h - 0.6, x: m, w: contentW, line2)
                y += h
            }
        }

        func photos(_ s: ReportSection) {
            newContentPage()
            sectionTitle(s.number, "\(s.title) · Photos")
            let cols = 2
            let gap: CGFloat = 14
            let cw = (contentW - gap) / CGFloat(cols)
            let ih: CGFloat = cw * 0.62
            for (i, p) in s.photos.enumerated() {
                let capH: CGFloat = p.comment == nil ? 22 : 22 + measure(p.comment!, VFont.uUI(8), w: cw - 16) + 2
                let cardH = ih + capH
                let col = i % cols
                if col == 0 {
                    let rowH = cardH
                    if y + rowH > bottomLimit {
                        newContentPage()
                        sectionTitle(s.number, "\(s.title) · Photos")
                    }
                }
                let x = m + CGFloat(col) * (cw + gap)
                let r = CGRect(x: x, y: y, width: cw, height: cardH)
                fill(r, .white, radius: 6)
                let box = CGRect(x: x, y: y, width: cw, height: ih)
                if let img = photoCache.image(p.url, fill: box.size) {
                    cg.saveGState()
                    UIBezierPath(roundedRect: box, byRoundingCorners: [.topLeft, .topRight], cornerRadii: CGSize(width: 6, height: 6)).addClip()
                    img.draw(in: box)
                    cg.restoreGState()
                } else {
                    fill(CGRect(x: x, y: y, width: cw, height: ih), paper2)
                }
                if let f = p.flag {
                    let c = [UIColor(hex: 0xD0584A), UIColor(hex: 0xC98A1A), UIColor(hex: 0x2F9E6B)][max(0, min(2, f - 1))]
                    fill(CGRect(x: x + 8, y: y + 8, width: 48, height: 15), UIColor(hex: 0xD0584A), radius: 7.5)
                    text("Concern", VFont.uUI(7.2, .bold), .white, x: x + 8, y: y + 10, w: 48, align: .center)
                    fill(CGRect(x: x + cw - 44, y: y + ih + 5, width: 36, height: 13), c, radius: 6.5)
                    text("Cat \(f)", VFont.uUI(7, .bold), .white, x: x + cw - 44, y: y + ih + 6.5, w: 36, align: .center)
                }
                text(p.caption, VFont.uUI(8.4), ink2, x: x + 8, y: y + ih + 5, w: cw - 60)
                if let c = p.comment { text(c, VFont.uUI(8), ink3, x: x + 8, y: y + ih + 19, w: cw - 16) }
                stroke(r, line, radius: 6)
                if col == cols - 1 || i == s.photos.count - 1 {
                    // advance by the tallest card in this row
                    let rowStart = i - col
                    let tallest = s.photos[rowStart...i].map { q -> CGFloat in
                        ih + (q.comment == nil ? 22 : 22 + measure(q.comment!, VFont.uUI(8), w: cw - 16) + 2)
                    }.max() ?? cardH
                    y += tallest + gap
                }
            }
        }

        func summary(subtitle: String = "Findings grouped by category, in the order they appear in the report") {
            headerless = false
            onPageBreak = nil
            newContentPage()
            pageTitle("Summary of Findings", subtitle)
            if !d.summaryDisclosure.isEmpty { stateDisclosure() }
            let order = d.sections.map(\.name)
            for c in d.categories {
                let items = d.findings.filter { $0.category == c.id }.sorted { a, b in
                    (order.firstIndex(of: a.section) ?? 999) < (order.firstIndex(of: b.section) ?? 999)
                }
                ensure(60)
                let topPage = page
                let color = [UIColor(hex: 0xD0584A), UIColor(hex: 0xC98A1A), UIColor(hex: 0x2F9E6B)][max(0, min(2, c.id - 1))]
                let bg = [UIColor(hex: 0xFBE9E6), UIColor(hex: 0xFBF1DD), UIColor(hex: 0xE7F4EE)][max(0, min(2, c.id - 1))]
                let top = y
                fill(CGRect(x: m, y: y, width: contentW, height: 42), bg, radius: 8)
                fill(CGRect(x: m + 12, y: y + 9, width: 24, height: 24), color, radius: 6)
                text("\(c.id)", VFont.uDisplay(12, .heavy), .white, x: m + 12, y: y + 13, w: 24, align: .center)
                let head = NSMutableAttributedString(string: "Category \(c.id)", attributes: [.font: VFont.uDisplay(11, .bold), .foregroundColor: ink])
                head.append(NSAttributedString(string: " · \(c.label)", attributes: [.font: VFont.uDisplay(11, .semibold), .foregroundColor: ink2]))
                head.draw(at: CGPoint(x: m + 46, y: y + 8))
                text(c.note, VFont.uUI(8.5), ink3, x: m + 46, y: y + 23, w: contentW - 100)
                text("\(items.count)", VFont.uUI(11, .bold), ink, x: m + contentW - 50, y: y + 14, w: 38, align: .right)
                y += 42
                if items.isEmpty {
                    ensure(20)
                    text("No findings in this category.", VFont.uUI(9), ink3, x: m + 12, y: y + 5, w: contentW - 24)
                    y += 20
                }
                for (i, f) in items.enumerated() { findingLine(f, number: i + 1) }
                if page == topPage, y > top { stroke(CGRect(x: m, y: top, width: contentW, height: y - top), line, radius: 8) }
                y += 12
            }
            if !d.reviewURL.isEmpty {
                blockLabel("How did we do?")
                note("We’d appreciate your feedback. Leave a review of your inspection: \(d.reviewURL)")
            }
        }
    }
}
