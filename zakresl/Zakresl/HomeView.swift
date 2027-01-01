import PhotosUI
import SwiftUI

struct HomeView: View {
    @State private var photo: PhotosPickerItem?
    @State private var trigger = Trigger.action
    @Environment(\.openURL) private var openURL

    enum Trigger: String, CaseIterable, Identifiable {
        case action = "Przycisk", back = "Plecy", control = "Centrum"
        var id: Self { self }

        var steps: [String] {
            switch self {
            case .action: ["Otwórz Ustawienia → Przycisk czynności.",
                           "Przesuń do „Skrót” i wybierz swój skrót.",
                           "Gotowe. Przytrzymaj przycisk czynności w dowolnej aplikacji."]
            case .back: ["Otwórz Ustawienia → Dostępność → Dotyk → Stuknięcie w tył.",
                         "Wybierz „Stuknij dwukrotnie”, a potem swój skrót.",
                         "Gotowe. Stuknij dwa razy w plecy iPhone’a."]
            case .control: ["Otwórz Centrum sterowania i stuknij plus w rogu.",
                            "Dodaj narzędzie „Skrót” i wybierz swój skrót.",
                            "Gotowe. Uruchamiaj go jednym stuknięciem."]
            }
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 36) {
                VStack(alignment: .leading, spacing: 10) {
                    Loop()
                        .stroke(Palette.angular(.degrees(200)), style: StrokeStyle(lineWidth: 9, lineCap: .round))
                        .frame(width: 66, height: 62)
                        .padding(.bottom, 10)
                        .accessibilityHidden(true)
                    Text("Zakreśl").font(.system(size: 40, weight: .bold))
                    Text("Zaznacz cokolwiek na ekranie i od razu to znajdź.")
                        .font(.title3).foregroundStyle(.secondary)
                }

                HStack(spacing: 12) {
                    Button { AppModel.shared.present(DemoImage.make()) } label: {
                        Text("Wypróbuj").bold().frame(maxWidth: .infinity).frame(height: 54)
                            .foregroundStyle(Color(.systemBackground))
                            .background(Color(.label), in: Capsule())
                    }
                    .accessibilityIdentifier("try")
                    PhotosPicker(selection: $photo, matching: .images) {
                        Text("Ze zdjęcia").fontWeight(.semibold).frame(maxWidth: .infinity).frame(height: 54)
                            .background(Color(.secondarySystemFill), in: Capsule())
                    }
                }
                .buttonStyle(.plain)

                VStack(alignment: .leading, spacing: 18) {
                    Text("1. Zrób skrót").font(.title2.bold())
                    Step(number: 1, text: "W aplikacji Skróty utwórz nowy skrót.")
                    Step(number: 2, text: "Dodaj czynność „Zrób zrzut ekranu”.")
                    Step(number: 3, text: "Pod nią dodaj „Zakreśl na ekranie”. Zrzut podłączy się sam.")
                    Button {
                        if let url = URL(string: "shortcuts://create-shortcut") { openURL(url) }
                    } label: {
                        Label("Otwórz Skróty", systemImage: "arrow.up.right").fontWeight(.semibold)
                    }
                    .padding(.top, 2)
                }

                VStack(alignment: .leading, spacing: 18) {
                    Text("2. Wybierz, jak go wywołać").font(.title2.bold())
                    Picker("Sposób", selection: $trigger) {
                        ForEach(Trigger.allCases) { Text($0.rawValue).tag($0) }
                    }
                    .pickerStyle(.segmented)
                    ForEach(Array(trigger.steps.enumerated()), id: \.offset) { index, text in
                        Step(number: index + 1, text: text)
                    }
                }

                Text("Aby wrócić do poprzedniej aplikacji, przesuń palcem w bok po dolnej krawędzi ekranu. Tekst jest rozpoznawany na iPhonie. Do Google trafia tylko to, co zaznaczysz lub wpiszesz.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 26)
            .padding(.vertical, 36)
        }
        .onChange(of: photo) { _, item in
            guard let item else { return }
            photo = nil
            Task {
                if let data = try? await item.loadTransferable(type: Data.self), let image = UIImage(data: data) {
                    AppModel.shared.present(image)
                }
            }
        }
    }
}

private struct Step: View {
    var number: Int
    var text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 14) {
            Text("\(number)").font(.body.monospacedDigit().weight(.semibold)).foregroundStyle(.secondary).frame(width: 14)
            Text(text).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

/// A circle drawn by hand, its ends passing each other. Same shape as the icon.
struct Loop: Shape {
    func path(in r: CGRect) -> Path {
        func p(_ x: CGFloat, _ y: CGFloat) -> CGPoint { CGPoint(x: r.minX + x * r.width, y: r.minY + y * r.height) }
        return Path { path in
            path.move(to: p(0.70, 0.02))
            path.addCurve(to: p(0.02, 0.50), control1: p(0.34, -0.06), control2: p(0.02, 0.16))
            path.addCurve(to: p(0.50, 0.97), control1: p(0.02, 0.80), control2: p(0.22, 0.97))
            path.addCurve(to: p(0.95, 0.52), control1: p(0.77, 0.97), control2: p(0.95, 0.78))
            path.addCurve(to: p(0.52, 0.25), control1: p(0.95, 0.34), control2: p(0.76, 0.20))
        }
    }
}
