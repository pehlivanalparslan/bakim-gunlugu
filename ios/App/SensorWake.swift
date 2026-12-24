import BakimCore
import CoreBluetooth
import Observation
import UIKit

/// Sensör yeni ölçümünü Bluetooth ile yollarken telefon ona kısa süre bağlanır. Bu bağlantı, arka plandaki uygulamayı
/// uyandırır; uygulama da değeri seçilen kaynaktan alır. Sensörden değer okunmaz, sensöre komut yazılmaz.
@MainActor @Observable
final class SensorWake: NSObject {
    struct Device: Codable, Equatable, Identifiable {
        let id: UUID
        let name: String
        let kind: NearbySensor
    }

    static let shared = SensorWake()
    private static let key = "uyandiranSensor"

    private(set) var device: Device?
    private(set) var found: [Device] = []
    private(set) var searching = false
    /// Kullanıcıya gösterilecek Bluetooth sorunu.
    private(set) var problem: String?
    private(set) var lastContact: Date?
    @ObservationIgnored private var central: CBCentralManager?
    @ObservationIgnored private var peripheral: CBPeripheral?

    private override init() {
        super.init()
        device = UserDefaults.standard.data(forKey: Self.key).flatMap { try? JSONDecoder().decode(Device.self, from: $0) }
    }

    /// Uygulama her açıldığında, iOS arka planda açtığında da çağrılır. Sensör seçilmediyse Bluetooth izni istenmez.
    func start() {
        if device != nil { open() }
    }

    private func open() {
        guard central == nil else { return }
        central = CBCentralManager(delegate: self, queue: .main, options: [
            CBCentralManagerOptionRestoreIdentifierKey: "org.bakimgunlugu.sensor",
            CBCentralManagerOptionShowPowerAlertKey: false,
        ])
    }

    func search() {
        found = []
        searching = true
        open()
        scan()
    }

    func stopSearch() {
        searching = false
        if central?.state == .poweredOn { central?.stopScan() }
    }

    func choose(_ new: Device) {
        stopSearch()
        forget()
        device = new
        UserDefaults.standard.set(try? JSONEncoder().encode(new), forKey: Self.key)
        connect()
    }

    func forget() {
        if let peripheral { central?.cancelPeripheralConnection(peripheral) }
        peripheral = nil
        device = nil
        lastContact = nil
        UserDefaults.standard.removeObject(forKey: Self.key)
    }

    private func scan() {
        guard searching, let central, central.state == .poweredOn else { return }
        // Sensörün kendi uygulaması bağlıysa sensör yayın yapmaz; o bağlantı ayrıca sorulur.
        for service in ["FEBC", "FDE3"] {
            central.retrieveConnectedPeripherals(withServices: [CBUUID(string: service)]).forEach { add($0, name: $0.name) }
        }
        central.scanForPeripherals(withServices: nil)
    }

    private func add(_ peripheral: CBPeripheral, name: String?) {
        guard let name, let kind = NearbySensor(name: name), !found.contains(where: { $0.id == peripheral.identifier }) else { return }
        found.append(Device(id: peripheral.identifier, name: name, kind: kind))
    }

    /// Bekleyen bağlantının süresi dolmaz; sensör yeniden yayın yapınca iOS uygulamayı uyandırır.
    private func connect() {
        guard let device, let central, central.state == .poweredOn else { return }
        if peripheral?.identifier != device.id {
            peripheral = central.retrievePeripherals(withIdentifiers: [device.id]).first
        }
        guard let peripheral else { return }
        peripheral.delegate = self
        if peripheral.state == .connected { listen(peripheral) } else { central.connect(peripheral) }
    }

    /// Libre bağlantıyı açık tutar; onda uyandıran, bağlantı değil gelen bildirimdir. Bildirimin içeriğine bakılmaz.
    private func listen(_ peripheral: CBPeripheral) {
        if device?.kind == .libre { peripheral.discoverServices(nil) }
    }

    private func contact() {
        lastContact = .now
        Background.run("sensor") { await LiveModel.shared.wake() }
    }
}

extension SensorWake: @preconcurrency CBCentralManagerDelegate {
    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral]
        peripheral = restored?.first { $0.identifier == device?.id }
        peripheral?.delegate = self
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn: problem = nil
        case .poweredOff: problem = tr("Bluetooth kapalı. Açınca kendiliğinden devam eder.")
        case .unauthorized: problem = tr("Bluetooth izni verilmedi. iPhone Ayarları'nda Bakım Günlüğü için Bluetooth'u açın.")
        case .unsupported: problem = tr("Bu cihazda Bluetooth kullanılamıyor.")
        default: break
        }
        scan()
        connect()
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi: NSNumber) {
        add(peripheral, name: advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard peripheral.identifier == device?.id else { return }
        listen(peripheral)
        contact()
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) { connect() }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) { connect() }
}

extension SensorWake: @preconcurrency CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        peripheral.services?.forEach { peripheral.discoverCharacteristics(nil, for: $0) }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        service.characteristics?.filter { $0.properties.contains(.notify) }.forEach { peripheral.setNotifyValue(true, for: $0) }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) { contact() }
}

/// iOS'tan, iş bitene kadar arka planda kısa süre ister.
@MainActor
enum Background {
    static func run(_ name: String, _ work: @escaping @MainActor () async -> Void) {
        let task = Task { await work() }
        let id = UIApplication.shared.beginBackgroundTask(withName: name) { task.cancel() }
        Task {
            await task.value
            if id != .invalid { UIApplication.shared.endBackgroundTask(id) }
        }
    }
}
