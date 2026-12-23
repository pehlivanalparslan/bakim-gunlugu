import BakimCore
import Charts
import SwiftUI

struct LiveScreen: View {
    @Bindable var model: LiveModel
    @State private var showSignIn = false
    @State private var confirmSignOut = false
    @State private var signOutFailed = false
    @Environment(\.scenePhase) private var scenePhase

    /// Kaynak değişince veya uygulama öne gelince sorgulama yeniden başlar.
    private struct PollKey: Equatable { let connection: Int; let active: Bool }

    var body: some View {
        NavigationStack {
            Group {
                if let login = model.login { live(login) } else { welcome }
            }
            .navigationTitle("Canlı şeker")
        }
        .task(id: PollKey(connection: model.connection, active: scenePhase == .active)) {
            if scenePhase == .active { await model.poll() }
        }
        .sheet(isPresented: $showSignIn) { SourceSignIn(model: model) }
    }

    private var welcome: some View {
        ContentUnavailableView {
            Label("Sensör bağlı değil", systemImage: "sensor.tag.radiowaves.forward")
        } description: {
            Text("Şeker değerini burada görmek için verinin geleceği kaynağı seçip bağlanın.")
        } actions: {
            Button("Kaynak seç") { showSignIn = true }.buttonStyle(.borderedProminent)
        }
    }

    private func live(_ login: SourceLogin) -> some View {
        // Ölçümün yaşı, yeni veri gelmese de ilerler.
        TimelineView(.periodic(from: .now, by: 15)) { context in
            List {
                if let error = model.error {
                    Section {
                        Label(error.text(login.vendor), systemImage: "exclamationmark.triangle")
                        if error.needsSignIn { Button("Yeniden giriş yap") { showSignIn = true } }
                    }
                }
                Section { latest(login, now: context.date) } header: { Text("Son ölçüm").textCase(nil) }
                if !model.readings.isEmpty {
                    Section { LiveChart(readings: model.readings, now: context.date, hours: login.vendor.historyHours) } header: {
                        Text("Son \(login.vendor.historyHours) saat").textCase(nil)
                    }
                }
                if model.readsInsulin {
                    Section { InsulinSummary(model: model, vendor: login.vendor, now: context.date) } header: {
                        Text("İnsülin").textCase(nil)
                    }
                }
                Section {
                    Text("Alarm vermez. Sensörün kendi uygulamasını ve takip uygulamasını açık tutun; tedavi kararı için oradaki değere bakın.")
                        .font(.footnote)
                    LabeledContent("Kaynak", value: login.vendor.title)
                    LabeledContent("Hesap", value: login.account)
                    Button("Kaynağı değiştir") { showSignIn = true }
                    Button("Bağlantıyı kes", role: .destructive) { confirmSignOut = true }
                        .confirmationDialog("Bağlantı kesilsin mi?", isPresented: $confirmSignOut, titleVisibility: .visible) {
                            Button("Kes ve girişi sil", role: .destructive) {
                                do { try model.signOut() } catch { signOutFailed = true }
                            }
                        }
                        .alert("Giriş bilgisi silinemedi. Yeniden deneyin.", isPresented: $signOutFailed) {}
                }
            }
            .refreshable { await model.refresh() }
        }
    }

    @ViewBuilder
    private func latest(_ login: SourceLogin, now: Date) -> some View {
        if let last = model.readings.last {
            let stale = last.isStale(now: now)
            VStack(alignment: .leading) {
                HStack {
                    Text(last.valueText)
                    // Eski ölçümün yönü bugünkü gidişi göstermez.
                    if !stale, let trend = last.trend { Text(trend.arrow).accessibilityLabel(trend.spoken) }
                }
                .font(.largeTitle.bold())
                .foregroundStyle(stale ? .secondary : .primary)
                Text(formatAge(last.ageMinutes(now: now)) + (stale ? " · Güncel değil" : ""))
                Text((["Kaynak: \(login.vendor.title)"] + [login.person].compactMap { $0 }).joined(separator: " · "))
                    .font(.footnote).foregroundStyle(.secondary)
            }
            .accessibilityElement(children: .combine)
        } else if model.loaded {
            Text("Son \(login.vendor.historyHours) saatte ölçüm yok. \(login.vendor.emptyNote)")
        } else if model.error == nil {
            ProgressView("Yükleniyor…")
        } else {
            Text("Veri yok")
        }
    }
}

private struct LiveChart: View {
    let readings: [GlucoseReading]
    let now: Date
    let hours: Int
    @State private var position: Date

    init(readings: [GlucoseReading], now: Date, hours: Int) {
        self.readings = readings
        self.now = now
        self.hours = hours
        _position = State(initialValue: Self.newest(now))
    }

    /// Son nokta kenara yapışmasın diye sağda 10 dakika pay kalır.
    private static func end(_ now: Date) -> Date { now.addingTimeInterval(600) }
    private static func newest(_ now: Date) -> Date { end(now).addingTimeInterval(-visibleChartSeconds) }

