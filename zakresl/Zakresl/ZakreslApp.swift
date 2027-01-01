import SwiftUI

@main
struct ZakreslApp: App {
    @State private var model = AppModel.shared
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            ZStack {
                Color(.systemBackground).ignoresSafeArea()
                if let session = model.session {
                    OverlayView(session: session) { model.close() }
                        .id(session.id)
                        .transition(.opacity)
                } else if model.showsHome {
                    HomeView().transition(.opacity)
                }
            }
            .onChange(of: phase, initial: true) { _, phase in
                switch phase {
                case .active: model.becameActive()
                case .background: model.enteredBackground()
                default: break
                }
            }
        }
    }
}

@MainActor @Observable
final class AppModel {
    static let shared = AppModel()

    private(set) var session: Session?
    private(set) var showsHome = false
    /// Set when the user leaves on purpose (say, to Safari) and expects to come back to the results.
    @ObservationIgnored var keepsSession = false

    func present(_ image: UIImage) {
        session = Session(image: image)
    }

    func close() {
        withAnimation(.easeOut(duration: 0.25)) {
            session = nil
            showsHome = true
        }
    }

    func becameActive() {
        keepsSession = false
        guard session == nil, !showsHome else { return }
        // The shortcut hands over its screenshot a moment after the app opens;
        // waiting keeps the home screen from flashing by first.
        Task {
            try? await Task.sleep(for: .milliseconds(350))
            withAnimation(.easeOut(duration: 0.25)) { showsHome = true }
        }
    }

    /// Like an overlay, a session ends when you leave. It also keeps an old
    /// screenshot from showing up the next time the app opens.
    func enteredBackground() {
        guard !keepsSession else { return }
        session = nil
        showsHome = false
    }
}
