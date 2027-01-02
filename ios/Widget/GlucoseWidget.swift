import BakimCore
import SwiftUI
import WidgetKit

private struct GlanceEntry: TimelineEntry {
    let date: Date
    let glance: Glance
    var recent: [GlucoseReading] = []
}

private struct GlanceProvider: TimelineProvider {
    private static var sample: GlanceEntry {
        let recent = (0...36).reversed().map { step in
            GlucoseReading(time: .now.addingTimeInterval(Double(-step) * 300), mgdl: 112 + Int(30 * sin(Double(step) / 6)), trend: .flat)
        }
        return GlanceEntry(date: .now, glance: .current(recent[36]), recent: recent)
    }

    func placeholder(in context: Context) -> GlanceEntry { Self.sample }

    /// Seçim ekranındaki örnek; kaynağa bağlanmaz.
    func getSnapshot(in context: Context, completion: @escaping (GlanceEntry) -> Void) { completion(Self.sample) }

    func getTimeline(in context: Context, completion: @escaping (Timeline<GlanceEntry>) -> Void) {
        AppLanguage.restore()
        AppDesign.restore()
        AppLimits.restore()
        // WidgetKit tamamlayıcıyı herhangi bir iş parçacığından bir kez çağırmaya izin verir.
        struct Completion: @unchecked Sendable { let call: (Timeline<GlanceEntry>) -> Void }
        let done = Completion(call: completion)
        Task {
            let plan = await GlancePlan.make(saved: CredentialStore.load(), update: { CredentialStore.update($0, $1) })
            done.call(Timeline(entries: plan.entries.map { GlanceEntry(date: $0.date, glance: $0.glance, recent: plan.recent) },
                               policy: plan.refresh.map { .after($0) } ?? .never))
        }
    }
}

private struct GlanceView: View {
    let entry: GlanceEntry
    @Environment(\.widgetFamily) private var family

    @Environment(\.showsWidgetContainerBackground) private var hasBackground

    private var glance: Glance { entry.glance }
    private var onHomeScreen: Bool { family == .systemSmall || family == .systemMedium }

    var body: some View {
        Group {
            switch family {
            case .accessoryCircular:
                ZStack {
                    AccessoryWidgetBackground()
                    CircularGlance(glance: glance)
                }
            case .accessoryInline: InlineGlance(glance: glance)
            case .systemSmall: SmallGlance(glance: glance, recent: entry.recent, bare: !hasBackground)
            case .systemMedium: WideGlance(glance: glance, recent: entry.recent)
            default:
                ZStack {
                    AccessoryWidgetBackground().clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    RectangularGlance(glance: glance).padding(.horizontal, 10)
                }
            }
        }
        .foregroundStyle(onHomeScreen && (hasBackground || family == .systemMedium) ? AnyShapeStyle(Palette.onSky) : AnyShapeStyle(.primary))
        // iPhone ayarlarında kilitliyken bileşen verisi kapatıldıysa değer gizlenir.
        .privacySensitive()
        .containerBackground(for: .widget) { onHomeScreen ? Palette.sky : .clear }
    }
}

struct GlucoseWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "org.bakimgunlugu.glucose", provider: GlanceProvider()) { GlanceView(entry: $0) }
            .configurationDisplayName(tr("Canlı şeker"))
            .description(tr("Son sensör değeri ve ölçüm saati. iOS yenilemeyi geciktirebilir; alarm vermez."))
            .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

@main
struct GlucoseWidgets: WidgetBundle {
    init() {
        AppLanguage.restore()
        AppDesign.restore()
        AppLimits.restore()
    }

    var body: some Widget {
        GlucoseWidget()
        GlucoseActivityWidget()
    }
}