    var body: some View {
        Chart(Array(zip(readings, chartSegments(readings.map(\.time)))), id: \.0.time) { reading, segment in
            SensorMarks(time: reading.time, value: reading.mgdl, segment: segment, valueText: reading.valueText)
        }
        .chartXScale(domain: now.addingTimeInterval(-Double(hours) * 3600)...Self.end(now))
        .chartYScale(domain: 0...420)
        .chartXAxis {
            AxisMarks(values: .stride(by: .hour)) { mark in
                AxisGridLine()
                AxisValueLabel(anchor: .top) { if let time = mark.as(Date.self) { Text(formatClock(time)) } }
            }
        }
        .chartScrollableAxes(.horizontal)
        .chartXVisibleDomain(length: visibleChartSeconds)
        .chartScrollPosition(x: $position)
        // Kişi geçmişe kaydırmadıysa grafik zamanla birlikte ilerler.
        .onChange(of: now) { old, new in
            if position >= Self.newest(old).addingTimeInterval(-600) { position = Self.newest(new) }
        }
        .frame(height: 200)
    }
}

private struct SourceSignIn: View {
    let model: LiveModel
    @Environment(\.dismiss) private var dismiss
    @State private var vendor = Vendor.dexcom
    @State private var username = ""
    @State private var region = DexcomRegion.outsideUS
    @State private var site = ""
    @State private var secret = ""
    /// Libre hesabı birden çok kişiyi takip ediyorsa seçim için gösterilir.
    @State private var people: [LibreLogin] = []
    @State private var busy = false
    @State private var message: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Kaynak", selection: $vendor) {
                        ForEach(Vendor.allCases, id: \.self) { Text($0.title) }
                    }
                }
                Section { fields } footer: { Text(vendor.loginNote) }
                if let message {
                    Section { Label(message, systemImage: "exclamationmark.triangle") }
                }
                if !people.isEmpty {
                    Section("Kimin değeri gösterilsin?") {
                        ForEach(people) { person in Button(person.person) { connect { .libre(person) } } }
                    }
                }
                Section {
                    Button(busy ? "Bağlanılıyor…" : "Bağlan") { signIn() }.disabled(busy || !complete)
                } footer: {
                    Text("Giriş bilgisi yalnız bu telefonun anahtar zincirinde saklanır ve yalnız seçtiğiniz kaynağa gönderilir.")
                }
            }
            .disabled(busy)
            .navigationTitle("Kaynağa bağlan")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Vazgeç") { dismiss() }.disabled(busy) }
            }
            .interactiveDismissDisabled(busy)
            .onChange(of: vendor) {
                // Bir kaynağın şifresi yanlışlıkla ötekine gönderilmesin.
                secret = ""
                message = nil
            }
            // Liste, girilen hesaba aittir; bilgi değişince geçersizdir.
            .onChange(of: [vendor.rawValue, username, secret]) { people = [] }
        }
        .onAppear { if let current = model.login { vendor = current.vendor } }
    }

    @ViewBuilder
    private var fields: some View {
        switch vendor {
        case .dexcom:
            TextField("E-posta veya kullanıcı adı", text: $username)
                .textContentType(.username).keyboardType(.emailAddress)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            SecureField("Dexcom şifresi", text: $secret).textContentType(.password)
            Picker("Bölge", selection: $region) {
                ForEach(DexcomRegion.allCases, id: \.self) { Text($0.title) }
            }
        case .libre:
            TextField("LibreLinkUp e-postası", text: $username)
                .textContentType(.username).keyboardType(.emailAddress)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            SecureField("LibreLinkUp şifresi", text: $secret).textContentType(.password)
        case .nightscout:
            TextField("Site adresi (https://…)", text: $site)
                .textContentType(.URL).keyboardType(.URL)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
            SecureField("Erişim anahtarı (gerekiyorsa)", text: $secret)
        }
    }

    private var complete: Bool {
        switch vendor {
        case .dexcom, .libre: !username.isEmpty && !secret.isEmpty
        case .nightscout: !site.isEmpty
        }
    }

    private func signIn() {
        let account = username.trimmingCharacters(in: .whitespacesAndNewlines)
        switch vendor {
        case .dexcom:
            connect { .dexcom(DexcomCredentials(username: account, password: secret, region: region)) }
        case .libre:
            connect {
                let found = try await LiveModel.librePeople(email: account, password: secret)
                if found.count == 1 { return .libre(found[0]) }
                people = found
                return nil
            }
        case .nightscout:
            guard let login = NightscoutLogin(site: site, token: secret) else {
                message = "Site adresi geçerli değil. Adres https:// ile başlamalı."
                return
            }
            connect { .nightscout(login) }
        }
    }

    /// `login` nil dönerse kişinin önce bir seçim yapması gerekir.
    private func connect(_ login: @escaping @MainActor () async throws -> SourceLogin?) {
        busy = true
        message = nil
        Task {
            defer { busy = false }
            do {
                guard let login = try await login() else { return }
                try await model.signIn(login)
                dismiss()
            } catch let error as SourceError {
                message = error.text(vendor)
            } catch {
                message = "Giriş bu telefona kaydedilemedi. Yeniden deneyin."
            }
        }
    }
}
