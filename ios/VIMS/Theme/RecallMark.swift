import SwiftUI
import UIKit

/// Client Dec 2 (data v1.29 `warnOptions`, panel brands with a permanent recall): a small electrical-hazard warning mark — a
/// white triangle with a red outline and a red lightning bolt — drawn in code (no image asset). The same geometry is used by
/// the option button (`RecallMarkView`) and the report PDF (`RecallMark.draw`), so both read alike and the PDF stays vector.
enum RecallMark {
    /// Hazard red: 5.9:1 on white (icons need 3:1), and the white triangle keeps it readable on a selected (blue) chip.
    static let red = UIColor(red: 0xC6 / 255, green: 0x1F / 255, blue: 0x1F / 255, alpha: 1)
    /// Width : height of the mark.
    static let aspect: CGFloat = 1.12
    static let accessibilityLabel = "Recall warning"

    /// Outline stroke for a mark `height` tall.
    static func lineWidth(_ height: CGFloat) -> CGFloat { max(0.9, height * 0.1) }

    /// The rounded triangle, inset so its stroke stays inside `rect`.
    static func trianglePath(in rect: CGRect) -> CGPath {
        let lw = lineWidth(rect.height)
        let r = rect.insetBy(dx: lw / 2, dy: lw / 2)
        let top = CGPoint(x: r.midX, y: r.minY)
        let bl = CGPoint(x: r.minX, y: r.maxY)
        let br = CGPoint(x: r.maxX, y: r.maxY)
        let radius = r.height * 0.13
        let p = CGMutablePath()
        p.move(to: CGPoint(x: r.midX, y: r.maxY))
        p.addArc(tangent1End: br, tangent2End: top, radius: radius)
        p.addArc(tangent1End: top, tangent2End: bl, radius: radius)
        p.addArc(tangent1End: bl, tangent2End: br, radius: radius)
        p.closeSubpath()
        return p
    }

    /// The lightning bolt inside the triangle (unit points over `rect`).
    static func boltPath(in rect: CGRect) -> CGPath {
        let pts: [(CGFloat, CGFloat)] = [(0.525, 0.37), (0.612, 0.37), (0.527, 0.58), (0.625, 0.58),
                                         (0.42, 0.875), (0.472, 0.655), (0.37, 0.655)]
        let p = CGMutablePath()
        for (i, u) in pts.enumerated() {
            let pt = CGPoint(x: rect.minX + u.0 * rect.width, y: rect.minY + u.1 * rect.height)
            if i == 0 { p.move(to: pt) } else { p.addLine(to: pt) }
        }
        p.closeSubpath()
        return p
    }

    /// Draws the mark into the current UIKit / PDF context (vector paths, no bitmap).
    static func draw(in rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext() else { return }
        ctx.saveGState()
        let tri = trianglePath(in: rect)
        ctx.addPath(tri)
        ctx.setFillColor(UIColor.white.cgColor)
        ctx.fillPath()
        ctx.addPath(tri)
        ctx.setStrokeColor(red.cgColor)
        ctx.setLineWidth(lineWidth(rect.height))
        ctx.setLineJoin(.round)
        ctx.strokePath()
        ctx.addPath(boltPath(in: rect))
        ctx.setFillColor(red.cgColor)
        ctx.fillPath()
        ctx.restoreGState()
    }
}

/// The recall warning mark as a SwiftUI view (inside a `warnOptions` option button). VoiceOver reads "Recall warning".
struct RecallMarkView: View {
    var height: CGFloat = 15

    var body: some View {
        Canvas { ctx, size in
            let rect = CGRect(origin: .zero, size: size)
            let tri = Path(RecallMark.trianglePath(in: rect))
            ctx.fill(tri, with: .color(.white))
            ctx.stroke(tri, with: .color(Color(RecallMark.red)),
                       style: StrokeStyle(lineWidth: RecallMark.lineWidth(size.height), lineJoin: .round))
            ctx.fill(Path(RecallMark.boltPath(in: rect)), with: .color(Color(RecallMark.red)))
        }
        .frame(width: height * RecallMark.aspect, height: height)
        .accessibilityElement()
        .accessibilityLabel(RecallMark.accessibilityLabel)
    }
}
