import AppIntents
import UIKit

/// The action used in Shortcuts, right after "Take Screenshot".
struct CircleIntent: AppIntent {
    static let title: LocalizedStringResource = "Zakreśl na ekranie"
    static let description = IntentDescription("Otwiera zrzut ekranu, na którym zakreślasz to, co chcesz znaleźć.")
    static let openAppWhenRun = true

    @Parameter(title: "Zrzut ekranu",
               supportedContentTypes: [.image],
               inputConnectionBehavior: .connectToPreviousIntentResult)
    var image: IntentFile

    static var parameterSummary: some ParameterSummary {
        Summary("Zakreśl na \(\.$image)")
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        guard let picture = UIImage(data: image.data) else { throw CircleError.notAnImage }
        AppModel.shared.present(picture)
        return .result()
    }
}

enum CircleError: Error, CustomLocalizedStringResourceConvertible {
    case notAnImage
    var localizedStringResource: LocalizedStringResource { "To nie jest obraz. Dodaj wcześniej czynność „Zrób zrzut ekranu”." }
}
