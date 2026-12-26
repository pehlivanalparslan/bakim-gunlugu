/// Bir bağlantının kayıtlı şifreyle yeniden girişi. Sunucu her girişte eski oturumu geçersiz kılar; aynı anda oturumu kapanmış
/// bulan istekler ayrı ayrı girerse birbirini düşürür. Bu yüzden biri girer, diğerleri onu bekleyip yinelenir.
@MainActor
final class SharedSignIn {
    private var renewals = 0
    private var running: Task<Void, any Error>?
    /// Yanlış şifre yeniden denenirse sunucu girişi kilitler.
    private var refused: DiaryError?

    /// Oturum kapandıysa ve şifre varsa bir kez yeniden giriş yapıp isteği yineler.
    func ask<Value: Sendable>(_ diary: any Diary, name: String?, password: String?, _ action: @Sendable (any Diary) async throws -> Value) async throws -> Value {
        let seen = renewals
        do {
            return try await action(diary)
        } catch let error as DiaryError {
            guard error.problem == .signedOut, let password else { throw error }
            // Bu sırada çıkış yapıldıysa yeniden giriş yapılmaz.
            try Task.checkCancellation()
            if seen == renewals { try await renew(diary, name, password) }
            return try await action(diary)
        }
    }

    private func renew(_ diary: any Diary, _ name: String?, _ password: String) async throws {
        if let refused { throw refused }
        let task = running ?? Task {
            defer { running = nil }
            do { try await diary.signIn(name: name, password: password) } catch let error as DiaryError {
                if error.problem == .wrongPassword { refused = error }
                throw error
            }
            renewals += 1
        }
        running = task
        try await task.value
    }
}
