import Foundation
@testable import BakimCore

private let unexpected = DiaryError("Beklenmeyen çağrı")

/// Sahte günlüklerin kullanmadığı çağrılar; gelirse hata verir.
extension Diary {
    func saveGlucose(_ glucose: GlucoseUpload) async throws { throw unexpected }
    func savePumpEvents(_ events: PumpEvents) async throws { throw unexpected }
    func report(days: Int) async throws -> Report { throw unexpected }
    func meals(days: Int) async throws -> MealOutcomes { throw unexpected }
    /// Öneri isteğe bağlıdır; yokluğu formu etkilemez.
    func frequentMeals() async throws -> [FrequentMeal] { [] }
    func saveTarget(_ target: Target) async throws { throw unexpected }
    func doseSettings() async throws -> DoseSettings? { throw unexpected }
    func saveDoseSettings(_ settings: DoseSettings) async throws { throw unexpected }
    /// Yapay zekasız sunucu gibi.
    func ai() async throws -> AiView { AiView(service: "none", on: false, mayChange: true, consent: []) }
    func saveAi(on: Bool) async throws -> AiView { throw unexpected }
    func askAiNow(again: Bool) async throws -> AiAnswer { throw unexpected }
    func askAiEstimate(again: Bool) async throws -> AiAnswer { throw unexpected }
    func doseEstimate() async throws -> DoseEstimate { throw unexpected }
    func applyEstimate(_ changes: DoseChanges) async throws -> DoseSettings { throw unexpected }
    func restoreRatios() async throws -> DoseSettings { throw unexpected }
    func now(_ question: NowQuestion) async throws -> NowAdvice { throw unexpected }
    func care() async throws -> CareView { throw unexpected }
    func saveCare(id: String, _ record: CareRecord) async throws { throw unexpected }
    func deleteCare(id: String) async throws { throw unexpected }
    func saveCard(_ card: CareCard) async throws { throw unexpected }
    func checkExercise(_ check: ExerciseCheck) async throws -> CareAdvice { throw unexpected }
    func moveSupply(id: String, _ move: SupplyMove) async throws { throw unexpected }
    func sleep(days: Int) async throws -> SleepReport { throw unexpected }
    func saveSleepHours(_ hours: SleepHours) async throws { throw unexpected }
    func visit(days: Int) async throws -> VisitSummary { throw unexpected }
    func foods() async throws -> FoodTable { throw unexpected }
    func attention() async throws -> AttentionView { throw unexpected }
    func tell(_ kind: AttentionKind) async throws { throw unexpected }
    func withdrawAttention() async throws { throw unexpected }
    func news() async throws -> NewsView { throw unexpected }
    /// Uzman görüşmesi kapalı sunucu gibi.
    func appointments() async throws -> AppointmentsView? { nil }
    func professionals(visit: String) async throws -> [Professional] { throw unexpected }
    func previewSharing(_ sharing: SharingInput) async throws -> SharedRecords { throw unexpected }
    func book(id: String, _ booking: Booking) async throws { throw unexpected }
    func cancelAppointment(id: String) async throws { throw unexpected }
    func share(id: String, _ sharing: SharingInput) async throws { throw unexpected }
    func stopSharing(id: String) async throws { throw unexpected }
    func sharedRecords(id: String) async throws -> SharedRecords { throw unexpected }
    func joinCall(id: String) async throws -> CallPage { throw unexpected }
    func health() async throws -> HealthView { throw unexpected }
    func saveDocument(id: String, _ document: DocumentInput) async throws { throw unexpected }
    func deleteDocument(id: String) async throws { throw unexpected }
    func saveFile(document: String, _ file: NewFile) async throws { throw unexpected }
    func file(document: String, id: String) async throws -> Data { throw unexpected }
    func deleteFile(document: String, id: String) async throws { throw unexpected }
    func saveMeasure(id: String, _ measure: MeasureInput) async throws { throw unexpected }
    func deleteMeasure(id: String) async throws { throw unexpected }
    func importHealth(_ data: HealthImport) async throws { throw unexpected }
    func deleteImported(source: String) async throws { throw unexpected }
    func saveFood(id: String, _ food: OwnFood) async throws { throw unexpected }
    func deleteFood(id: String) async throws { throw unexpected }
    func readPhoto(_ jpeg: Data) async throws -> PhotoResult { throw unexpected }
    func join(invite: String, password: String) async throws -> String { throw unexpected }
    /// Kısıtlama yok.
    func me() async throws -> Me? { nil }
    func tasks() async throws -> TasksView { throw unexpected }
    func createTask(id: String, _ task: TaskInput) async throws { throw unexpected }
    func readTask(id: String) async throws { throw unexpected }
    func act(task: String, request: String, _ action: TaskAction) async throws { throw unexpected }
    func members() async throws -> MembersView { throw unexpected }
    func previewMember(_ input: MemberInput) async throws -> AccessPreview { throw unexpected }
    func saveMember(id: String, _ input: MemberInput) async throws { throw unexpected }
    func inviteMember(id: String) async throws -> Invite { throw unexpected }
    func withdrawMember(id: String) async throws { throw unexpected }
    func nameOwner(_ name: String) async throws { throw unexpected }
    func accessHistory() async throws -> AccessHistory { throw unexpected }
    /// Tek günlüklü sunucu gibi.
    func server() async throws -> ServerInfo { ServerInfo(many: false, consent: nil) }
    func open(_ diary: String?) -> any Diary { self }
    func account() async throws -> Account { throw unexpected }
    func lookAtInvite(_ code: String) async throws -> InviteInfo { throw unexpected }
    func signUp(_ person: NewPerson) async throws -> String { throw unexpected }
    func joinDiary(_ code: String) async throws -> DiaryChoice { throw unexpected }
    func createDiary(_ person: String) async throws -> DiaryChoice { throw unexpected }
    var consent: ConsentInfo? { nil }
    func giveConsent(_ version: String) async throws { throw unexpected }
}
