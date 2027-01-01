import SwiftUI

/// A made-up screen to practise on.
@MainActor
enum DemoImage {
    static func make() -> UIImage {
        let screen = UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.screen }.first ?? UIScreen.main
        let renderer = ImageRenderer(content: DemoPage().frame(width: screen.bounds.width, height: screen.bounds.height)
            .environment(\.colorScheme, .light))
        renderer.scale = screen.scale
        return renderer.uiImage ?? UIImage()
    }
}

private struct DemoPage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text("Podróże").font(.system(size: 34, weight: .bold))
            ZStack {
                LinearGradient(colors: [Color(red: 0.55, green: 0.78, blue: 0.98), Color(red: 0.99, green: 0.87, blue: 0.80)],
                               startPoint: .top, endPoint: .bottom)
                HStack(alignment: .bottom, spacing: 26) {
                    Text(verbatim: "🗼").font(.system(size: 170))
                    Text(verbatim: "🌸").font(.system(size: 76))
                }
            }
            .frame(height: 270)
            .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
            Text("Tokyo Tower").font(.system(size: 26, weight: .semibold))
            Text("Wieża w Tokio ma 333 metry wysokości i od 1958 roku góruje nad dzielnicą Minato. Najlepiej oglądać ją wiosną, gdy kwitną wiśnie.")
                .font(.system(size: 19)).lineSpacing(5)
            Spacer()
        }
        .padding(.horizontal, 24)
        .padding(.top, 90)
        .foregroundStyle(.black)
        .background(.white)
    }
}
