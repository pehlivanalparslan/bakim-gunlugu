import BakimCore
import SwiftUI

/// Her kayıt türünü açan tek liste.
struct AddMenu: View {
    let kinds: [AddKind]
    let pick: (AddKind) -> Void
    let close: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let main = kinds.filter { $0.entry != nil }, other = kinds.filter { $0.entry == nil }
        Page {
            VStack(alignment: .leading, spacing: 16) {
                SheetHeader(title: tr("Ne eklenecek?"), closeLabel: tr("Vazgeç"), close: close)
                VStack(spacing: 16) {
                    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
                    layout {
                        ForEach(main, id: \.self) { kind in
                            button(kind) {
                                VStack(spacing: 8) {
                                    icon(kind)
                                    Text(kind.title).type(.bodyStrong)
                                }
                                .padding(12)
                                .frame(maxWidth: .infinity, minHeight: 96)
                            }
                        }
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: typeSize.isAccessibilitySize ? 280 : 150), spacing: 8)], spacing: 8) {
                        ForEach(other, id: \.self) { kind in
                            button(kind) {
                                HStack(spacing: 10) {
                                    icon(kind)
                                    Text(kind.title).type(TypeStyle(size: 15, weight: .semibold)).multilineTextAlignment(.leading)
                                    Spacer(minLength: 0)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .frame(maxWidth: .infinity, minHeight: 64)
                            }
                        }
                    }
                }
                .padding(.horizontal, 20)
            }
        }
    }

    private func button(_ kind: AddKind, @ViewBuilder label: () -> some View) -> some View {
        Button { pick(kind) } label: {
            label()
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: Corner.row, style: .continuous))
                .outlined(Corner.row)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(kind.title)
    }

    @ViewBuilder
    private func icon(_ kind: AddKind) -> some View {
        switch kind {
        case .meal: RecordIcon(kind: .meal)
        case .fingerstick: RecordIcon(kind: .glucose)
        case .insulin: RecordIcon(kind: .insulin)
        default:
            Image(systemName: symbol(kind))
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(Palette.glucose)
                .frame(width: 36, height: 36)
                .background(Palette.accentSoft, in: RoundedRectangle(cornerRadius: Corner.icon, style: .continuous))
                .accessibilityHidden(true)
        }
    }

    private func symbol(_ kind: AddKind) -> String {
        switch kind {
        case .meal: "fork.knife"
        case .fingerstick: "diamond"
        case .insulin: "drop"
        case .exercise: "figure.run"
        case .hypo: "arrow.down.to.line"
        case .ketone: "testtube.2"
        case .medicine: "pills"
        case .change: "arrow.triangle.2.circlepath"
        case .sleep: "moon"
        case .weight: "scalemass"
        case .pressure: "heart"
        case .hba1c: "cross.vial"
        case .note: "note.text"
        }
    }
}
