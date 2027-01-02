import ActivityKit
import BakimCore
import SwiftUI
import WidgetKit

struct GlucoseActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: GlucoseActivityAttributes.self) { context in
            // Süreç yaşarken dil ve görünüm uygulamadan değişmiş olabilir.
            let _ = AppLanguage.restore()
            let _ = AppDesign.restore()
            let _ = AppLimits.restore()
            ActivityGlance(state: context.state, stale: context.isStale, person: context.attributes.person, large: context.attributes.large == true, showsSmall: context.attributes.small == true)
                .activityBackgroundTint(Palette.sky)
                .activitySystemActionForegroundColor(Palette.onSky)
                .foregroundStyle(Palette.onSky)
        } dynamicIsland: { context in
            AppLanguage.restore()
            AppDesign.restore()
            AppLimits.restore()
            let glance = context.state.glance(stale: context.isStale)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.bottom) {
                    WideGlance(glance: glance, recent: context.state.recent, person: context.attributes.person, loop: context.state.loopLine).frame(height: 84)
                }
            } compactLeading: {
                CompactValue(glance: glance)
            } compactTrailing: {
                CompactClock(glance: glance)
            } minimal: {
                MinimalValue(glance: glance)
            }
        }
        .smallActivity()
    }
}

private extension WidgetConfiguration {
    /// Apple Watch'ta ve CarPlay'de Dynamic Island parçaları yerine kendi küçük düzenimiz görünür.
    func smallActivity() -> some WidgetConfiguration {
        if #available(iOS 18, *) { return supplementalActivityFamilies([.small]) }
        return self
    }
}

/// iOS'un istediği boya göre canlı etkinlik.
private struct ActivityGlance: View {
    let state: LiveState
    let stale: Bool
    let person: String?
    let large: Bool
    let showsSmall: Bool

    var body: some View {
        if #available(iOS 18, *) { Sized(lock: lock, small: small) } else { lock }
    }

    private var glance: Glance { state.glance(stale: stale) }
    private var small: some View { SmallActivity(glance: glance, person: person, hidden: !showsSmall) }

    @ViewBuilder
    private var lock: some View {
        Group {
            if large { LargeGlance(glance: glance, person: person, loop: state.loopLine) } else {
                WideGlance(glance: glance, recent: state.recent, person: person, loop: state.loopLine)
            }
        }
        .frame(height: 84)
        .padding(16)
    }
}

@available(iOS 18, *)
private struct Sized<Lock: View, Small: View>: View {
    let lock: Lock
    let small: Small
    @Environment(\.activityFamily) private var family

    var body: some View {
        if family == .small { small } else { lock }
    }
}
