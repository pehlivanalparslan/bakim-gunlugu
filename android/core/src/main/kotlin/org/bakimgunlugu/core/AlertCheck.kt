package org.bakimgunlugu.core

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/** Kişinin deneme uyarısı için verdiği yanıt; uygulama sesi kendisi duyamaz. */
enum class Heard(val label: String) {
    SOUND("Sesini duydum"), VIBRATION("Yalnız titreşimi fark ettim"), SEEN("Yalnız ekranda gördüm"), NOTHING("Gelmedi")
}

/**
 * Telefon kilitliyken yapılan uyarı denemesi. [system] ve [output] denemenin yapıldığı Android sürümü ve ses çıkışıdır; değişince
 * deneme yinelenir. Zamanlar epoch milisaniyedir.
 */
@Serializable
data class AlertTrial(val startedAt: Long, val system: String, val output: String, val shownAt: Long? = null, val locked: Boolean = false, val heard: Heard? = null)

enum class TestState { NEVER, WAITING, ASK, PASSED, FAILED, REPEAT }

data class TestResult(val state: TestState, val text: String)

private val giveUp = Duration.ofMinutes(5)
/** FDA, telefon uyarılarının en az ayda bir, sistem güncellemesinden ve kulaklık gibi aksesuar bağlandıktan sonra denenmesini önerir. */
private val repeatAfter = Duration.ofDays(30)

/** Yalnız kişi, kilitli telefonda gelen denemenin sesini duyduğunu söylediyse ve o günden beri bir şey değişmediyse PASSED olur. */
fun alertTestResult(test: AlertTrial?, system: String, output: String, now: Instant): TestResult {
    if (test == null) return TestResult(TestState.NEVER, "Henüz denenmedi. Uyarının gerçekten duyulduğu bilinmiyor.")
    val age = Duration.between(Instant.ofEpochMilli(test.startedAt), now)
    val shown = test.shownAt
    if (shown == null) return if (age < giveUp && !age.isNegative) TestResult(TestState.WAITING, "Telefonu şimdi kilitleyin. Deneme uyarısı birkaç saniye içinde gelecek.")
        else TestResult(TestState.FAILED, "Deneme uyarısı gelmedi. Bildirim iznini ve pil kısıtlamasını kontrol edip yeniden deneyin.")
    return when (test.heard) {
        null -> TestResult(TestState.ASK, "Deneme uyarısı gönderildi. Nasıl fark ettiniz?")
        Heard.NOTHING -> TestResult(TestState.FAILED, "Son denemede uyarı fark edilmedi. Aşağıdaki ayarları kontrol edip yeniden deneyin.")
        Heard.SEEN -> TestResult(TestState.FAILED, "Son denemede ses duyulmadı. Alarm sesini ve Rahatsız Etmeyin ayarını kontrol edip yeniden deneyin.")
        Heard.SOUND, Heard.VIBRATION -> when {
            !test.locked -> TestResult(TestState.REPEAT, "Uyarı ekran açıkken fark edildi. Telefon kilitliyken de deneyin.")
            test.system != system -> TestResult(TestState.REPEAT, "Telefonun yazılımı son denemeden sonra değişti. Yeniden deneyin.")
            test.output != output -> TestResult(TestState.REPEAT, "Son deneme başka ses çıkışıyla yapıldı (${test.output}). Şu an: $output. Yeniden deneyin.")
            age >= repeatAfter || age.isNegative -> TestResult(TestState.REPEAT, "Son denemenin üzerinden 30 gün geçti. Yeniden deneyin.")
            test.heard == Heard.VIBRATION -> TestResult(TestState.REPEAT, "Son denemede yalnız titreşim fark edildi. Uykuda uyandırmayabilir; alarm sesini açıp yeniden deneyin.")
            else -> TestResult(TestState.PASSED, "Son denemede sesi duyduğunuzu yazdınız. Bu yalnız o deneme için geçerlidir; her uyarının duyulacağını garanti etmez.")
        }
    }
}
