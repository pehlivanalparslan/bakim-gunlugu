import BakimCore
import SwiftUI

// Renk, boyut ve kurallar design/tokens.json ile aynıdır; web ve Android aynı adları kullanır.

enum Palette {
    static let background = color(0xEBF0F3, 0x0A1419, high: 0xFFFFFF, 0x000000)
    static let surface = color(0xFFFFFF, 0x14222A, high: 0xFFFFFF, 0x0B1418)
    static let text = color(0x0E212C, 0xEAF1F4, high: 0x000000, 0xFFFFFF)
    static let textMuted = color(0x4E616D, 0x9FB2BC, high: 0x1F2D35, 0xD5E0E5)
    static let line = color(0xD3DCE2, 0x2A3C46, high: 0x5C6B75, 0x8FA3AE)
    static let accent = color(0x00647A, 0x5FCBDB, high: 0x003E4D, 0x8FE6F2)
    static let onAccent = color(0xFFFFFF, 0x05222A, high: 0xFFFFFF, 0x00161B)
    static let accentSoft = color(0xE1EDF0, 0x17343D, high: 0xD6E9EE, 0x17343D)
    static let glucose = color(0x007A94, 0x35A9BA, high: 0x00566A, 0x6FD8E6)
    static let glucoseBand = color(0xDDECEF, 0x10303A, high: 0xCFE6EB, 0x10303A)
    static let insulin = color(0x6A4BC4, 0x9A86F0, high: 0x3F2299, 0xC4B7FF)
    static let insulinBasal = color(0xA08CE0, 0x6A57B8, high: 0x6A4BC4, 0x9A86F0)
    static let insulinSoft = color(0xECE7FA, 0x2A2548, high: 0xE3DBFA, 0x2A2548)
    static let meal = color(0xC26A00, 0xD08327, high: 0x7A4000, 0xFFB45E)
    static let mealSoft = color(0xFBEBD8, 0x3B2A15, high: 0xFBE3C6, 0x3B2A15)
    static let noticeBackground = color(0xFFF0CC, 0x3A2D0E, high: 0xFFF0CC, 0x2B2000)
    static let noticeText = color(0x664200, 0xF6D78D, high: 0x3D2700, 0xFFE9AE)
    static let rangeVeryLow = color(0x8C1D18, 0xFFA79E, high: 0x5E0F0B, 0xFFC9C2)
    static let rangeLow = color(0xD64545, 0xD9534F, high: 0xA81F1F, 0xFF8A85)
    static let rangeHigh = color(0xC99700, 0xBE8A10, high: 0x7A5B00, 0xFFCB4D)
    static let rangeVeryHigh = color(0x8A5A00, 0xF2CC60, high: 0x553700, 0xFFE9A0)
    static let segmentTrack = color(0xD3DCE2, 0x14222A, high: 0xC3CED5, 0x0B1418)
    static let segmentSelected = color(0xFFFFFF, 0x33505E, high: 0xFFFFFF, 0x33505E)

    /// `high`, telefonun "Kontrastı Artır" ayarında veya uygulamanın "Yüksek karşıtlık" seçiminde kullanılır.
    private static func color(_ light: UInt32, _ dark: UInt32, high highLight: UInt32, _ highDark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let high = traits.accessibilityContrast == .high
            let hex = traits.userInterfaceStyle == .dark ? (high ? highDark : dark) : (high ? highLight : light)
            return UIColor(red: CGFloat(hex >> 16 & 0xFF) / 255, green: CGFloat(hex >> 8 & 0xFF) / 255,
                           blue: CGFloat(hex & 0xFF) / 255, alpha: 1)
        })
    }
}

extension EnvironmentValues {
    @Entry var bigButtons = false
}

/// Yüksek karşıtlıkta zemin ve kart aynı renktedir; kartı çizgi ayırır.
private struct Outline: ViewModifier {
    let radius: CGFloat
    @Environment(\.colorSchemeContrast) private var contrast

    func body(content: Content) -> some View {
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

    static let liveValue = TypeStyle(size: 116, weight: .semibold, maxScale: 1.1)
    static let liveValueStale = TypeStyle(size: 76, weight: .semibold, maxScale: 1.2)
    static let total = TypeStyle(size: 44, weight: .semibold, maxScale: 1.5)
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

    func body(content: Content) -> some View {
        content.font(.system(size: style.size * min(scale, style.maxScale), weight: style.weight).monospacedDigit())
    }
}

extension View {
    func type(_ style: TypeStyle) -> some View { modifier(TypeModifier(style: style)) }
    func outlined(_ radius: CGFloat) -> some View { modifier(Outline(radius: radius)) }
    func tall(_ usual: CGFloat) -> some View { modifier(Tall(usual: usual)) }

    func card() -> some View {
        padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .outlined(22)
    }

    /// Alt alta satırlardan oluşan kart; ilk satırın üst çizgisi kartın dışında kalır.
    func rowCard() -> some View {
        padding(.top, -1)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .outlined(22)
    }

    func rowLine() -> some View {
        overlay(alignment: .top) { Rectangle().fill(Palette.line).frame(height: 1) }
    }

    func sectionTitle() -> some View {
        self.type(.section).foregroundStyle(Palette.text).accessibilityAddTraits(.isHeader)
    }
}

/// Bütün ekranların kaydırılan zemini. Geniş ekranda içerik ortada kalır; durum çubuğunun altına yazı girmez.
struct Page<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView {
            content
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
                .padding(.bottom, 24)
        }
        .foregroundStyle(Palette.text)
        .background(Palette.background)
        .safeAreaInset(edge: .top, spacing: 0) {
            Color.clear.frame(height: 0).background(Palette.background, ignoresSafeAreaEdges: .top)
        }
    }
}

extension View {
    /// Kaydırılan formun altında duran gönderme çubuğu. `safeAreaInset` ile konursa, klavye açılırken çubuktaki uyarı kalkınca form kaymaz oluyordu;
    /// ayrı durunca çubuğun boyu formun yalnız yüksekliğini değiştirir.
    func bottomBar(@ViewBuilder _ bar: () -> some View) -> some View {
        VStack(spacing: 0) {
            frame(maxHeight: .infinity)
            bar()
        }
        .background(Palette.background)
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
                .background(enabled ? Palette.surface : .clear, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay {
                    if enabled { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Palette.line) }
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

    var body: some View {
        HStack(spacing: 14) {
            SquareButton(symbol: "xmark", label: closeLabel, action: close)
            Text(title).type(.title).accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.top, 20)
    }
}

struct PrimaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .type(.section)
            .multilineTextAlignment(.center)
            .foregroundStyle(enabled ? Palette.onAccent : Palette.textMuted)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity)
            .tall(56)
            .background(enabled ? Palette.accent : Palette.line, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .type(.bodyStrong)
            .multilineTextAlignment(.center)
            .foregroundStyle(Palette.text)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity)
            .tall(52)
            .overlay { RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(Palette.textMuted) }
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
            .background(Palette.noticeBackground, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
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
            .background(kind.soft, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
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
                        .background(on ? Palette.segmentSelected : .clear, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
        .padding(4)
        .background(Palette.segmentTrack, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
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
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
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
                    .type(TypeStyle(size: 64, weight: .semibold, maxScale: 1.2))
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
