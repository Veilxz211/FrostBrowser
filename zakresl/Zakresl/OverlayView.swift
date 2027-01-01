import SwiftUI

struct OverlayView: View {
    @Bindable var session: Session
    var onClose: () -> Void

    @State private var query = ""
    @State private var detent: PresentationDetent = Self.half
    @State private var appeared = false
    @FocusState private var typing: Bool

    static let halfHeight: CGFloat = 0.5
    static let half = PresentationDetent.fraction(halfHeight)

    var body: some View {
        ZStack {
            canvas.ignoresSafeArea()
            controls
        }
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        .onAppear { withAnimation(.easeOut(duration: 0.4)) { appeared = true } }
        .sheet(isPresented: $session.showsResults, onDismiss: { session.clear() }) {
            ResultsView(session: session)
                .presentationDetents([Self.half, .large], selection: $detent)
                .presentationDragIndicator(.visible)
                .presentationBackgroundInteraction(.enabled(upThrough: Self.half))
                .presentationContentInteraction(.scrolls)
                .presentationCornerRadius(34)
                .presentationBackground(Color(.systemBackground))
        }
        .onChange(of: session.showsResults) { _, shown in if shown { detent = Self.half } }
    }

    private var canvas: some View {
        GeometryReader { geometry in
            let layout = ImageLayout(image: session.image.size, container: geometry.size)
            ZStack {
                Color.black
                Image(uiImage: session.image)
                    .resizable()
                    .frame(width: layout.rect.width, height: layout.rect.height)
                    .modifier(RippleEffect())
                    .position(x: layout.rect.midX, y: layout.rect.midY)

                dim(in: geometry.size)

                if !session.stroke.isEmpty {
                    StrokeLine(points: session.stroke).transition(.opacity)
                }
                if let rect = session.selection?.rect {
                    Brackets()
                        .stroke(.white, style: StrokeStyle(lineWidth: session.resizing ? 6 : 5, lineCap: .round, lineJoin: .round))
                        .shadow(color: .black.opacity(0.35), radius: 5)
                        .frame(width: rect.width, height: rect.height)
                        .position(x: rect.midX, y: rect.midY)
                        .transition(.scale(scale: 1.12).combined(with: .opacity))
                        .allowsHitTesting(false)
                }
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        typing = false
                        session.dragChanged(start: value.startLocation, location: value.location)
                    }
                    .onEnded { _ in session.dragEnded() }
            )
            .accessibilityElement()
            .accessibilityLabel("Zrzut ekranu")
            .accessibilityHint("Zakreśl lub stuknij to, co chcesz znaleźć")
            .accessibilityIdentifier("canvas")
            .background {
                // Its mirror image below, so sliding up leaves no black strip around the results.
                Image(uiImage: session.image)
                    .resizable()
                    .frame(width: layout.rect.width, height: layout.rect.height)
                    .overlay(.black.opacity(0.5))
                    .scaleEffect(y: -1)
                    .offset(y: geometry.size.height)
                    .opacity(session.showsResults ? 1 : 0)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
            .offset(y: -lift(in: geometry.size))
            .animation(.spring(response: 0.45, dampingFraction: 0.9), value: lift(in: geometry.size))
            .overlay { EdgeGlow(active: !session.showsResults) }
            .onChange(of: layout, initial: true) { _, layout in session.layout = layout }
        }
        .background(.black)
    }

    private func dim(in size: CGSize) -> some View {
        let selected = session.selection != nil
        return Dimmer(hole: session.selection?.rect ?? .zero)
            .fill(.black.opacity(selected ? 0.5 : appeared ? 0.16 : 0), style: FillStyle(eoFill: true))
            .allowsHitTesting(false)
    }

    /// Slides the picture up when the results would cover what was picked.
    private func lift(in size: CGSize) -> CGFloat {
        guard session.showsResults, !session.resizing, let rect = session.selection?.rect else { return 0 }
        let visible = size.height * (1 - Self.halfHeight)
        return max(0, min(rect.maxY - visible + 36, rect.minY - 70))
    }

    private var controls: some View {
        VStack {
            HStack {
                Button(action: onClose) {
                    Image(systemName: "xmark")
                        .font(.system(size: 17, weight: .semibold))
                        .frame(width: 46, height: 46)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .floating(in: Circle())
                .accessibilityLabel("Zamknij")
                Spacer()
            }
            Spacer()
            HStack(spacing: 12) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                TextField("Zakreśl coś lub wpisz", text: $query)
                    .focused($typing)
                    .submitLabel(.search)
                    .onSubmit { session.run(query: query) }
                    .accessibilityIdentifier("query")
                if !query.isEmpty {
                    Button { query = "" } label: { Image(systemName: "xmark.circle.fill") }
                        .buttonStyle(.plain)
                        .foregroundStyle(.secondary)
                        .accessibilityLabel("Wyczyść")
                }
            }
            .font(.system(size: 18))
            .padding(.horizontal, 22)
            .frame(height: 60)
            .floating(in: Capsule())
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 10)
        // Out of the way while the finger draws, so nothing covers what is being circled.
        .opacity(appeared && session.stroke.count < 5 && !session.showsResults ? 1 : 0)
        .animation(.easeOut(duration: 0.2), value: session.stroke.count < 5)
        .animation(.easeOut(duration: 0.2), value: session.showsResults)
        .allowsHitTesting(!session.showsResults)
    }
}
