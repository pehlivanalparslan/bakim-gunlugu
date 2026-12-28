import BakimCore
import SwiftUI

// Renk, köşe ve yazı tipleri design/designs.json, boyutlar design/tokens.json ile aynıdır.

enum Palette {
    static var background: Color { of(.background) }
    static var surface: Color { of(.surface) }
    static var text: Color { of(.text) }
    static var textMuted: Color { of(.textMuted) }
    static var line: Color { of(.line) }
    static var accent: Color { of(.accent) }
    static var onAccent: Color { of(.onAccent) }
    static var accentSoft: Color { of(.accentSoft) }
    static var glucose: Color { of(.glucose) }
    static var glucoseBand: Color { of(.glucoseBand) }
    static var insulin: Color { of(.insulin) }
    static var insulinBasal: Color { of(.insulinBasal) }
    static var insulinSoft: Color { of(.insulinSoft) }
    static var meal: Color { of(.meal) }
    static var mealSoft: Color { of(.mealSoft) }
    static var noticeBackground: Color { of(.noticeBackground) }
    static var noticeText: Color { of(.noticeText) }
    static var segmentTrack: Color { of(.segmentTrack) }
    static var segmentSelected: Color { of(.segmentSelected) }
    static var rangeVeryLow: Color { of(.rangeVeryLow) }
    static var rangeLow: Color { of(.rangeLow) }
    static var rangeHigh: Color { of(.rangeHigh) }
    static var rangeVeryHigh: Color { of(.rangeVeryHigh) }
    static var sky: Color { of(.sky) }
    static var onSky: Color { of(.onSky) }
    static var onSkyMuted: Color { of(.onSkyMuted) }
    static var ridge: Color { of(.ridge) }
    static var ground: Color { of(.ground) }
    static var onGround: Color { of(.onGround) }
    static var onGroundMuted: Color { of(.onGroundMuted) }
    static var groundButton: Color { of(.groundButton) }
    static var sun: Color { of(.sun) }
    static var add: Color { of(.add) }
    static var onAdd: Color { of(.onAdd) }
    static var chartHigh: Color { of(.chartHigh) }
    static var chartHighEdge: Color { of(.chartHighEdge) }
    static var chartLow: Color { of(.chartLow) }
    static var chartUrgent: Color { of(.chartUrgent) }
    static var curve: Color { of(.curve) }
    static var curveHigh: Color { of(.curveHigh) }
    static var curveLow: Color { of(.curveLow) }
    static var curveUrgent: Color { of(.curveUrgent) }
    static var lowCard: Color { of(.lowCard) }
    static var lowDeep: Color { of(.lowDeep) }
    static var onLow: Color { of(.onLow) }
    static var staleCard: Color { of(.staleCard) }
    static var onStale: Color { of(.onStale) }
    static var blockA: Color { of(.blockA) }
    static var blockB: Color { of(.blockB) }
    static var blockC: Color { of(.blockC) }
    static var blockD: Color { of(.blockD) }
    static var onBlockD: Color { of(.onBlockD) }

    /// Seçim ekranındaki örnekler, seçili olmayan görünümün rengini de okur.
    static func of(_ name: ColorName, _ design: Design = .current) -> Color { colors[design]![name]! }

    private static let colors = Dictionary(uniqueKeysWithValues: Design.allCases.map { design in
        (design, Dictionary(uniqueKeysWithValues: ColorName.allCases.map { ($0, color(design.shade($0))) }))
    })

    /// Yüksek karşıtlık, telefonun "Kontrastı Artır" ayarında veya uygulamanın "Yüksek karşıtlık" seçiminde kullanılır.
    private static func color(_ shade: Shade) -> Color {
        Color(uiColor: UIColor { traits in
            let hex = shade.value(dark: traits.userInterfaceStyle == .dark, high: traits.accessibilityContrast == .high)
            return UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255,
                           blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        })
    }
}

/// Seçili görünümün köşe yarıçapları.
enum Corner {
    static var card: CGFloat { CGFloat(Design.current.radius.card) }
    static var row: CGFloat { CGFloat(Design.current.radius.row) }
    static var button: CGFloat { CGFloat(Design.current.radius.button) }
    static var control: CGFloat { CGFloat(Design.current.radius.control) }
    static var icon: CGFloat { CGFloat(Design.current.radius.icon) }
}

extension EnvironmentValues {
    @Entry var bigButtons = false
    /// Düğme biçimi ve değiştiriciler görünüm değişince yeniden çizilsin diye okunur; değer `Design.current` ile aynıdır.
    @Entry var design = Design.standard
    /// Birden çok günlüklü sunucuda açık olan günlüğün kime ait olduğu; formların başlığında yazar.
    @Entry var whose: String?
}

