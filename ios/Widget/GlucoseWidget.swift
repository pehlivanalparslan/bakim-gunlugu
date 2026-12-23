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

    /// Seçim ekranındaki örnek; kaynağa bağlanmaz.
    func getSnapshot(in context: Context, completion: @escaping (GlanceEntry) -> Void) { completion(Self.sample) }

    func getTimeline(in context: Context, completion: @escaping (Timeline<GlanceEntry>) -> Void) {
        // WidgetKit tamamlayıcıyı herhangi bir iş parçacığından bir kez çağırmaya izin verir.
        struct Completion: @unchecked Sendable { let call: (Timeline<GlanceEntry>) -> Void }
        let done = Completion(call: completion)
        Task {
            let plan = await GlancePlan.make(saved: CredentialStore.load(), update: { CredentialStore.update($0, $1) })
            done.call(Timeline(entries: plan.entries.map { GlanceEntry(date: $0.date, glance: $0.glance) },
                               policy: plan.refresh.map { .after($0) } ?? .never))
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
            case .accessoryInline: InlineGlance(glance: glance)
            default:
                ZStack {
                    AccessoryWidgetBackground().clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    RectangularGlance(glance: glance).padding(.horizontal, 10)
                }
            }
        }
        // iPhone ayarlarında kilitliyken bileşen verisi kapatıldıysa değer gizlenir.
        .privacySensitive()
        .containerBackground(.clear, for: .widget)
    }
}

@main
struct GlucoseWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "org.bakimgunlugu.glucose", provider: GlanceProvider()) { GlanceView(glance: $0.glance) }
            .configurationDisplayName("Canlı şeker")
            .description("Son sensör değeri ve ölçüm saati. iOS yenilemeyi geciktirebilir; alarm vermez.")
            .supportedFamilies([.accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}
