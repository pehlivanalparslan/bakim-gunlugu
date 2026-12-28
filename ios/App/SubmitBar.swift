import SwiftUI

/// Formun gönderme düğmesi ve hatası. Klavyenin üstünde de görünür kalır.
struct SubmitBar: View {
    let title: String
    let message: String?
    let enabled: Bool
    let action: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            if let message { Notice { WarningText(message) } }
            RefusedByPlan(message: message)
            Button(title, action: action).buttonStyle(PrimaryButtonStyle()).disabled(!enabled)
        }
        .frame(maxWidth: 600)
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(Palette.background)
    }
}
