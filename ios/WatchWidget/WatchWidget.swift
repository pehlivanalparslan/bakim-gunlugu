import BakimCore
import SwiftUI
import WidgetKit

private struct GlanceEntry: TimelineEntry {
    let date: Date
    let glance: Glance
}

private struct GlanceProvider: TimelineProvider {
    private static var sample: GlanceEntry {
        GlanceEntry(date: .now, glance: .current(GlucoseReading(time: .now, mgdl: 112, trend: .flat)))
    }

    func placeholder(in context: Context) -> GlanceEntry { Self.sample }
    func getSnapshot(in context: Context, completion: @escaping (GlanceEntry) -> Void) { completion(Self.sample) }

    func getTimeline(in context: Context, completion: @escaping (Timeline<GlanceEntry>) -> Void) {
        AppLanguage.restore()
        // WidgetKit tamamlayıcıyı herhangi bir iş parçacığından bir kez çağırmaya izin verir.
        struct Completion: @unchecked Sendable { let call: (Timeline<GlanceEntry>) -> Void }
        let done = Completion(call: completion)
        Task {
            let plan = await GlancePlan.make(saved: CredentialStore.load(), update: { CredentialStore.update($0, $1) })
            done.call(Timeline(entries: plan.entries.map { GlanceEntry(date: $0.date, glance: $0.glance) }, policy: plan.refresh.map { .after($0) } ?? .never))
        }
    }
}

private struct GlanceView: View {
    let glance: Glance
    @Environment(\.widgetFamily) private var family

    var body: some View {
        Group {
            switch family {
            case .accessoryCircular:
                ZStack {
                    AccessoryWidgetBackground()
                    CircularGlance(glance: glance)
                }
            case .accessoryCorner: corner
            case .accessoryInline: InlineGlance(glance: glance)
            default: RectangularGlance(glance: glance)
            }
        }
        .privacySensitive()
        .containerBackground(.clear, for: .widget)
    }

    @ViewBuilder
    private var corner: some View {
        if case .current(let r) = glance {
            Text(short(r)).font(.system(size: 22, weight: .bold)).monospacedDigit().minimumScaleFactor(0.6)
                .widgetLabel { Text("\(r.trend?.arrow ?? "") \(clock(r))") }
                .accessibilityLabel(spoken(glance))
        } else {
            Text("—").font(.system(size: 22, weight: .bold)).widgetLabel { InlineGlance(glance: glance) }.accessibilityLabel(spoken(glance))
        }
    }
}

@main
struct WatchWidget: Widget {
    init() { AppLanguage.restore() }

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "org.bakimgunlugu.watch", provider: GlanceProvider()) { GlanceView(glance: $0.glance) }
            .configurationDisplayName(tr("Canlı şeker"))
            .description(tr("Son sensör değeri ve ölçüm saati. Apple Watch yenilemeyi geciktirebilir; alarm vermez."))
            .supportedFamilies([.accessoryCircular, .accessoryRectangular, .accessoryInline, .accessoryCorner])
    }
}
