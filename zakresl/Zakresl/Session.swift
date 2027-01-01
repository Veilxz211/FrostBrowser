import SwiftUI

/// One screenshot and what has been picked on it.
@MainActor @Observable
final class Session: Identifiable {
    let id = UUID()
    let image: UIImage
    var layout = ImageLayout(image: .zero, container: .zero)

    private(set) var stroke: [CGPoint] = []
    private(set) var selection: Selection?
    private(set) var search: Search?
    private(set) var resizing = false
    var showsResults = false

    @ObservationIgnored private var scan: Task<Scan, Never>
    @ObservationIgnored private var drag: DragMode?
    @ObservationIgnored private var gesture = 0

    private enum DragMode {
        case draw
        case resize(Corner, grip: CGSize)
    }

    init(image: UIImage) {
        let upright = image.upright()
        self.image = upright
        let cg = upright.cgImage
        scan = Task { if let cg { await Scanner.scan(cg) } else { Scan() } }
    }

    // MARK: Finger

    func dragChanged(start: CGPoint, location: CGPoint) {
        if drag == nil {
            gesture += 1
            if let selection, let corner = Corner.allCases.min(by: {
                distance($0.point(in: selection.rect), start) < distance($1.point(in: selection.rect), start)
            }), distance(corner.point(in: selection.rect), start) < 30 {
                let p = corner.point(in: selection.rect)
                drag = .resize(corner, grip: CGSize(width: p.x - start.x, height: p.y - start.y))
                resizing = true
            } else {
                drag = .draw
                stroke = [start]
            }
        }
        switch drag {
        case .draw:
            if let last = stroke.last, distance(last, location) > 1.5 { stroke.append(location) }
            if stroke.count > 4, selection != nil { withAnimation(.easeOut(duration: 0.15)) { selection = nil } }
        case let .resize(corner, grip):
            guard let rect = selection?.rect else { return }
            selection?.rect = SelectionResolver.drag(
                corner, of: rect,
                to: CGPoint(x: location.x + grip.width, y: location.y + grip.height), bounds: layout.rect)
        case nil: break
        }
    }

    func dragEnded() {
        guard let ended = drag else { return }
        drag = nil
        resizing = false
        let current = gesture
        Task {
            let found = await scan.value
            // A newer stroke began while the text was still being read.
            guard current == gesture else { return }
            let words = found.words.map { Word(text: $0.text, line: $0.line, rect: layout.toScreen($0.rect)) }
            let next: Selection?
            switch ended {
            case .draw:
                next = SelectionResolver.resolve(stroke: stroke, words: words, object: { point in
                    let p = self.layout.toImage(CGRect(origin: point, size: .zero)).origin
                    return found.objects?.box(at: p).map(self.layout.toScreen)
                }, bounds: layout.rect)
            case .resize:
                next = selection.map { SelectionResolver.resized($0, to: $0.rect, words: words, bounds: layout.rect) }
            }
            withAnimation(.spring(response: 0.36, dampingFraction: 0.78)) {
                selection = next
                stroke = []
            }
            guard let next else { return }
            UIImpactFeedbackGenerator(style: .soft).impactOccurred()
            run(next.kind)
        }
    }

    func clear() {
        gesture += 1
        withAnimation(.easeOut(duration: 0.2)) {
            selection = nil
            stroke = []
        }
        search = nil
    }

    // MARK: Searching

    func run(_ kind: Selection.Kind) {
        guard let selection else { return }
        switch kind {
        case .text where !selection.text.isEmpty:
            search = .text(selection.text)
        default:
            guard let crop = crop(selection.rect) else { return }
            search = .image(crop)
        }
        showsResults = search != nil
    }

    func run(query: String) {
        let query = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        search = .text(query)
        showsResults = true
    }

    var cropped: UIImage? { selection.flatMap { crop($0.rect) } }

    private func crop(_ rect: CGRect) -> UIImage? {
        guard let cg = image.cgImage else { return nil }
        let r = layout.toImage(rect)
        let w = CGFloat(cg.width), h = CGFloat(cg.height)
        let pixels = CGRect(x: r.minX * w, y: r.minY * h, width: r.width * w, height: r.height * h)
            .integral.intersection(CGRect(x: 0, y: 0, width: w, height: h))
        return cg.cropping(to: pixels).map { UIImage(cgImage: $0) }
    }

    private func distance(_ a: CGPoint, _ b: CGPoint) -> CGFloat { hypot(a.x - b.x, a.y - b.y) }
}

extension UIImage {
    /// Pixels the right way up, so crops and text boxes line up with what is shown.
    func upright() -> UIImage {
        if imageOrientation == .up, cgImage != nil { return self }
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        return UIGraphicsImageRenderer(size: size, format: format).image { _ in draw(at: .zero) }
    }
}
