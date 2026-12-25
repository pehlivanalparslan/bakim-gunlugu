import AVFoundation
import BakimCore
import Speech
import SwiftUI

/// Telefonun içinde konuşma tanıma. Ses kaydedilmez ve telefondan çıkmaz: cihazda tanıma yoksa mikrofon hiç açılmaz.
@MainActor @Observable
final class Listener {
    private(set) var listening = false
    private(set) var heard = ""
    private(set) var problem: String?
    let available: Bool

    private let recognizer = SFSpeechRecognizer(locale: Locale(identifier: Language.code == "en" ? "en-US" : "tr-TR"))
    private var engine: AVAudioEngine?
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silence: Task<Void, Never>?
    private var onText: ((String) -> Void)?
    /// Biten dinlemenin geç gelen yanıtı yenisine karışmasın.
    private var turn = 0

    init() {
        #if DEBUG
        // Simülatörde mikrofon izni penceresi testi durdurmasın.
        if ProcessInfo.processInfo.environment["VOICE_TEST"] != nil { available = false; return }
        #endif
        available = recognizer?.supportsOnDeviceRecognition == true
    }

    func start(_ onText: @escaping (String) -> Void) {
        guard available, !listening else { return }
        Talk.shared.quiet()
        self.onText = onText
        (listening, heard, problem) = (true, "", nil)
        turn += 1
        let mine = turn
        Task {
            guard await SpeechBridge.allowed() else {
                if mine == turn { finish(tr("Mikrofon izni verilmedi. iPhone'un Ayarlar uygulamasından izin verin veya yazın.")) }
                return
            }
            if mine == turn, listening { listen(mine) }
        }
    }

    private func listen(_ mine: Int) {
        let failed = tr("Ses tanınamadı. Yeniden deneyin veya yazın.")
        let engine = AVAudioEngine(), request = SFSpeechAudioBufferRecognitionRequest()
        request.requiresOnDeviceRecognition = true
        request.shouldReportPartialResults = true
        request.taskHint = .dictation
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.record, mode: .measurement, options: .duckOthers)
            try session.setActive(true, options: .notifyOthersOnDeactivation)
            guard SpeechBridge.feed(engine.inputNode, to: request) else { return finish(failed) }
            engine.prepare()
            try engine.start()
        } catch { return finish(failed) }
        (self.engine, self.request) = (engine, request)
        task = recognizer.map {
            SpeechBridge.recognize($0, request) { [weak self] text, final, failed in
                self?.received(mine, text, final, failed)
            }
        }
        wait(8)
    }

    private func received(_ mine: Int, _ text: String?, _ final: Bool, _ failed: Bool) {
        guard mine == turn, listening else { return }
        if let text, !text.isEmpty { heard = text }
        if final || failed { finish(nil) } else { wait(1.8) }
    }

    /// Cihazda tanıma sözün bittiğini kendisi bildirmez; sessizlik sözü bitirir.
    private func wait(_ seconds: Double) {
        silence?.cancel()
        silence = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { self?.stop() }
        }
    }

    /// Söylenenleri uygular.
    func stop() { if listening { finish(nil) } }

    /// Söylenenleri uygulamadan bırakır.
    func cancel() {
        onText = nil
        if listening { finish(nil) }
    }

    private func finish(_ failure: String?) {
        turn += 1
        silence?.cancel()
        engine?.stop()
        engine?.inputNode.removeTap(onBus: 0)
        request?.endAudio()
        task?.cancel()
        (engine, request, task) = (nil, nil, nil)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        listening = false
        let action = onText
        onText = nil
        problem = failure ?? (heard.isEmpty ? tr("Ses duyulmadı. Yeniden deneyin.") : nil)
        if failure == nil, !heard.isEmpty { action?(heard) }
    }
}

/// iOS bu blokları başka iş parçacıklarında çağırır; ana iş parçacığına bağlı bir türün içinde yazılamazlar.
private enum SpeechBridge {
    private struct Box: @unchecked Sendable { let request: SFSpeechAudioBufferRecognitionRequest }

    static func allowed() async -> Bool {
        let speech = await withCheckedContinuation { done in
            SFSpeechRecognizer.requestAuthorization { done.resume(returning: $0 == .authorized) }
        }
        guard speech else { return false }
        return await withCheckedContinuation { done in
            AVAudioApplication.requestRecordPermission { done.resume(returning: $0) }
        }
    }

    /// Mikrofon yoksa yanlış döner.
    static func feed(_ input: AVAudioInputNode, to request: SFSpeechAudioBufferRecognitionRequest) -> Bool {
        let format = input.outputFormat(forBus: 0), box = Box(request: request)
        guard format.sampleRate > 0, format.channelCount > 0 else { return false }
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in box.request.append(buffer) }
        return true
    }

    static func recognize(_ recognizer: SFSpeechRecognizer, _ request: SFSpeechAudioBufferRecognitionRequest,
                          _ receive: @escaping @MainActor @Sendable (String?, Bool, Bool) -> Void) -> SFSpeechRecognitionTask {
        recognizer.recognitionTask(with: request) { result, error in
            let text = result?.bestTranscription.formattedString, final = result?.isFinal ?? false, failed = error != nil
            DispatchQueue.main.async { MainActor.assumeIsolated { receive(text, final, failed) } }
        }
    }
}

/// Yanıtı seslendirir; iPhone'daki sesler telefonun içindedir.
@MainActor
final class Talk {
    static let shared = Talk()
    private let synthesizer = AVSpeechSynthesizer()

    var voice: AVSpeechSynthesisVoice? { AVSpeechSynthesisVoice(language: Language.code == "en" ? "en-US" : "tr-TR") }

    /// VoiceOver açıksa metni o okur; iki ses üst üste binmesin.
    func say(_ text: String) {
        guard Ease.shared.prefs.speak, !UIAccessibility.isVoiceOverRunning, let voice else { return }
        quiet()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: .duckOthers)
        let said = AVSpeechUtterance(string: text.replacingOccurrences(of: " mg/dL", with: ""))
        said.voice = voice
        synthesizer.speak(said)
    }

    func quiet() { synthesizer.stopSpeaking(at: .immediate) }
}
