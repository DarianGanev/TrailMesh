import SwiftUI

private struct ExploreGlass<S: Shape>: ViewModifier {
    @AppStorage(AtlasAppearance.preferenceKey) private var appearance = AtlasAppearance.system
    let shape: S

    @ViewBuilder
    func body(content: Content) -> some View {
        if appearance == .outdoor {
            content.background(.background, in: shape)
                .overlay { shape.stroke(.primary, lineWidth: 2).allowsHitTesting(false) }
        } else {
            #if compiler(>=6.2)
            if #available(iOS 26.0, *) {
                content.glassEffect(.regular.interactive(), in: shape)
            } else {
                content.background(.regularMaterial, in: shape)
            }
            #else
            content.background(.regularMaterial, in: shape)
            #endif
        }
    }
}

extension View {
    func exploreGlass<S: Shape>(in shape: S) -> some View {
        modifier(ExploreGlass(shape: shape))
    }
}
