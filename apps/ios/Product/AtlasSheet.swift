import SwiftUI

struct AtlasSheetHeight: PreferenceKey {
    static let defaultValue: CGFloat = 0

    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value += nextValue()
    }
}

extension View {
    func measureSheetSection() -> some View {
        background {
            GeometryReader { proxy in
                Color.clear.preference(key: AtlasSheetHeight.self, value: proxy.size.height)
            }
        }
    }
}

/// Content and actions follow the Atlas layout inside a native, swipeable sheet.
struct AtlasSheet<Content: View, Footer: View>: View {
    let title: String
    var back: (() -> Void)? = nil
    var canClose = true
    var grouped = false
    var largeTitle = false
    @ViewBuilder let content: () -> Content
    @ViewBuilder let footer: () -> Footer
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        if Footer.self == EmptyView.self {
            sheet(bottomInset: 0)
        } else {
            GeometryReader { proxy in
                sheet(bottomInset: proxy.safeAreaInsets.bottom)
            }
        }
    }

    private func sheet(bottomInset: CGFloat) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                if let back {
                    headerButton("Back", icon: "chevron.left", action: back)
                }
                Text(title)
                    .font(largeTitle ? .title.bold() : .title2.bold())
                    .tracking(-0.5)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier("atlas.sheet.title")
                    .frame(maxWidth: .infinity, alignment: .leading)
                headerButton("Close", icon: "xmark") { dismiss() }
                    .disabled(!canClose)
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)
            .measureSheetSection()
            ScrollView {
                VStack(alignment: .leading, spacing: 12, content: content)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .measureSheetSection()
            }
            .scrollDismissesKeyboard(.interactively)
            // Count the home indicator inset toward the margin, but never offset the keyboard.
            footer()
                .padding(.bottom, bottomInset > 50 ? 0 : -min(20, max(0, bottomInset - 12)))
                .measureSheetSection()
        }
        .foregroundStyle(AtlasStyle.ink)
        .background(grouped ? AtlasStyle.subtle : AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 30))
    }

    private func headerButton(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .labelStyle(.iconOnly)
                .font(.body.weight(.medium))
                .frame(width: 44, height: 44)
                .background(AtlasStyle.subtle, in: Circle())
        }
        .buttonStyle(.plain)
    }
}

extension AtlasSheet where Footer == EmptyView {
    init(_ title: String, back: (() -> Void)? = nil, grouped: Bool = false, largeTitle: Bool = false,
         @ViewBuilder content: @escaping () -> Content) {
        self.init(title: title, back: back, grouped: grouped, largeTitle: largeTitle || grouped,
                  content: content, footer: { EmptyView() })
    }
}

struct AtlasFooter<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(spacing: 0) {
            content().padding(.horizontal, 20).padding(.vertical, 8)
        }
    }
}

struct AtlasDivider: View {
    var body: some View {
        AtlasStyle.rule.frame(height: 1).accessibilityHidden(true)
    }
}

struct AtlasActionStyle: ButtonStyle {
    var expanded = true
    var destructive = false
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.bold())
            .multilineTextAlignment(.center)
            .padding(.horizontal, expanded ? 14 : 12)
            .padding(.vertical, 8)
            .frame(maxWidth: expanded ? .infinity : nil, minHeight: 52)
            .foregroundStyle(enabled ? (destructive ? .white : AtlasStyle.onAccent) : AtlasStyle.muted)
            .background(enabled ? (destructive ? Color(red: 0.64, green: 0.21, blue: 0.16) : AtlasStyle.accent) : AtlasStyle.subtle,
                        in: Capsule())
            .opacity(configuration.isPressed ? 0.82 : 1)
    }
}

struct AtlasRow: View {
    let title: String
    var subtitle: String?
    var icon: String?
    var detail: String?

    var body: some View {
        HStack(spacing: 12) {
            if let icon {
                Image(systemName: icon)
                    .foregroundStyle(AtlasStyle.accent)
                    .frame(width: 24)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.callout.weight(.medium))
                if let subtitle {
                    Text(subtitle).font(.subheadline).foregroundStyle(AtlasStyle.muted)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let detail {
                Text(detail).font(.subheadline).monospacedDigit().foregroundStyle(AtlasStyle.muted)
            }
        }
        .padding(.vertical, 7)
        .frame(minHeight: 58)
        .contentShape(Rectangle())
    }
}

private struct AtlasPresentation: ViewModifier {
    let fraction: CGFloat
    let fit: Bool
    let interactiveMap: Bool
    @State private var measuredHeight: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var typeSize

    func body(content: Content) -> some View {
        let initial: PresentationDetent = fit && measuredHeight > 0
            ? .height(min(measuredHeight, 660)) : .fraction(fraction)
        content
            .onPreferenceChange(AtlasSheetHeight.self) { height in
                if fit { measuredHeight = height.rounded(.up) }
            }
            .presentationDetents(typeSize.isAccessibilitySize ? [.large] : [initial, .large])
            .presentationBackgroundInteraction(interactiveMap ? .enabled(upThrough: initial) : .automatic)
            .presentationDragIndicator(.hidden)
            .presentationCornerRadius(30)
            .presentationBackground(AtlasStyle.surface)
    }
}

extension View {
    func atlasPresentation(_ fraction: CGFloat, fit: Bool = true, interactiveMap: Bool = false) -> some View {
        modifier(AtlasPresentation(fraction: fraction, fit: fit, interactiveMap: interactiveMap))
    }
}

struct CairnSecondaryAction: ButtonStyle {
    var danger = false

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.callout.weight(.semibold))
            .foregroundStyle(danger ? Color.red : AtlasStyle.accent)
            .padding(.horizontal, 20)
            .frame(minHeight: 52)
            .background(danger ? Color.red.opacity(0.09) : AtlasStyle.subtle, in: Capsule())
            .opacity(configuration.isPressed ? 0.75 : 1)
    }
}