/// Yüksek karşıtlıkta zemin ve kart aynı renktedir; kartı çizgi ayırır.
private struct Outline: ViewModifier {
    let radius: CGFloat
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.design) private var design

    func body(content: Content) -> some View {
        let _ = design
        content.overlay {
            if contrast == .increased {
                RoundedRectangle(cornerRadius: radius, style: .continuous).strokeBorder(Palette.line).allowsHitTesting(false)
            }
        }
    }
}

/// "Büyük düğmeler" açıkken dokunulan yerin yüksekliği artar.
private struct Tall: ViewModifier {
    let usual: CGFloat
    @Environment(\.bigButtons) private var big

    func body(content: Content) -> some View { content.frame(minHeight: big ? usual + 14 : usual) }
}

struct TypeStyle {
    let size: CGFloat
    var weight = Font.Weight.regular
    /// Zaten çok büyük olan sayılar, yazı ayarıyla ekrana sığmayacak kadar büyümez.
    var maxScale = CGFloat.infinity
    /// Büyük sayı; Kadran bunları dar rakamlarla yazar.
    var number = false

    static let liveValue = TypeStyle(size: 116, weight: .semibold, maxScale: 1.1, number: true)
    /// Sensörün ölçebildiği aralığın dışında sayı yerine yazan sözcük.
    static let liveWord = TypeStyle(size: 76, weight: .semibold, maxScale: 1.2, number: true)
    /// Eski ölçümde değerin yerinde yazan "Güncel değil".
    static let liveStale = TypeStyle(size: 40, weight: .semibold, maxScale: 1.5)
    static let total = TypeStyle(size: 44, weight: .semibold, maxScale: 1.5, number: true)
    static let question = TypeStyle(size: 24, weight: .semibold)
    static let title = TypeStyle(size: 20, weight: .bold)
    static let section = TypeStyle(size: 17, weight: .semibold)
    static let body = TypeStyle(size: 16)
    static let bodyStrong = TypeStyle(size: 16, weight: .semibold)
    static let secondary = TypeStyle(size: 14)
    static let chartLabel = TypeStyle(size: 12)
    static let chartLabelStrong = TypeStyle(size: 12, weight: .semibold)
}

private struct TypeModifier: ViewModifier {
    let style: TypeStyle
    @ScaledMetric(relativeTo: .body) private var scale: CGFloat = 1
    @Environment(\.design) private var design

    func body(content: Content) -> some View {
        let _ = design
        let size = style.size * min(scale, style.maxScale)
        content.font(style.number ? Font.number(size) : Font.text(size, style.weight))
    }
}

extension Font {
    // `Font` içinde `Design` SwiftUI'nin kendi türüdür; bu yüzden paket adıyla yazılır.
    /// Seçili görünümün yazı tipi, eşit genişlikte rakamlarla. Yazı ayarına göre büyütmeyi çağıran yapar.
    static func text(_ size: CGFloat, _ weight: Font.Weight = .regular, _ design: BakimCore.Design = .current) -> Font {
        let kind: BakimCore.Design.FontWeight = weight == .regular ? .regular : weight == .bold || weight == .heavy ? .bold : .semibold
        return .custom(design.font(kind), fixedSize: size).monospacedDigit()
    }

    static func number(_ size: CGFloat, _ design: BakimCore.Design = .current) -> Font {
        .custom(design.numberFont, fixedSize: size).monospacedDigit()
    }
}

extension View {
    func type(_ style: TypeStyle) -> some View { modifier(TypeModifier(style: style)) }
    func outlined(_ radius: CGFloat) -> some View { modifier(Outline(radius: radius)) }
    func tall(_ usual: CGFloat) -> some View { modifier(Tall(usual: usual)) }

    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
            .outlined(Corner.card)
    }

    /// Alt alta satırlardan oluşan kart; ilk satırın üst çizgisi kartın dışında kalır.
    func rowCard() -> some View {
        padding(.top, -1)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: Corner.card, style: .continuous))
            .outlined(Corner.card)
    }

    func rowLine() -> some View {
        overlay(alignment: .top) { Rectangle().fill(Palette.line).frame(height: 1) }
    }

    func sectionTitle() -> some View {
        self.type(.section).foregroundStyle(Palette.text).accessibilityAddTraits(.isHeader)
    }
}

/// Bütün ekranların kaydırılan zemini. Geniş ekranda içerik ortada kalır; durum çubuğunun altına yazı girmez.
struct Page<Hero: View, Content: View>: View {
    private let top: Color
    private let hero: Hero
    private let content: Content

