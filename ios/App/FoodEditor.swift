import BakimCore
import SwiftUI

/// Bir yiyeceğin porsiyonunu ve miktarını seçtirir; onaylanınca öğüne girer.
struct FoodEditor: View {
    @State var pick: FoodPick
    let table: FoodTable
    /// Öğünde olan bir yiyecek düzeltiliyor.
    let editing: Bool
    let save: (FoodPick) -> Void
    let close: () -> Void
    @FocusState private var focused: Bool

    /// Fotoğraftan gelen gram tahmini yalnız değiştirilene kadar seçenektir.
    private var units: [AmountUnit] { (pick.unit == .photo ? [.photo] : []) + pick.units }

    var body: some View {
        Page {
            VStack(alignment: .leading, spacing: 20) {
                SheetHeader(title: pick.name, closeLabel: tr("Vazgeç"), close: close)
                VStack(alignment: .leading, spacing: 20) {
                    HStack(alignment: .bottom, spacing: 12) {
                        step("minus", tr("Azalt"), up: false)
                        InputField(label: tr("Miktar: {0}", pick.label(pick.unit)), focused: focused) {
                            TextField(tr("Miktar"), text: $pick.amount, prompt: Text(verbatim: ""))
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.center)
                                .focused($focused)
                                .accessibilityLabel(tr("{0}: miktar", pick.name))
                                .accessibilityHint(pick.label(pick.unit))
                        }
                        step("plus", tr("Artır"), up: true)
                    }
                    VStack(spacing: 0) {
                        ForEach(units, id: \.self) { unit in
                            let on = unit == pick.unit
                            Button {
                                if !on { pick.change(to: unit) }
                            } label: {
                                HStack(spacing: 12) {
                                    Text(pick.label(unit)).type(.bodyStrong).multilineTextAlignment(.leading)
                                    Spacer(minLength: 0)
                                    if on { Image(systemName: "checkmark").foregroundStyle(Palette.accent).accessibilityHidden(true) }
                                }
                                .padding(.horizontal, 16)
                                .tall(52)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(on ? .isSelected : [])
                            .rowLine()
                        }
                    }
                    .rowCard()
                    if let estimate = pick.estimate(table) {
                        Text(pick.recipe ? tr("{0} g arası olabilir. Malzemeleri tartmak ve yemeği eşit porsiyonlara bölmek aralığı daraltır.", estimate.range)
                            : tr("{0} g arası olabilir. Porsiyon gramları yaklaşıktır; tartmak aralığı daraltır.", estimate.range))
                            .type(.secondary).foregroundStyle(Palette.textMuted)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            // Klavye açıkken de görünsün diye sonuç düğmenin hemen üstündedir.
            let estimate = pick.estimate(table)
            VStack(spacing: 0) {
                Text(estimate.map { tr("{0} g karbonhidrat", $0.amount) } ?? tr("Miktarı sayı olarak yazın."))
                    .type(estimate == nil ? .secondary : .section)
                    .foregroundStyle(estimate == nil ? Palette.textMuted : Palette.text)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 20)
                    .padding(.top, 12)
                    .frame(maxWidth: .infinity)
                    .background(Palette.background)
                SubmitBar(title: editing ? tr("Miktarı değiştir") : tr("Öğüne ekle"), message: nil, enabled: estimate != nil) { save(pick) }
            }
        }
    }

    private func step(_ symbol: String, _ label: String, up: Bool) -> some View {
        SquareButton(symbol: symbol, label: label) {
            if let next = pick.stepped(up: up) { pick = next }
        }
        .disabled(pick.stepped(up: up) == nil)
        .padding(.bottom, 4)
    }
}
