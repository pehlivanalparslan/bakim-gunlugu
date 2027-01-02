package org.bakimgunlugu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import java.io.File
import org.bakimgunlugu.core.AccessHistory
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareCard
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.Country
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DocumentInput
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.Entry
import org.bakimgunlugu.core.ExerciseCheck
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.HealthImport
import org.bakimgunlugu.core.HealthView
import org.bakimgunlugu.core.Invite
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.MealOutcomes
import org.bakimgunlugu.core.MeasureInput
import org.bakimgunlugu.core.MemberInput
import org.bakimgunlugu.core.MembersView
import org.bakimgunlugu.core.NowAdvice
import org.bakimgunlugu.core.NowQuestion
import org.bakimgunlugu.core.PhotoResult
import org.bakimgunlugu.core.PumpEvents
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.SharePreview
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.TaskAction
import org.bakimgunlugu.core.TaskInput
import org.bakimgunlugu.core.TasksView
import org.bakimgunlugu.core.parseDay

/** Testin kullanmadığı çağrı gelirse test düşer. */
open class FakeDiary : Diary {
    /** Tek günlüklü sunucu gibi. */
    override fun server() = org.bakimgunlugu.core.ServerInfo(many = false)
    override fun open(diary: String?): Diary = error("beklenmeyen çağrı")
    override fun account(): org.bakimgunlugu.core.Account = error("beklenmeyen çağrı")
    override fun lookAtInvite(code: String): org.bakimgunlugu.core.InviteInfo = error("beklenmeyen çağrı")
    override fun signUp(person: org.bakimgunlugu.core.NewPerson): String = error("beklenmeyen çağrı")
    override fun joinDiary(code: String): org.bakimgunlugu.core.DiaryChoice = error("beklenmeyen çağrı")
    override fun createDiary(person: String): org.bakimgunlugu.core.DiaryChoice = error("beklenmeyen çağrı")
    override val consent: org.bakimgunlugu.core.ConsentInfo? = null
    override fun giveConsent(version: String): Unit = error("beklenmeyen çağrı")
    override fun signIn(password: String): Unit = error("beklenmeyen çağrı")
    override fun signOut(): Unit = error("beklenmeyen çağrı")
    override fun day(day: String): DayView = error("beklenmeyen çağrı")
    override fun saveEntry(id: String, entry: Entry): Unit = error("beklenmeyen çağrı")
    override fun deleteEntry(id: String): Unit = error("beklenmeyen çağrı")
    override fun setSeparate(id: String, otherId: String, separate: Boolean): Unit = error("beklenmeyen çağrı")
    override fun foods(): FoodTable = error("beklenmeyen çağrı")
    override fun saveFood(id: String, food: org.bakimgunlugu.core.OwnFood): Unit = error("beklenmeyen çağrı")
    override fun deleteFood(id: String): Unit = error("beklenmeyen çağrı")
    override fun recipes(): List<org.bakimgunlugu.core.Recipe> = error("beklenmeyen çağrı")
    override fun news(): org.bakimgunlugu.core.NewsView = error("beklenmeyen çağrı")
    override fun places(kind: org.bakimgunlugu.core.PlaceKind, position: org.bakimgunlugu.core.Position): org.bakimgunlugu.core.PlacesView = error("beklenmeyen çağrı")
    override fun readPhoto(jpeg: ByteArray): PhotoResult = error("beklenmeyen çağrı")
    override fun report(days: Int): Report = error("beklenmeyen çağrı")
    override fun meals(days: Int): MealOutcomes = error("beklenmeyen çağrı")
    /** Öneri isteğe bağlıdır; yokluğu formu etkilemez. */
    override fun frequentMeals(): List<org.bakimgunlugu.core.FrequentMeal> = emptyList()
    override fun saveTarget(target: Target): Unit = error("beklenmeyen çağrı")
    override fun saveGlucose(upload: GlucoseUpload): Unit = error("beklenmeyen çağrı")
    override fun doseSettings(): DoseSettings? = error("beklenmeyen çağrı")
    override fun saveDoseSettings(settings: DoseSettings): Unit = error("beklenmeyen çağrı")
    override fun doseEstimate(): org.bakimgunlugu.core.DoseEstimate = error("beklenmeyen çağrı")
    override fun applyEstimate(changes: org.bakimgunlugu.core.DoseChanges): DoseSettings = error("beklenmeyen çağrı")
    /** Yapay zekasız sunucu gibi. */
    override fun ai() = org.bakimgunlugu.core.AiView("none", on = false, mayChange = true)
    override fun saveAi(on: Boolean): org.bakimgunlugu.core.AiView = error("beklenmeyen çağrı")
    override fun askAiNow(again: Boolean): org.bakimgunlugu.core.AiAnswer = error("beklenmeyen çağrı")
    override fun askAiEstimate(again: Boolean): org.bakimgunlugu.core.AiAnswer = error("beklenmeyen çağrı")
    override fun restoreRatios(): DoseSettings = error("beklenmeyen çağrı")
    override fun now(question: NowQuestion): NowAdvice = error("beklenmeyen çağrı")
    override fun care(): CareView = error("beklenmeyen çağrı")
    override fun countries(): List<Country> = error("beklenmeyen çağrı")
    override fun saveCare(id: String, record: CareRecord): Unit = error("beklenmeyen çağrı")
    override fun deleteCare(id: String): Unit = error("beklenmeyen çağrı")
    override fun saveCard(card: CareCard): Unit = error("beklenmeyen çağrı")
    override fun checkExercise(check: ExerciseCheck): CareAdvice = error("beklenmeyen çağrı")
    override fun moveSupply(id: String, move: org.bakimgunlugu.core.SupplyMove): Unit = error("beklenmeyen çağrı")
    override fun sleep(days: Int): org.bakimgunlugu.core.SleepReport = error("beklenmeyen çağrı")
    override fun saveSleepHours(hours: org.bakimgunlugu.core.SleepHours): Unit = error("beklenmeyen çağrı")
    override fun visit(days: Int): org.bakimgunlugu.core.VisitSummary = error("beklenmeyen çağrı")
    override fun health(): HealthView = error("beklenmeyen çağrı")
    override fun saveDocument(id: String, document: DocumentInput): Unit = error("beklenmeyen çağrı")
    override fun deleteDocument(id: String): Unit = error("beklenmeyen çağrı")
    override fun saveFile(document: String, id: String, type: String, bytes: ByteArray): Unit = error("beklenmeyen çağrı")
    override fun file(document: String, id: String): ByteArray = error("beklenmeyen çağrı")
    override fun deleteFile(document: String, id: String): Unit = error("beklenmeyen çağrı")
    override fun saveMeasure(id: String, measure: MeasureInput): Unit = error("beklenmeyen çağrı")
    override fun deleteMeasure(id: String): Unit = error("beklenmeyen çağrı")
    override fun importHealth(data: HealthImport): Unit = error("beklenmeyen çağrı")
    override fun deleteImported(source: String): Unit = error("beklenmeyen çağrı")
    /** Uzman görüşmesi kapalı sunucu gibi. */
    override fun appointments() = org.bakimgunlugu.core.AppointmentsView(enabled = false)
    override fun professionals(visit: String): List<org.bakimgunlugu.core.Professional> = error("beklenmeyen çağrı")
    override fun previewSharing(sharing: org.bakimgunlugu.core.SharingInput): org.bakimgunlugu.core.SharedRecords = error("beklenmeyen çağrı")
    override fun book(id: String, booking: org.bakimgunlugu.core.Booking): Unit = error("beklenmeyen çağrı")
    override fun cancelAppointment(id: String): Unit = error("beklenmeyen çağrı")
    override fun share(id: String, sharing: org.bakimgunlugu.core.SharingInput): Unit = error("beklenmeyen çağrı")
    override fun stopSharing(id: String): Unit = error("beklenmeyen çağrı")
    override fun sharedRecords(id: String): org.bakimgunlugu.core.SharedRecords = error("beklenmeyen çağrı")
    override fun joinCall(id: String): org.bakimgunlugu.core.CallPage = error("beklenmeyen çağrı")
    override fun savePumpEvents(events: PumpEvents): Unit = error("beklenmeyen çağrı")
    override fun join(invite: String, password: String): String = error("beklenmeyen çağrı")
    /** Örnek kip ve eski sunucu gibi: kısıtlama yok. */
    override fun me(): Me? = null
    override fun tasks(): TasksView = TasksView("2026-12-23T14:00:00+03:00", emptyList(), emptyList())
    override fun attention(): org.bakimgunlugu.core.AttentionView = org.bakimgunlugu.core.AttentionView("2026-12-23T14:00:00+03:00")
    override fun tell(kind: org.bakimgunlugu.core.AttentionKind): Unit = error("beklenmeyen çağrı")
    override fun withdrawAttention(): Unit = error("beklenmeyen çağrı")
    override fun createTask(id: String, task: TaskInput): Unit = error("beklenmeyen çağrı")
    override fun readTask(id: String): Unit = error("beklenmeyen çağrı")
    override fun actOnTask(id: String, request: String, action: TaskAction): Unit = error("beklenmeyen çağrı")
    override fun members(): MembersView = error("beklenmeyen çağrı")
    override fun previewMember(input: MemberInput): SharePreview = error("beklenmeyen çağrı")
    override fun saveMember(id: String, input: MemberInput): Unit = error("beklenmeyen çağrı")
    override fun inviteMember(id: String): Invite = error("beklenmeyen çağrı")
    override fun withdrawMember(id: String): Unit = error("beklenmeyen çağrı")
    override fun nameOwner(name: String): Unit = error("beklenmeyen çağrı")
    override fun accessHistory(): AccessHistory = error("beklenmeyen çağrı")
}

/** Sözleşmenin beklenen çıktısı. */
fun expected(date: String) = parseDay(File("../../contract/expected/day-$date.json").readText())

/** "+" düğmesiyle açılan menüden kayıt türü seçer. */
internal fun ComposeTestRule.add(kind: String) {
    onNodeWithContentDescription("Kayıt ekle").performClick()
    waitForIdle()
    onNode(hasText(kind) and hasClickAction() and hasAnyAncestor(hasAnyDescendant(hasText("Ne eklenecek?")))).performClick()
    waitForIdle()
}
