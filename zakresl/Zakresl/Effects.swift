import SwiftUI

enum Palette {
    static let glow: [Color] = [
        Color(red: 0.29, green: 0.56, blue: 1.00),
        Color(red: 0.55, green: 0.42, blue: 1.00),
        Color(red: 0.96, green: 0.42, blue: 0.74),
        Color(red: 1.00, green: 0.60, blue: 0.38),
        Color(red: 0.96, green: 0.42, blue: 0.74),
        Color(red: 0.55, green: 0.42, blue: 1.00),
        Color(red: 0.29, green: 0.56, blue: 1.00),
    ]
    static func angular(_ angle: Angle = .zero) -> AngularGradient {
        AngularGradient(colors: glow, center: .center, angle: angle)
    }
}

/// Runs once when the overlay appears, starting where the Action button is.
struct RippleEffect: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var started = false
    private let duration = 1.3

    func body(content: Content) -> some View {
        content
            .keyframeAnimator(initialValue: 0.0, trigger: started) { view, time in
                view.visualEffect { view, geometry in
                    view.layerEffect(
                        ShaderLibrary.ripple(.float2(0, geometry.size.height * 0.24), .float(time),
                                             .float(1000), .float(95), .float(16)),
                        maxSampleOffset: CGSize(width: 16, height: 16),
                        isEnabled: time > 0 && time < duration)
                }
            } keyframes: { _ in
                LinearKeyframe(duration, duration: duration)
            }
            .onAppear { if !reduceMotion { started = true } }
    }
}

/// Soft coloured light along the edge of the screen.
struct EdgeGlow: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var active: Bool
    @State private var lit = false

    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 60, paused: reduceMotion || !active)) { context in
            let t = context.date.timeIntervalSinceReferenceDate
            let gradient = Palette.angular(.degrees((t * 45).truncatingRemainder(dividingBy: 360)))
            let shape = RoundedRectangle(cornerRadius: 56, style: .continuous)
            ZStack {
                shape.strokeBorder(gradient, lineWidth: 18).blur(radius: 26)
                shape.strokeBorder(gradient, lineWidth: 7).blur(radius: 8)
                shape.strokeBorder(gradient, lineWidth: 2).blur(radius: 1)
            }
        }
        .opacity(lit && active ? 1 : 0)
        .animation(.easeOut(duration: 0.5), value: active)
        .allowsHitTesting(false)
        .onAppear { withAnimation(.easeOut(duration: 0.6)) { lit = true } }
    }
}

/// The line that follows the finger.
struct StrokeLine: View {
    var points: [CGPoint]

    var body: some View {
        let path = Self.smooth(points)
        let round = StrokeStyle(lineWidth: 7, lineCap: .round, lineJoin: .round)
        ZStack {
            Palette.angular().mask(path.stroke(style: StrokeStyle(lineWidth: 20, lineCap: .round, lineJoin: .round)).blur(radius: 9))
            path.stroke(.white, style: round)
        }
        .allowsHitTesting(false)
    }

    static func smooth(_ points: [CGPoint]) -> Path {
        Path { path in
            guard let first = points.first, let last = points.last else { return }
            path.move(to: first)
            for (a, b) in zip(points, points.dropFirst()) {
                path.addQuadCurve(to: CGPoint(x: (a.x + b.x) / 2, y: (a.y + b.y) / 2), control: a)
            }
            path.addLine(to: last)
        }
    }
}

/// Darkens everything but the selection.
struct Dimmer: Shape {
    var hole: CGRect
    var animatableData: CGRect.AnimatableData {
        get { hole.animatableData }
        set { hole.animatableData = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path(rect)
        path.addPath(Path(roundedRect: hole, cornerRadius: min(18, hole.width / 2, hole.height / 2), style: .continuous))
        return path
    }
}

/// The four rounded corners you can pull.
struct Brackets: Shape {
    func path(in r: CGRect) -> Path {
        let radius = min(18, r.width / 2, r.height / 2)
        let arm = min(12, r.width / 2 - radius, r.height / 2 - radius)
        return Path { p in
            for (x, y, sx, sy) in [(r.minX, r.minY, 1.0, 1.0), (r.maxX, r.minY, -1.0, 1.0),
                                   (r.maxX, r.maxY, -1.0, -1.0), (r.minX, r.maxY, 1.0, -1.0)] {
                p.move(to: CGPoint(x: x, y: y + sy * (radius + arm)))
                p.addLine(to: CGPoint(x: x, y: y + sy * radius))
                p.addQuadCurve(to: CGPoint(x: x + sx * radius, y: y), control: CGPoint(x: x, y: y))
                p.addLine(to: CGPoint(x: x + sx * (radius + arm), y: y))
            }
        }
    }
}

extension View {
    /// The system's own floating material: Liquid Glass where there is one, a soft blur before that.
    @ViewBuilder func floating(in shape: some Shape) -> some View {
        if #available(iOS 26, *) {
            glassEffect(.regular.interactive(), in: shape)
        } else {
            background(.regularMaterial, in: shape)
                .shadow(color: .black.opacity(0.18), radius: 18, y: 6)
        }
    }
}
