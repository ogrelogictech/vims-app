#if DEBUG
import Foundation
import UIKit
import CoreImage
import PDFKit

// DEBUG only. Report PDF size check (0.41.2: report photos compressed so a High Detail report emails as a normal
// attachment, under Gmail's 25 MB limit):
//   -pdfSizeTest N        with -skipLogin: create (once) "PDF Size N" at "N Photo Test Ln", High Detail, with N
//                         camera-like photos (4032×3024, detailed and noisy, saved through `addPhoto` as the camera
//                         does) spread over its sections and photo categories, every 6th one marked up (lines, an
//                         arrow stamp) the way the markup screen saves it, every 4th flagged, every 3rd with a comment.
//                         Then renders the report and prints PDFSIZE lines: bytes, MB, pages, per-photo average,
//                         render time, and the stored photos' size. The PDF is written to Documents/pdfsize-N.pdf.
//   -pdfSizeType TYPE     with -pdfSizeTest: the inspection type (default "Real Estate Sale"; e.g. "4 Point Inspection"
//                         for the picture-grid layout). The inspection is then "PDF Size N TYPE".
//   -pdfSizeExit          quit after the PDFSIZE lines (scripted runs)
extension DebugLaunch {
    @MainActor
    static func pdfSizeTest(_ store: AppStore) {
        guard let n = value("-pdfSizeTest").flatMap(Int.init), n > 0, store.session != nil else { return }
        let type = value("-pdfSizeType") ?? "Real Estate Sale"
        let client = type == "Real Estate Sale" ? "PDF Size \(n)" : "PDF Size \(n) \(type)"
        let id: UUID
        let t0 = Date()
        if let found = store.inspections.first(where: { $0.clientName == client }) {
            id = found.id
        } else {
            var d = store.newInspectionDraft()
            d.fields["Client name"] = client
            d.fields["Inspection address"] = "\(n) Photo Test Ln, Salt Lake City, UT 84101"
            d.fields["Date"] = "2026-12-01"
            d.fields["Time"] = "09:00"
            d.inspType = type
            d.structure = "Single Family"
            d.depth = .high
            d.rooms = ["Attic", "Garage", "Living Room", "Dining Room", "Laundry Room", "Kitchen"]
            d.counts["bathrooms"] = 2
            d.counts["bedrooms"] = 3
            d.counts["kitchens"] = 1
            id = store.buildChecklist(from: d)
            guard let insp = store.inspection(id) else { return }
            let cat = store.catalog(for: insp)
            // Sections with photo categories, round-robin, so the photos spread over the report like a real one.
            let slots: [(String, [String])] = insp.leafSections.compactMap { s in
                let c = cat.photoCategories(s, depth: insp.depth)
                return c.isEmpty ? nil : (s, c)
            }
            guard !slots.isEmpty else { print("PDFSIZE no photo sections"); return }
            let q = store.config.findings.quickComments
            for i in 0..<n {
                let (section, cats) = slots[i % slots.count]
                let category = cats[(i / slots.count) % cats.count]
                let photo = autoreleasepool { pdfSizePhoto(i) }
                guard let ref = store.addPhoto(id, section: section, category: category, image: photo) else { continue }
                if i % 6 == 0, let stored = UIImage(contentsOfFile: store.files.url(for: ref.file).path) {
                    let marked = autoreleasepool { pdfSizeMarkup(stored, i) }
                    store.saveMarkup(id, section: section, category: category, photoID: ref.id, flattened: marked,
                                     comment: i % 3 == 0 ? "Marked: moisture staining at the arrow, recommend evaluation by a licensed contractor." : nil)
                } else if i % 3 == 0 {
                    store.saveMarkup(id, section: section, category: category, photoID: ref.id, flattened: nil,
                                     comment: "Photo \(i + 1): \(q.isEmpty ? "monitor" : q[i % q.count])")
                }
                if i % 4 == 0 {
                    let flag = 1 + (i / 4) % 3
                    store.update(id, markDirty: false) { insp in
                        if let j = insp.photos[section]?[category]?.firstIndex(where: { $0.id == ref.id }) { insp.photos[section]?[category]?[j].flag = flag }
                        insp.findings.append(Finding(category: flag, text: "\(category): photo \(i + 1)", section: section, photoID: ref.id,
                                                     custom: "photo \(i + 1)", quick: ""))
                    }
                }
                if (i + 1) % 25 == 0 { print("PDFSIZE seeding \(i + 1)/\(n)"); fflush(stdout) }
            }
            store.flushNow()
            print("PDFSIZE seeded \(client) photos=\(n) sections=\(slots.count) in \(String(format: "%.1f", Date().timeIntervalSince(t0)))s")
        }
        // Only completed sections print (with their photos): mark every section that has photos done.
        store.update(id, markDirty: false) { insp in
            for (s, cats) in insp.photos where cats.values.contains(where: { !$0.isEmpty }) { insp.status[s] = .done }
        }
        guard let insp = store.inspection(id), var data = store.reportData(id) else { return }
        // -pdfCompressed: measure the 0.41.2 JPEG photos even when the data says "full" (v1.30 reportDelivery.photos).
        if CommandLine.arguments.contains("-pdfCompressed") { data.fullQualityPhotos = false }
        let refs = insp.photos.values.flatMap { $0.values.flatMap { $0 } }
        let stored = refs.reduce(0) { sum, r in
            sum + ((try? FileManager.default.attributesOfItem(atPath: store.files.url(for: r.file).path)[.size] as? Int) ?? 0)
        }
        let t1 = Date()
        let r = ReportRenderer.render(data)
        let secs = Date().timeIntervalSince(t1)
        let bytes = r.pdf.count
        let mb = Double(bytes) / 1_048_576
        print("PDFSIZE app=\(Bundle.main.infoDictionary?["CFBundleShortVersionString"] ?? "?") (\(Bundle.main.infoDictionary?["CFBundleVersion"] ?? "?")) type=\(type) depth=\(insp.depth.rawValue)")
        print("PDFSIZE fullQualityPhotos=\(data.fullQualityPhotos)")
        print("PDFSIZE settings grid ppi=\(ReportPhotoCache.ppi) q=\(ReportPhotoCache.quality) cover ppi=\(ReportPhotoCache.coverPPI) q=\(ReportPhotoCache.coverQuality)")
        print("PDFSIZE photos=\(refs.count) storedPhotos=\(stored) bytes (avg \(refs.isEmpty ? 0 : stored / refs.count / 1024) KB)")
        print("PDFSIZE pdf bytes=\(bytes) MB=\(String(format: "%.2f", mb)) pages=\(r.pageCount) perPhotoKB=\(refs.isEmpty ? 0 : bytes / refs.count / 1024) render=\(String(format: "%.2f", secs))s")
        print("PDFSIZE under18MB=\(bytes < 18 * 1_048_576) under25MB=\(bytes < 25 * 1_048_576)")
        if let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            let u = docs.appendingPathComponent(type == "Real Estate Sale" ? "pdfsize-\(n).pdf" : "pdfsize-\(n)-\(type.replacingOccurrences(of: " ", with: "-")).pdf")
            try? r.pdf.write(to: u)
            print("PDFSIZE wrote \(u.path)")
        }
        print("PDFSIZE done")
        if has("-pdfSizeExit") { fflush(stdout); exit(0) }
    }

    /// A camera-like 4032×3024 photo: a scene (siding / shingles / drywall / framing / concrete, with edges, fixtures and
    /// printed labels) under multi-scale texture and fine sensor grain — detail that compresses like a real photo
    /// (about 0.6–1 MB once `addPhoto` stores it at 2048 px), not a flat color.
    static func pdfSizePhoto(_ i: Int) -> UIImage {
        let size = CGSize(width: 4032, height: 3024)
        var rng = SeededRandom(seed: UInt64(i) &* 2_654_435_761 &+ 97)
        func r(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * CGFloat(rng.next()) }
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = 1
        fmt.opaque = true
        let hue = r(0, 1)
        let scene = UIGraphicsImageRenderer(size: size, format: fmt).image { rc in
            let cg = rc.cgContext
            // sky / ceiling gradient
            let top = UIColor(hue: hue, saturation: r(0.1, 0.35), brightness: r(0.55, 0.9), alpha: 1)
            let bottom = UIColor(hue: fmod(hue + 0.08, 1), saturation: r(0.15, 0.5), brightness: r(0.3, 0.6), alpha: 1)
            if let g = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: [top.cgColor, bottom.cgColor] as CFArray, locations: [0, 1]) {
                cg.drawLinearGradient(g, start: .zero, end: CGPoint(x: r(0, 800), y: size.height), options: [])
            }
            switch i % 5 {
            case 0: // lap siding
                var y: CGFloat = r(-60, 0)
                while y < size.height {
                    let h = r(110, 150)
                    UIColor(hue: hue, saturation: r(0.15, 0.3), brightness: r(0.55, 0.75), alpha: 1).setFill()
                    cg.fill(CGRect(x: 0, y: y, width: size.width, height: h))
                    UIColor(white: 0.12, alpha: 0.55).setFill()
                    cg.fill(CGRect(x: 0, y: y + h - 10, width: size.width, height: 10))
                    y += h
                }
            case 1: // shingles
                var y: CGFloat = 0, row = 0
                while y < size.height {
                    var x: CGFloat = row % 2 == 0 ? 0 : -60
                    while x < size.width {
                        let w = r(90, 160)
                        UIColor(hue: 0.08, saturation: r(0.05, 0.25), brightness: r(0.18, 0.42), alpha: 1).setFill()
                        cg.fill(CGRect(x: x + 3, y: y + 3, width: w - 6, height: 84))
                        x += w
                    }
                    y += 90; row += 1
                }
            case 2: // drywall with a stain
                UIColor(white: r(0.78, 0.9), alpha: 1).setFill()
                cg.fill(CGRect(origin: .zero, size: size))
                for _ in 0..<6 {
                    UIColor(hue: 0.1, saturation: 0.5, brightness: 0.45, alpha: r(0.08, 0.2)).setFill()
                    let c = CGPoint(x: r(800, 3200), y: r(600, 2400)), rr = r(150, 700)
                    cg.fillEllipse(in: CGRect(x: c.x - rr, y: c.y - rr * 0.7, width: rr * 2, height: rr * 1.4))
                }
            case 3: // framing / attic
                for k in 0..<14 {
                    let x = CGFloat(k) * 300 + r(-30, 30)
                    UIColor(hue: 0.09, saturation: r(0.35, 0.55), brightness: r(0.45, 0.7), alpha: 1).setFill()
                    cg.fill(CGRect(x: x, y: 0, width: r(70, 90), height: size.height))
                }
            default: // concrete with cracks
                UIColor(white: r(0.5, 0.7), alpha: 1).setFill()
                cg.fill(CGRect(origin: .zero, size: size))
            }
            // edges and fixtures: pipes, wires, a box, cracks
            for _ in 0..<Int(r(6, 14)) {
                UIColor(hue: r(0, 1), saturation: r(0, 0.6), brightness: r(0.1, 0.9), alpha: 1).setStroke()
                cg.setLineWidth(r(4, 40))
                cg.move(to: CGPoint(x: r(0, size.width), y: r(0, size.height)))
                for _ in 0..<4 { cg.addLine(to: CGPoint(x: r(0, size.width), y: r(0, size.height))) }
                cg.strokePath()
            }
            for _ in 0..<3 {
                UIColor(white: r(0.05, 0.25), alpha: 0.8).setStroke()
                cg.setLineWidth(r(3, 8))
                var p = CGPoint(x: r(0, size.width), y: r(0, size.height))
                cg.move(to: p)
                for _ in 0..<30 { p.x += r(-70, 90); p.y += r(-40, 70); cg.addLine(to: p) }
                cg.strokePath()
            }
            let box = CGRect(x: r(300, 2800), y: r(300, 1800), width: r(500, 900), height: r(600, 1000))
            UIColor(white: r(0.6, 0.85), alpha: 1).setFill()
            cg.fill(box)
            UIColor(white: 0.2, alpha: 1).setStroke()
            cg.setLineWidth(12)
            cg.stroke(box)
            // a printed label (data-plate text)
            let label = "MODEL VPI-\(1000 + i)  SER \(i * 7919 % 100000)\n120V 60Hz 15A  MFD 2014\nCAUTION: DISCONNECT POWER"
            (label as NSString).draw(in: box.insetBy(dx: 30, dy: 40), withAttributes: [.font: UIFont.monospacedSystemFont(ofSize: 44, weight: .semibold),
                                                                                         .foregroundColor: UIColor(white: 0.1, alpha: 1)])
        }
        // texture: value noise at several scales (surface variation, light falloff) + fine grain (sensor noise)
        let ctx = CIContext(options: [.useSoftwareRenderer: false])
        guard let base = CIImage(image: scene) else { return scene }
        let extent = base.extent
        let noise = CIFilter(name: "CIRandomGenerator")!.outputImage!.transformed(by: CGAffineTransform(translationX: CGFloat(i * 131 % 512), y: CGFloat(i * 71 % 512)))
        func octave(_ scale: CGFloat, _ amount: CGFloat) -> CIImage {
            let n = noise.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
                .applyingGaussianBlur(sigma: Double(scale) * 0.6).cropped(to: extent)
            // center on 0.5 gray and scale its amplitude: overlay of mid gray changes nothing
            return n.applyingFilter("CIColorMatrix", parameters: [
                "inputRVector": CIVector(x: amount, y: 0, z: 0, w: 0), "inputGVector": CIVector(x: 0, y: amount, z: 0, w: 0),
                "inputBVector": CIVector(x: 0, y: 0, z: amount, w: 0), "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
                "inputBiasVector": CIVector(x: 0.5 - amount / 2, y: 0.5 - amount / 2, z: 0.5 - amount / 2, w: 0)])
        }
        var img = base.applyingGaussianBlur(sigma: 1.2).cropped(to: extent)       // lens softness
        for (s, a) in [(CGFloat(160), CGFloat(0.35)), (40, 0.3), (10, 0.28), (3, 0.22)] {
            img = octave(s, a).applyingFilter("CIOverlayBlendMode", parameters: [kCIInputBackgroundImageKey: img]).cropped(to: extent)
        }
        let grain = noise.cropped(to: extent).applyingFilter("CIColorMatrix", parameters: [
            "inputRVector": CIVector(x: 0.1, y: 0, z: 0, w: 0), "inputGVector": CIVector(x: 0, y: 0.1, z: 0, w: 0),
            "inputBVector": CIVector(x: 0, y: 0, z: 0.1, w: 0), "inputAVector": CIVector(x: 0, y: 0, z: 0, w: 1),
            "inputBiasVector": CIVector(x: 0.45, y: 0.45, z: 0.45, w: 0)])
        img = grain.applyingFilter("CIOverlayBlendMode", parameters: [kCIInputBackgroundImageKey: img]).cropped(to: extent)
        guard let out = ctx.createCGImage(img, from: extent) else { return scene }
        return UIImage(cgImage: out)
    }

    /// The markup screen's save (`MarkupView.save`): 4 pt red lines and a 34 pt yellow arrow stamp, scaled from an
    /// iPhone-width (390 pt) view to the stored photo.
    static func pdfSizeMarkup(_ image: UIImage, _ i: Int) -> UIImage {
        let s = image.size
        let scale = s.width / 390
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = 1
        return UIGraphicsImageRenderer(size: s, format: fmt).image { rc in
            image.draw(at: .zero)
            let cg = rc.cgContext
            cg.setStrokeColor(UIColor(hex: 0xE5483B).cgColor)
            cg.setLineWidth(4 * scale)
            cg.setLineCap(.round)
            cg.setLineJoin(.round)
            // a hand-drawn circle and an underline
            let c = CGPoint(x: s.width * 0.55, y: s.height * 0.45), rad = s.width * 0.14
            for k in 0...40 {
                let a = CGFloat(k) / 40 * .pi * 2.1
                let p = CGPoint(x: c.x + cos(a) * rad * (1 + 0.05 * sin(a * 3)), y: c.y + sin(a) * rad * 0.8)
                if k == 0 { cg.move(to: p) } else { cg.addLine(to: p) }
            }
            cg.strokePath()
            cg.move(to: CGPoint(x: s.width * 0.1, y: s.height * 0.85))
            cg.addLine(to: CGPoint(x: s.width * 0.45, y: s.height * 0.83))
            cg.strokePath()
            let font = UIFont.systemFont(ofSize: 34 * scale, weight: .bold)
            let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: UIColor(hex: 0xF0C020)]
            let stamp = ["↓", "→", "★"][i % 3] as NSString
            let sz = stamp.size(withAttributes: attrs)
            stamp.draw(at: CGPoint(x: s.width * 0.3 - sz.width / 2, y: s.height * 0.2 - sz.height / 2), withAttributes: attrs)
        }
    }
}

/// Deterministic photos per index (splitmix64).
struct SeededRandom {
    var state: UInt64
    init(seed: UInt64) { state = seed }
    mutating func next() -> Double {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        z ^= z >> 31
        return Double(z >> 11) / Double(1 << 53)
    }
}
#endif