    init(@ViewBuilder content: () -> Content) where Hero == EmptyView {
        self.init(top: Palette.background, hero: { EmptyView() }, content: content)
    }

    /// `hero` ekranın üstünde, kenardan kenara durur; `top` onun rengidir ve durum çubuğunu da boyar.
    init(top: Color, @ViewBuilder hero: () -> Hero, @ViewBuilder content: () -> Content) {
        (self.top, self.hero, self.content) = (top, hero(), content())
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                hero
                content
                    .frame(maxWidth: 640)
                    .frame(maxWidth: .infinity)
                    .padding(.bottom, 24)
            }
            // Aşağı çekince üst bölümün rengi sürer. İçerikle birlikte kayar; sabit dursaydı kaydırılan yazıların arkasında kalırdı.
            .background(alignment: .top) { top.frame(height: 2000).offset(y: -2000).allowsHitTesting(false).accessibilityHidden(true) }
        }
        .foregroundStyle(Palette.text)
        .background(Palette.background, ignoresSafeAreaEdges: .all)
        .safeAreaInset(edge: .top, spacing: 0) {
            Color.clear.frame(height: 0).background(top, ignoresSafeAreaEdges: .top)
        }
    }
}

struct SquareButton: View {
    let symbol: String
    let label: String
    let action: () -> Void
    @Environment(\.isEnabled) private var enabled
    @Environment(\.bigButtons) private var big

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: big ? 23 : 17, weight: .semibold))
                .foregroundStyle(enabled ? Palette.text : Palette.line)
                .frame(width: big ? 58 : 44, height: big ? 58 : 44)
                .background(enabled ? Palette.surface : .clear, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                .overlay {
                    if enabled { RoundedRectangle(cornerRadius: Corner.control, style: .continuous).strokeBorder(Palette.line) }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}

/// Alttan açılan ekranların başlığı.
struct SheetHeader: View {
    let title: String
    let closeLabel: String
    let close: () -> Void
    @Environment(\.whose) private var whose

    var body: some View {
        HStack(spacing: 14) {
            SquareButton(symbol: "xmark", label: closeLabel, action: close)
            VStack(alignment: .leading, spacing: 0) {
                Text(title).type(.title).accessibilityAddTraits(.isHeader)
                if let whose { Text(tr("Günlük:") + " " + whose).type(.bodyStrong).foregroundStyle(Palette.accent) }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.top, 20)
    }
}

struct PrimaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    @Environment(\.design) private var design

    func makeBody(configuration: Configuration) -> some View {
        let _ = design
        configuration.label
            .type(.section)
            .multilineTextAlignment(.center)
            .foregroundStyle(enabled ? Palette.onAccent : Palette.textMuted)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity)
            .tall(56)
            .background(enabled ? Palette.accent : Palette.line, in: RoundedRectangle(cornerRadius: Corner.button, style: .continuous))
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    @Environment(\.design) private var design

    func makeBody(configuration: Configuration) -> some View {
        let _ = design
        configuration.label
            .type(.bodyStrong)
            .multilineTextAlignment(.center)
            .foregroundStyle(Palette.text)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity)
            .tall(52)
            .overlay { RoundedRectangle(cornerRadius: Corner.button, style: .continuous).strokeBorder(Palette.textMuted) }
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// Sarı uyarı kutusu. Anlamı renkle değil, metinle verilir.
struct Notice<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        content
            .type(TypeStyle(size: 15))
            .foregroundStyle(Palette.noticeText)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 14)
            .padding(.horizontal, 16)
            .background(Palette.noticeBackground, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
    }
}

struct WarningText: View {
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: "exclamationmark.triangle").accessibilityHidden(true)
            Text(text)
        }
    }
}

enum RecordKind {
    case glucose, sensor, meal, insulin

    var symbol: String {
        switch self {
        case .glucose: "diamond"
        case .sensor: "waveform.path.ecg"
        case .meal: "fork.knife"
        case .insulin: "drop"
        }
    }

    var color: Color {
        switch self {
        case .glucose, .sensor: Palette.glucose
        case .meal: Palette.meal
        case .insulin: Palette.insulin
        }
    }

    var soft: Color {
        switch self {
        case .glucose, .sensor: Palette.accentSoft
        case .meal: Palette.mealSoft
        case .insulin: Palette.insulinSoft
        }
    }
}

struct RecordIcon: View {
    let kind: RecordKind

