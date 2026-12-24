import ActivityKit
import BakimCore
import SwiftUI
import WidgetKit

struct GlucoseActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: GlucoseActivityAttributes.self) { context in
            // Süreç yaşarken dil uygulamadan değişmiş olabilir.
            let _ = AppLanguage.restore()
            WideGlance(glance: context.state.glance(stale: context.isStale), recent: context.state.recent, person: context.attributes.person)
                .frame(height: 84)
                .padding(16)
                .activityBackgroundTint(Palette.surface.opacity(0.9))
                .activitySystemActionForegroundColor(Palette.text)
                .foregroundStyle(Palette.text)
        } dynamicIsland: { context in
            AppLanguage.restore()
            let glance = context.state.glance(stale: context.isStale)
            return DynamicIsland {
                DynamicIslandExpandedRegion(.bottom) {
                    WideGlance(glance: glance, recent: context.state.recent, person: context.attributes.person).frame(height: 84)
                }
            } compactLeading: {
                CompactValue(glance: glance)
            } compactTrailing: {
                CompactClock(glance: glance)
            } minimal: {
                MinimalValue(glance: glance)
            }
        }
    }
}
