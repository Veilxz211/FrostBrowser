import SwiftUI
import Translation
import WebKit

struct ResultsView: View {
    var session: Session
    @State private var page = WebPageModel()
    @State private var translating = false
    @State private var copied = false
    @Environment(\.openURL) private var openURL

    private var text: String { session.selection?.text ?? "" }

    private var isImage: Bool {
        if case .image = session.search { true } else { false }
    }

    var body: some View {
        VStack(spacing: 0) {
            actions
            ZStack(alignment: .top) {
                WebView(model: page)
                    .opacity(page.failed ? 0 : 1)
                    .ignoresSafeArea(edges: .bottom)
                if page.failed {
                    ContentUnavailableView {
                        Label("Nie udało się połączyć", systemImage: "wifi.slash")
                    } description: {
                        Text("Sprawdź internet i spróbuj jeszcze raz.")
                    } actions: {
                        Button("Spróbuj ponownie") { page.load(session.search?.request) }.buttonStyle(.bordered)
                    }
                }
                if page.loading {
                    GeometryReader { geometry in
                        Capsule()
                            .fill(LinearGradient(colors: Palette.glow, startPoint: .leading, endPoint: .trailing))
                            .frame(width: geometry.size.width * max(0.08, page.progress), height: 3)
                            .animation(.easeOut(duration: 0.3), value: page.progress)
                    }
                    .frame(height: 3)
                    .transition(.opacity)
                }
            }
        }
        .padding(.top, 22)
        .onChange(of: session.search, initial: true) { _, search in
            copied = false
            if let search { page.load(search.request) }
        }
        .translationPresentation(isPresented: $translating, text: text)
    }

    private var actions: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if page.canGoBack {
                    chip("Wstecz", "chevron.left") { page.view.goBack() }
                }
                if !text.isEmpty {
                    if isImage {
                        chip("Szukaj tekstu", "text.magnifyingglass") { session.run(.text) }
                    } else {
                        chip("Szukaj obrazem", "photo") { session.run(.image) }
                    }
                    chip(copied ? "Skopiowano" : "Kopiuj tekst", copied ? "checkmark" : "doc.on.doc") {
                        UIPasteboard.general.string = text
                        withAnimation { copied = true }
                    }
                    chip("Tłumacz", "translate") { translating = true }
                }
                if let image = session.cropped {
                    ShareLink(item: Image(uiImage: image), preview: SharePreview("Wycinek", image: Image(uiImage: image))) {
                        ChipLabel(title: "Udostępnij", icon: "square.and.arrow.up")
                    }
                    .buttonStyle(.plain)
                }
                if let url = page.url {
                    chip("Przeglądarka", "safari") {
                        AppModel.shared.keepsSession = true
                        openURL(url)
                    }
                }
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 12)
        }
    }

    private func chip(_ title: String, _ icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { ChipLabel(title: title, icon: icon) }.buttonStyle(.plain)
    }
}

private struct ChipLabel: View {
    var title: String
    var icon: String

    var body: some View {
        HStack(spacing: 7) {
            Image(systemName: icon).font(.system(size: 14, weight: .medium))
            Text(title).font(.system(size: 15, weight: .medium))
        }
        .padding(.horizontal, 15)
        .frame(height: 40)
        .background(Color(.secondarySystemFill), in: Capsule())
        .contentShape(Capsule())
    }
}

@MainActor @Observable
final class WebPageModel: NSObject, WKNavigationDelegate, WKUIDelegate {
    private(set) var progress = 0.0
    private(set) var loading = false
    private(set) var failed = false
    private(set) var canGoBack = false
    private(set) var url: URL?

    @ObservationIgnored let view: WKWebView
    @ObservationIgnored private var observers: [NSKeyValueObservation] = []

    override init() {
        let configuration = WKWebViewConfiguration()
        // Without this Google takes the app for an unknown browser and sends a stripped page.
        configuration.applicationNameForUserAgent = "Version/18.5 Mobile/15E148 Safari/604.1"
        view = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        view.navigationDelegate = self
        view.uiDelegate = self
        view.allowsBackForwardNavigationGestures = true
        view.isOpaque = false
        view.backgroundColor = .clear
        observers = [
            view.observe(\.estimatedProgress) { [weak self] view, _ in
                MainActor.assumeIsolated { self?.progress = view.estimatedProgress }
            },
            view.observe(\.canGoBack) { [weak self] view, _ in
                MainActor.assumeIsolated { self?.canGoBack = view.canGoBack }
            },
            view.observe(\.url) { [weak self] view, _ in
                MainActor.assumeIsolated { self?.url = view.url }
            },
        ]
    }

    func load(_ request: URLRequest?) {
        guard let request else { return }
        failed = false
        loading = true
        view.load(request)
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        loading = true
        failed = false
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { loading = false }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { ended(error) }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { ended(error) }

    private func ended(_ error: Error) {
        let error = error as NSError
        // Cancelled by a newer search, or handed over to another app.
        if error.domain == NSURLErrorDomain, error.code == NSURLErrorCancelled { return }
        loading = false
        if error.domain == "WebKitErrorDomain", error.code == 102 { return }
        failed = true
    }

    /// Links that ask for a new window open here.
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        webView.load(action.request)
        return nil
    }
}

private struct WebView: UIViewRepresentable {
    var model: WebPageModel
    func makeUIView(context: Context) -> WKWebView { model.view }
    func updateUIView(_ view: WKWebView, context: Context) {}
}
