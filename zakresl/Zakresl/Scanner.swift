import UIKit
import Vision

/// What is on the screenshot, found on the phone itself. Rects are 0...1 from the top left.
struct Scan: Sendable {
    var words: [Word] = []
    var objects: ObjectMap?
}

struct ObjectMap: Sendable {
    let width: Int
    let height: Int
    let labels: [UInt8]
    let boxes: [UInt8: CGRect]

    func box(at p: CGPoint) -> CGRect? {
        let x = Int(p.x * CGFloat(width)), y = Int(p.y * CGFloat(height))
        guard (0..<width).contains(x), (0..<height).contains(y) else { return nil }
        return boxes[labels[y * width + x]]
    }
}

enum Scanner {
    static func scan(_ image: CGImage) async -> Scan {
        async let words = Task.detached(priority: .userInitiated) { readWords(image) }.value
        async let objects = Task.detached(priority: .userInitiated) { findObjects(image) }.value
        return await Scan(words: words, objects: objects)
    }

    private static func readWords(_ image: CGImage) -> [Word] {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = true
        request.automaticallyDetectsLanguage = true
        let supported = (try? request.supportedRecognitionLanguages()) ?? []
        let wanted = (Locale.preferredLanguages + ["pl", "en"]).compactMap { language in
            supported.first { $0.prefix(2) == language.prefix(2) }
        }
        if !wanted.isEmpty {
            request.recognitionLanguages = wanted.reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
        }
        try? VNImageRequestHandler(cgImage: image).perform([request])

        var words: [Word] = []
        for (line, observation) in (request.results ?? []).enumerated() {
            guard let candidate = observation.topCandidates(1).first else { continue }
            let string = candidate.string
            for part in string.split(whereSeparator: \.isWhitespace) {
                guard let box = try? candidate.boundingBox(for: part.startIndex..<part.endIndex)?.boundingBox else { continue }
                words.append(Word(text: String(part), line: line, rect: flipped(box)))
            }
        }
        return words
    }

    private static func findObjects(_ image: CGImage) -> ObjectMap? {
        let request = VNGenerateForegroundInstanceMaskRequest()
        try? VNImageRequestHandler(cgImage: image).perform([request])
        guard let mask = request.results?.first?.instanceMask,
              CVPixelBufferGetPixelFormatType(mask) == kCVPixelFormatType_OneComponent8 else { return nil }

        CVPixelBufferLockBaseAddress(mask, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(mask, .readOnly) }
        guard let base = CVPixelBufferGetBaseAddress(mask)?.assumingMemoryBound(to: UInt8.self) else { return nil }
        let width = CVPixelBufferGetWidth(mask), height = CVPixelBufferGetHeight(mask)
        let stride = CVPixelBufferGetBytesPerRow(mask)

        var labels = [UInt8](repeating: 0, count: width * height)
        var edges: [UInt8: (x0: Int, y0: Int, x1: Int, y1: Int)] = [:]
        for y in 0..<height {
            for x in 0..<width {
                let label = base[y * stride + x]
                guard label != 0 else { continue }
                labels[y * width + x] = label
                let e = edges[label] ?? (x, y, x, y)
                edges[label] = (min(e.x0, x), min(e.y0, y), max(e.x1, x), max(e.y1, y))
            }
        }
        let w = CGFloat(width), h = CGFloat(height)
        return ObjectMap(width: width, height: height, labels: labels, boxes: edges.mapValues {
            CGRect(x: CGFloat($0.x0) / w, y: CGFloat($0.y0) / h,
                   width: CGFloat($0.x1 - $0.x0 + 1) / w, height: CGFloat($0.y1 - $0.y0 + 1) / h)
        })
    }

    /// Vision counts from the bottom left.
    private static func flipped(_ r: CGRect) -> CGRect {
        CGRect(x: r.minX, y: 1 - r.maxY, width: r.width, height: r.height)
    }
}