    var body: some View {
        Image(systemName: kind.symbol)
            .font(.system(size: 17, weight: .medium))
            .foregroundStyle(kind.color)
            .frame(width: 36, height: 36)
            .background(kind.soft, in: RoundedRectangle(cornerRadius: Corner.icon, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Liste satırı. Büyük yazıda değer, metnin altına geçer.
struct RecordRow: View {
    let kind: RecordKind
    let title: String
    let notes: [String]
    var value: String?
    var muted = false
    /// Açılıp kapanan grupta ok; diğer satırlarda nil.
    var expanded: Bool?
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 12))
        HStack(spacing: 12) {
            RecordIcon(kind: kind)
            layout {
                VStack(alignment: .leading, spacing: 1) {
                    Text(title).type(.bodyStrong)
                    ForEach(Array(notes.enumerated()), id: \.offset) { _, note in
                        Text(note).type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if let value {
                    Text(value).type(.section).foregroundStyle(muted ? Palette.textMuted : Palette.text)
                        .multilineTextAlignment(.trailing)
                }
            }
            if let expanded {
                Image(systemName: expanded ? "chevron.up" : "chevron.down")
                    .font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.textMuted)
            }
        }
        .padding(.vertical, 10)
        .padding(.horizontal, 16)
        .frame(minHeight: 66)
        .contentShape(Rectangle())
        .rowLine()
    }
}

/// Hızlı ve uzun etkili insülin hesaplarda ayrı sayılır; kişi her dozda hangisi olduğunu görür.
struct InsulinSegments: View {
    @Binding var longActing: Bool

    var body: some View {
        Segments(label: tr("İnsülin türü"), options: [(false, tr("Hızlı etkili")), (true, tr("Uzun etkili"))], selection: $longActing)
    }
}

/// Bölmeli seçim.
struct Segments<Value: Hashable>: View {
    let label: String
    let options: [(value: Value, title: String)]
    @Binding var selection: Value

    var body: some View {
        HStack(spacing: 4) {
            ForEach(options, id: \.value) { option in
                let on = option.value == selection
                Button { selection = option.value } label: {
                    Text(option.title)
                        .type(TypeStyle(size: 15, weight: .semibold, maxScale: 1.5))
                        .multilineTextAlignment(.center)
                        .foregroundStyle(Palette.text)
                        .padding(.horizontal, 4)
                        .frame(maxWidth: .infinity)
                        .tall(46)
                        .background(on ? Palette.segmentSelected : .clear, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(4)
        .background(Palette.segmentTrack, in: RoundedRectangle(cornerRadius: Corner.control + 4, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityLabel(label)
    }
}

/// Etiketi her zaman görünen giriş alanı.
struct InputField<Field: View>: View {
    let label: String
    let focused: Bool
    @ViewBuilder let field: Field

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).type(TypeStyle(size: 15, weight: .semibold)).accessibilityHidden(true)
            field
                .type(TypeStyle(size: 17))
                .padding(.horizontal, 14)
                .tall(52)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.control, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: Corner.control, style: .continuous)
                        .strokeBorder(focused ? Palette.accent : Palette.textMuted, lineWidth: focused ? 2 : 1)
                        .allowsHitTesting(false)
                }
        }
    }
}

/// Formun ana sayısı; birimi yanında, açıklaması altında yazar.
struct AmountField<Field: Hashable>: View {
    let label: String
    let unit: String
    @Binding var text: String
    let color: Color
    let hint: String
    var whole = false
    let focus: FocusState<Field?>.Binding
    let field: Field

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).type(TypeStyle(size: 15, weight: .semibold)).accessibilityHidden(true)
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                TextField(label, text: $text, prompt: Text(verbatim: ""))
                    .type(TypeStyle(size: 64, weight: .semibold, maxScale: 1.2, number: true))
                    .keyboardType(whole ? .numberPad : .decimalPad)
                    .focused(focus, equals: field)
                    .accessibilityLabel("\(label) (\(unit))")
                    .accessibilityHint(hint)
                Text(unit).type(TypeStyle(size: 18, maxScale: 1.6)).foregroundStyle(Palette.textMuted).accessibilityHidden(true)
            }
            .overlay(alignment: .bottom) { Rectangle().fill(color).frame(height: 3) }
            Text(hint).type(.secondary).foregroundStyle(Palette.textMuted).padding(.top, 6).accessibilityHidden(true)
        }
        .card()
    }
}

/// Formun gönderme düğmesi ve hatası. Klavyenin üstünde de görünür kalır.
struct SubmitBar: View {
    let title: String
    let message: String?
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            if let message { Notice { WarningText(message) } }
            Button(title, action: action).buttonStyle(PrimaryButtonStyle()).disabled(!enabled)
        }
        .frame(maxWidth: 600)
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
    }
}
