import BakimCore
import Foundation
import Observation

enum DayState {
    case loading, failed, loaded(DayView)
}

@MainActor @Observable
final class DayModel {
    private(set) var state = DayState.loading
    private var requested = "today"
    private var task: Task<Void, Never>?
    /// Simülatörden geliştirme bilgisayarındaki arka uç. Şema ortam değişkeni API_URL ile değiştirilir.
    private let baseURL = URL(string: ProcessInfo.processInfo.environment["API_URL"] ?? "http://localhost:8080")!

    /// Yeni gün istenince eski veri hemen kaldırılır; yanlış tarih altında görünmez.
    func load(_ day: String) {
        requested = day
        task?.cancel()
        state = .loading
        task = Task {
            do {
                let view = try await fetchDay(baseURL: baseURL, day: day)
                if !Task.isCancelled { state = .loaded(view) }
            } catch {
                if !Task.isCancelled { state = .failed }
            }
        }
    }

    func retry() { load(requested) }
}
