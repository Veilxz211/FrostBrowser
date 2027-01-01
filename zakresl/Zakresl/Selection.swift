import CoreGraphics
import Foundation

struct Word: Equatable, Sendable {
    var text: String
    var line: Int
    var rect: CGRect
}

struct Selection: Equatable {
    enum Kind { case image, text }
    var kind: Kind
    var rect: CGRect
    var text: String
}

enum Corner: CaseIterable {
    case topLeft, topRight, bottomLeft, bottomRight

    func point(in r: CGRect) -> CGPoint {
        CGPoint(x: self == .topLeft || self == .bottomLeft ? r.minX : r.maxX,
                y: self == .topLeft || self == .topRight ? r.minY : r.maxY)
    }

    var opposite: Corner {
        switch self {
        case .topLeft: .bottomRight
        case .topRight: .bottomLeft
        case .bottomLeft: .topRight
        case .bottomRight: .topLeft
        }
    }
}

/// Turns what the finger drew into a selection. All rects are in screen points.
enum SelectionResolver {
    static let minSide: CGFloat = 44

    static func resolve(stroke: [CGPoint], words: [Word], object: (CGPoint) -> CGRect?, bounds: CGRect) -> Selection? {
        guard let first = stroke.first else { return nil }
        let box = boundingBox(stroke)

        if max(box.width, box.height) < 12 {
            return tap(at: first, words: words, object: object, bounds: bounds)
        }
        // A flat stroke is a highlighter: take the words it ran over.
        if box.height < 26 || box.height < box.width * 0.12 {
            let touched = words.filter { word in
                let target = word.rect.insetBy(dx: 0, dy: -4)
                return stroke.indices.contains { i in
                    target.contains(stroke[i]) || (i > 0 && crosses(target, stroke[i - 1], stroke[i]))
                }
            }
            if let selection = text(touched, bounds: bounds) { return selection }
        }
        let rect = grow(box, to: minSide, in: bounds)
        guard !rect.isEmpty else { return nil }
        let inside = wordsInside(rect, words)
        // A circle drawn around little but text means the text.
        let covered = inside.reduce(0) { $0 + $1.rect.width * $1.rect.height }
        if covered > rect.width * rect.height * 0.35, let selection = text(inside, bounds: bounds) { return selection }
        return Selection(kind: .image, rect: rect, text: join(inside))
    }

    static func resized(_ selection: Selection, to rect: CGRect, words: [Word], bounds: CGRect) -> Selection {
        let inside = wordsInside(rect, words)
        if selection.kind == .text, let snapped = text(inside, bounds: bounds) { return snapped }
        return Selection(kind: .image, rect: rect, text: join(inside))
    }

    static func drag(_ corner: Corner, of rect: CGRect, to point: CGPoint, bounds: CGRect) -> CGRect {
        let fixed = corner.opposite.point(in: rect)
        let left = corner == .topLeft || corner == .bottomLeft
        let top = corner == .topLeft || corner == .topRight
        let x = left ? max(bounds.minX, min(point.x, fixed.x - 28)) : min(bounds.maxX, max(point.x, fixed.x + 28))
        let y = top ? max(bounds.minY, min(point.y, fixed.y - 20)) : min(bounds.maxY, max(point.y, fixed.y + 20))
        return CGRect(x: min(x, fixed.x), y: min(y, fixed.y), width: abs(x - fixed.x), height: abs(y - fixed.y))
    }

    static func join(_ words: [Word]) -> String {
        Dictionary(grouping: words, by: \.line).sorted { $0.key < $1.key }
            .map { $0.value.sorted { $0.rect.minX < $1.rect.minX }.map(\.text).joined(separator: " ") }
            .joined(separator: "\n")
    }

    static func boundingBox(_ points: [CGPoint]) -> CGRect {
        guard let first = points.first else { return .null }
        return points.reduce(CGRect(origin: first, size: .zero)) { $0.union(CGRect(origin: $1, size: .zero)) }
    }

    private static func tap(at point: CGPoint, words: [Word], object: (CGPoint) -> CGRect?, bounds: CGRect) -> Selection? {
        guard bounds.contains(point) else { return nil }
        if let word = words.first(where: { $0.rect.insetBy(dx: -4, dy: -6).contains(point) }) {
            return text([word], bounds: bounds)
        }
        let rect = object(point).map { grow($0, to: minSide, in: bounds) }
            ?? CGRect(x: point.x - 90, y: point.y - 90, width: 180, height: 180).intersection(bounds)
        return Selection(kind: .image, rect: rect, text: join(wordsInside(rect, words)))
    }

    private static func text(_ words: [Word], bounds: CGRect) -> Selection? {
        guard let first = words.first else { return nil }
        let rect = words.dropFirst().reduce(first.rect) { $0.union($1.rect) }
        return Selection(kind: .text, rect: rect.insetBy(dx: -8, dy: -6).intersection(bounds), text: join(words))
    }

    private static func wordsInside(_ rect: CGRect, _ words: [Word]) -> [Word] {
        words.filter { rect.contains(CGPoint(x: $0.rect.midX, y: $0.rect.midY)) }
    }

    private static func grow(_ rect: CGRect, to side: CGFloat, in bounds: CGRect) -> CGRect {
        rect.insetBy(dx: min(0, (rect.width - side) / 2), dy: min(0, (rect.height - side) / 2)).intersection(bounds)
    }

    /// Fast strokes leave gaps between samples, so walk the line between two of them.
    private static func crosses(_ rect: CGRect, _ a: CGPoint, _ b: CGPoint) -> Bool {
        let steps = Int(max(abs(a.x - b.x), abs(a.y - b.y)) / 4)
        guard steps > 1 else { return false }
        return (1..<steps).contains { i in
            let t = CGFloat(i) / CGFloat(steps)
            return rect.contains(CGPoint(x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t))
        }
    }
}

/// Where the picture sits on the screen. A screenshot of this phone fills it exactly.
struct ImageLayout: Equatable {
    let rect: CGRect

    init(image: CGSize, container: CGSize) {
        guard image.width > 0, image.height > 0, container.width > 0, container.height > 0 else { rect = .zero; return }
        let same = abs(image.width / image.height - container.width / container.height) < 0.01
        let scale = same ? max(container.width / image.width, container.height / image.height)
                         : min(container.width / image.width, container.height / image.height)
        let size = CGSize(width: image.width * scale, height: image.height * scale)
        rect = CGRect(x: (container.width - size.width) / 2, y: (container.height - size.height) / 2,
                      width: size.width, height: size.height)
    }

    /// From 0...1 picture coordinates to the screen.
    func toScreen(_ r: CGRect) -> CGRect {
        CGRect(x: rect.minX + r.minX * rect.width, y: rect.minY + r.minY * rect.height,
               width: r.width * rect.width, height: r.height * rect.height)
    }

    func toImage(_ r: CGRect) -> CGRect {
        guard rect.width > 0, rect.height > 0 else { return .zero }
        return CGRect(x: (r.minX - rect.minX) / rect.width, y: (r.minY - rect.minY) / rect.height,
                      width: r.width / rect.width, height: r.height / rect.height)
    }
}
