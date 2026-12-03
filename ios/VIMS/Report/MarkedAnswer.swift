import UIKit

/// A report answer with the recall warning mark after its warned options (data v1.29 `warnOptions`, client Dec 2:
/// "Zinsco/GTE ⚠"). Laid out with TextKit so the text wraps exactly like the other answers, and each mark is drawn as vector
/// paths (`RecallMark.draw`) in the space reserved right after its option. The reserved space holds a clear "▲" (kept
/// with the option by a narrow no-break space), so the mark never starts a line on its own and the PDF's text layer reads
/// "Zinsco/GTE ▲".
struct MarkedAnswer {
    private let storage: NSTextStorage
    private let layout: NSLayoutManager
    private let container: NSTextContainer
    /// Character index of each placeholder "▲".
    private let markIndexes: [Int]
    private let markSize: CGSize
    let height: CGFloat

    static let placeholder = "\u{25B2}"

    /// `marks`: UTF-16 offsets in `value` right after each warned option (`ReportRow.marks`).
    init(_ value: String, marks: [Int], font: UIFont, color: UIColor, width: CGFloat, lineSpacing: CGFloat = 1.5) {
        let p = NSMutableParagraphStyle()
        p.lineSpacing = lineSpacing
        p.lineBreakMode = .byWordWrapping
        let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color, .paragraphStyle: p]
        let markH = (font.capHeight + 2.6).rounded(.up)
        markSize = CGSize(width: markH * RecallMark.aspect, height: markH)
        let triW = NSAttributedString(string: Self.placeholder, attributes: [.font: font]).size().width
        var clear = attrs
        clear[.foregroundColor] = UIColor.clear
        clear[.kern] = max(0, markSize.width + 0.6 - triW)

        let s = NSMutableAttributedString(string: value, attributes: attrs)
        let offsets = marks.filter { $0 >= 0 && $0 <= s.length }.sorted()
        for off in offsets.reversed() {
            let ins = NSMutableAttributedString(string: "\u{202F}", attributes: attrs)
            ins.append(NSAttributedString(string: Self.placeholder, attributes: clear))
            s.insert(ins, at: off)
        }
        // Each insertion adds 2 UTF-16 units (U+202F, U+25B2) before the later ones.
        markIndexes = offsets.enumerated().map { i, off in off + 2 * i + 1 }

        storage = NSTextStorage(attributedString: s)
        layout = NSLayoutManager()
        container = NSTextContainer(size: CGSize(width: width, height: .greatestFiniteMagnitude))
        container.lineFragmentPadding = 0
        layout.addTextContainer(container)
        storage.addLayoutManager(layout)
        layout.ensureLayout(for: container)
        height = ceil(layout.usedRect(for: container).height)
    }

    /// Draws the answer with its top-left at `origin`, then a mark in each reserved space, sitting on the line's baseline.
    func draw(at origin: CGPoint) {
        let glyphs = layout.glyphRange(for: container)
        layout.drawBackground(forGlyphRange: glyphs, at: origin)
        layout.drawGlyphs(forGlyphRange: glyphs, at: origin)
        for i in markIndexes {
            let g = layout.glyphIndexForCharacter(at: i)
            let frag = layout.lineFragmentRect(forGlyphAt: g, effectiveRange: nil)
            let loc = layout.location(forGlyphAt: g)
            let baseline = origin.y + frag.minY + loc.y
            RecallMark.draw(in: CGRect(x: origin.x + frag.minX + loc.x, y: baseline - markSize.height + 1,
                                       width: markSize.width, height: markSize.height))
        }
    }
}
