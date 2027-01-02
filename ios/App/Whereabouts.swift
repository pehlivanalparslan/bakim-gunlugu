import BakimCore
import CoreLocation

/// Konumu yalnız istendiğinde bir kez okur; hiçbir yere yazmaz.
@MainActor
final class Whereabouts: NSObject, @preconcurrency CLLocationManagerDelegate {
    enum Failure: Error {
        case denied, notFound

        var text: String { self == .denied ? tr("Konum izni verilmedi.") : tr("Konum bulunamadı.") }
    }

    private let manager = CLLocationManager()
    private var waiting: CheckedContinuation<Position, any Error>?

    func find() async throws -> Position {
        finish(.failure(CancellationError()))
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        return try await withCheckedThrowingContinuation {
            waiting = $0
            ask()
        }
    }

    private func ask() {
        guard waiting != nil else { return }
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse: manager.requestLocation()
        default: finish(.failure(Failure.denied))
        }
    }

    private func finish(_ result: Result<Position, any Error>) {
        waiting?.resume(with: result)
        waiting = nil
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        // Temsilci atanınca da çağrılır; izin sorulurken gelen ilk çağrı ikinci bir soru açmaz.
        if manager.authorizationStatus != .notDetermined { ask() }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let here = locations.last?.coordinate else { return }
        finish(.success(Position(roundingLatitude: here.latitude, longitude: here.longitude)))
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        finish(.failure((error as? CLError)?.code == .denied ? Failure.denied : Failure.notFound))
    }
}
