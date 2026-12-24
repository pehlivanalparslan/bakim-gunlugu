package org.bakimgunlugu.app

import java.io.File
import org.bakimgunlugu.core.CareAdvice
import org.bakimgunlugu.core.CareCard
import org.bakimgunlugu.core.CareRecord
import org.bakimgunlugu.core.CareView
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.DocumentInput
import org.bakimgunlugu.core.HealthImport
import org.bakimgunlugu.core.HealthView
import org.bakimgunlugu.core.MeasureInput
import org.bakimgunlugu.core.Diary
import org.bakimgunlugu.core.DoseSettings
import org.bakimgunlugu.core.Entry
import org.bakimgunlugu.core.ExerciseCheck
import org.bakimgunlugu.core.FoodTable
import org.bakimgunlugu.core.GlucoseUpload
import org.bakimgunlugu.core.MealOutcomes
import org.bakimgunlugu.core.NowAdvice
import org.bakimgunlugu.core.NowQuestion
import org.bakimgunlugu.core.PhotoResult
import org.bakimgunlugu.core.PumpEvents
import org.bakimgunlugu.core.Report
import org.bakimgunlugu.core.Target
import org.bakimgunlugu.core.parseDay

/** Testin kullanmadığı çağrı gelirse test düşer. */
open class FakeDiary : Diary {
    override fun signIn(password: String): Unit = error("beklenmeyen çağrı")
    override fun signOut(): Unit = error("beklenmeyen çağrı")
    override fun day(day: String): DayView = error("beklenmeyen çağrı")
    override fun saveEntry(id: String, entry: Entry): Unit = error("beklenmeyen çağrı")
    override fun deleteEntry(id: String): Unit = error("beklenmeyen çağrı")
    override fun setSeparate(id: String, otherId: String, separate: Boolean): Unit = error("beklenmeyen çağrı")
    override fun foods(): FoodTable = error("beklenmeyen çağrı")
    override fun readPhoto(jpeg: ByteArray): PhotoResult = error("beklenmeyen çağrı")
    override fun report(days: Int): Report = error("beklenmeyen çağrı")
    override fun meals(days: Int): MealOutcomes = error("beklenmeyen çağrı")
    override fun saveTarget(target: Target): Unit = error("beklenmeyen çağrı")
    override fun saveGlucose(upload: GlucoseUpload): Unit = error("beklenmeyen çağrı")
    override fun doseSettings(): DoseSettings? = error("beklenmeyen çağrı")
    override fun saveDoseSettings(settings: DoseSettings): Unit = error("beklenmeyen çağrı")
    override fun now(question: NowQuestion): NowAdvice = error("beklenmeyen çağrı")
    override fun care(): CareView = error("beklenmeyen çağrı")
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
    override fun savePumpEvents(events: PumpEvents): Unit = error("beklenmeyen çağrı")
}

/** Sözleşmenin beklenen çıktısı. */
fun expected(date: String) = parseDay(File("../../contract/expected/day-$date.json").readText())
