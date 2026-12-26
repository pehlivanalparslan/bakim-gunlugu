package org.bakimgunlugu.app

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.time.Instant
import java.time.LocalTime
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.AlertProfile
import org.bakimgunlugu.core.AlertProfiles
import org.bakimgunlugu.core.AlertSettings
import org.bakimgunlugu.core.AttentionKind
import org.bakimgunlugu.core.AttentionView
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.LoopStatus
import org.bakimgunlugu.core.LoopStatusSource
import org.bakimgunlugu.core.ProfileHours
import org.bakimgunlugu.core.formatIso
import org.bakimgunlugu.core.DexcomLogin
import org.bakimgunlugu.core.DexcomRegion
import org.bakimgunlugu.core.GlucoseReading
import org.bakimgunlugu.core.GlucoseSource
import org.bakimgunlugu.core.LibreLogin
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SourceError
import org.bakimgunlugu.core.SourceException
import org.bakimgunlugu.core.SourceLogin
import org.bakimgunlugu.core.Trend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val login = DexcomLogin("ornek", "dogru", DexcomRegion.OUTSIDE_US)
private fun reading(minutesAgo: Long, mgdl: Int = 142) = GlucoseReading(Instant.now().minusSeconds(minutesAgo * 60), mgdl, Trend.SLIGHT_UP)

/** Hizmet, çalar saat, bildirim ve bileşen; veriler üretilmiştir. Gerçek telefonun uyku davranışı burada sınanmaz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveUpdatesTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store by lazy { CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
    private var asked = 0
    private var reply: () -> List<GlucoseReading> = { listOf(reading(0)) }

    private val realStore = LiveUpdates.openStore
    private val realSource = LiveUpdates.makeSource
    private val realDiaries = Attentions.openStore
    private val realDiary = Attentions.makeDiary

    @Before fun setUp() {
        LiveUpdates.openStore = { store }
        LiveUpdates.makeSource = { object : GlucoseSource { override fun readings(minutes: Int): List<GlucoseReading> { asked++; return reply() } } }
        LiveUpdates.io = Dispatchers.Unconfined
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun tearDown() {
        LiveUpdates.openStore = realStore
        LiveUpdates.makeSource = realSource
        Attentions.openStore = realDiaries
        Attentions.makeDiary = realDiary
        LiveUpdates.io = Dispatchers.IO
    }

    private fun turnOn(last: GlucoseReading?) {
        store.save(SavedSource(login, last = last))
        LiveUpdates.setOn(app, true)
    }

    private fun run() = Robolectric.buildService(LiveService::class.java).create().startCommand(0, 1)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private fun notification(id: Int = NOTIFICATION_ID): Notification? = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(id)
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val secondsToAlarm get() = (alarms.scheduledAlarms.single().triggerAtMs - android.os.SystemClock.elapsedRealtime()) / 1000

    @Test fun `yeni ölçümü kendiliğinden alır ve bir sonrakine uyanır`() {
        turnOn(reading(6, 120))
        assertEquals(LiveService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        val service = run()
        assertEquals(1, asked)
        assertEquals("142 mg/dL ↗", notification()!!.title)
        assertEquals(142, store.load()!!.last!!.mgdl)
        assertTrue(secondsToAlarm in 310..315)

        // Çalar saat çalınca, uygulama açılmadan sıradaki ölçüm gelir.
        store.save(SavedSource(login, last = reading(6)))
        reply = { listOf(reading(0, 155)) }
        AlarmReceiver().onReceive(app, Intent())
        assertEquals("155 mg/dL ↗", notification()!!.title)
        assertEquals(2, asked)
        service.destroy()
    }

    @Test fun `bildirim kilit ekranında görünür, öne çıkar ve yaşını sayar`() {
        val last = reading(2)
        turnOn(last)
        val service = run()
        // Taze ölçüm için kaynağa yeniden sorulmaz.
        assertEquals(0, asked)
        val shown = notification()!!
        assertEquals(Notification.VISIBILITY_PUBLIC, shown.visibility)
        assertEquals(last.time.toEpochMilli(), shown.`when`)
        assertTrue(shown.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(shown.extras.getBoolean("android.requestPromotedOngoing"))
        assertTrue(shown.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(shown.channelId)
        assertNull(channel.sound)
        shown.smallIcon.loadDrawable(app)!!.let { icon ->
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, 96, 96)
            Canvas(bitmap).apply { drawColor(android.graphics.Color.DKGRAY) }.let(icon::draw)
            save(bitmap, "bildirim-simgesi.png")
        }
        service.destroy()
    }

    @Test fun `bağlantı yoksa son ölçüm kalır, 15 dakikada eskir`() {
        reply = { throw SourceException(SourceError.OFFLINE) }
        turnOn(reading(8))
        val service = run()
        assertEquals("142 mg/dL ↗", notification()!!.title)
        assertTrue(secondsToAlarm in 25..30)
        store.save(SavedSource(login, last = reading(16)))
        AlarmReceiver().onReceive(app, Intent())
        assertEquals("Güncel değil", notification()!!.title)
        service.destroy()
    }

    @Test fun `reddedilen giriş bir daha denenmez`() {
        reply = { throw SourceException(SourceError.BAD_LOGIN) }
        turnOn(reading(8))
        val service = run()
        assertEquals(1, asked)
        assertEquals(SourceError.BAD_LOGIN, store.load()!!.rejected)
        assertEquals("Bağlantı gerekli", notification(SIGN_IN_ID)!!.title)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        service.destroy()
        LiveUpdates.sync(app)
        assertEquals(1, asked)
    }

    @Test fun `kapatılınca ve çıkışta durur`() {
        turnOn(reading(2))
        val service = run()
        assertNotNull(notification())
        LiveUpdates.setOn(app, false)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(notification())
        service.destroy()
        shadowOf(app).clearStartedServices()
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun `telefon açılınca kendiliğinden başlar`() {
        turnOn(reading(2))
        shadowOf(app).clearStartedServices()
        BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(LiveService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }

    private fun falling(vararg values: Int) = values.mapIndexed { i, v -> reading((values.size - 1 - i) * 5L, v) }
    private val glucoseAlert get() = notification(GLUCOSE_ALERT_ID)

    @Test fun `düşerken ve düşükken uyarır, düzelince bildirimi kaldırır`() {
        reply = { falling(120, 110, 100) }
        turnOn(reading(6, 110))
        Alerts.setOn(app, true)
        val service = run()
        assertEquals("Şeker düşüyor: 100 mg/dL", glucoseAlert!!.title)
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(glucoseAlert!!.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(android.media.AudioAttributes.USAGE_ALARM, channel.audioAttributes.usage)

        fun next(vararg values: Int) {
            store.save(SavedSource(login, last = reading(6)))
            reply = { falling(*values) }
            AlarmReceiver().onReceive(app, Intent())
        }
        next(100, 85, 65)
        assertEquals("Şeker düşük: 65 mg/dL", glucoseAlert!!.title)
        val first = glucoseAlert
        // Aynı durum 15 dakika dolmadan yeniden çalmaz.
        next(85, 65, 64)
        assertTrue(first === glucoseAlert)

        // Susturulan düşük sessiz kalır, çok düşük beklemez.
        glucoseAlert!!.actions.single { "sustur" in it.title }.actionIntent.send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(glucoseAlert)
        next(65, 64, 63)
        assertNull(glucoseAlert)
        next(64, 60, 50)
        assertEquals("Çok düşük: 50 mg/dL", glucoseAlert!!.title)
        next(80, 100, 115)
        assertNull(glucoseAlert)
        service.destroy()
    }

    @Test fun `şeker verildi düğmesi 15 dakika sayar, sonra yeniden ölçmeyi hatırlatır`() {
        reply = { falling(85, 75, 65) }
        turnOn(reading(6, 85))
        Alerts.setOn(app, true)
        val service = run()
        glucoseAlert!!.actions.single { "Şeker verdim" in it.title }.actionIntent.send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(glucoseAlert)
        val at = Recheck.at(app)!!
        assertTrue(java.time.Duration.between(Instant.now(), at).toMinutes() in 14..15)
        assertTrue(alarms.scheduledAlarms.any { it.type == AlarmManager.RTC_WAKEUP && it.triggerAtMs == at.toEpochMilli() })
        AlarmReceiver().onReceive(app, Intent())
        assertNull(glucoseAlert)

        RecheckReceiver().onReceive(app, Intent())
        assertEquals("15 dakika doldu: yeniden ölçün", notification(RECHECK_ID)!!.title)
        assertNull(Recheck.at(app))
        Recheck.start(app)
        assertNull(notification(RECHECK_ID))
        Recheck.stop(app)
        RecheckReceiver().onReceive(app, Intent())
        assertNull(notification(RECHECK_ID))
        service.destroy()
    }

    @Test fun `spor profilinin düşük sınırı yalnız spor sürerken geçerlidir`() {
        // Profiller gelmeden önce kaydedilen ayar olağan profilin olur.
        app.getSharedPreferences("alerts", 0).edit().putInt("low", 65).putInt("noData", 20).commit()
        assertEquals(AlertSettings(65, 20), Alerts.profiles(app).settings(AlertProfile.DAY))
        val own = Alerts.profiles(app).run { copy(own = own + (AlertProfile.SPORT to AlertSettings(80)), hours = mapOf(AlertProfile.SLEEP to ProfileHours(LocalTime.of(23, 0), LocalTime.of(7, 30)))) }
        Alerts.save(app, own)
        assertEquals(own, Alerts.profiles(app))
        // Saate göre seçim denemeyi etkilemesin.
        Alerts.save(app, own.copy(hours = emptyMap()))
        reply = { falling(78, 78, 78) }
        turnOn(reading(6, 78))
        Alerts.setOn(app, true)
        val service = run()
        assertNull(glucoseAlert)
        val sport = own.copy(hours = emptyMap()).choose(AlertProfile.SPORT, 1, Instant.now())
        Alerts.save(app, sport)
        assertEquals(sport.chosen!!.until.toEpochMilli(), Alerts.profiles(app).chosen!!.until.toEpochMilli())
        LiveUpdates.sync(app)
        service.startCommand(0, 2)
        assertEquals("Şeker düşük: 78 mg/dL", glucoseAlert!!.title)
        assertEquals(65, Alerts.settings(app, Instant.now().plusSeconds(3601)).low)
        service.destroy()
    }

    @Test fun `uzun süren yüksekte ayrı ve sessiz kanaldan uyarır`() {
        Alerts.save(app, AlertProfiles(own = mapOf(AlertProfile.DAY to AlertSettings(high = 250, highMinutes = 60))))
        reply = { falling(*IntArray(13) { 280 }) }
        turnOn(reading(6, 280))
        Alerts.setOn(app, true)
        val service = run()
        val shown = notification(HIGH_ALERT_ID)!!
        assertEquals("Şeker uzun süredir yüksek: 280 mg/dL", shown.title)
        assertNull(glucoseAlert)
        assertEquals(1, shown.actions.size)
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(shown.channelId)
        assertEquals(android.media.AudioAttributes.USAGE_NOTIFICATION, channel.audioAttributes.usage)
        store.save(SavedSource(login, last = reading(6, 280)))
        reply = { falling(200, 190, 180) }
        AlarmReceiver().onReceive(app, Intent())
        assertNull(notification(HIGH_ALERT_ID))
        service.destroy()
    }

    @Test fun `hızlı değişimde ayrı bildirimle uyarır`() {
        Alerts.save(app, AlertProfiles(own = mapOf(AlertProfile.DAY to AlertSettings(fast = 2))))
        assertEquals(2, Alerts.settings(app).fast)
        reply = { falling(150, 162, 174) }
        turnOn(reading(6, 150))
        Alerts.setOn(app, true)
        val service = run()
        assertEquals("Şeker hızlı yükseliyor: 174 mg/dL", notification(CHANGE_ALERT_ID)!!.title)
        assertNull(glucoseAlert)
        store.save(SavedSource(login, last = reading(6, 174)))
        reply = { falling(174, 175, 176) }
        AlarmReceiver().onReceive(app, Intent())
        assertNull(notification(CHANGE_ALERT_ID))
        service.destroy()
    }

    @Test fun `loop değerleri bildirime yazılır, eskiyince kalkar`() {
        var written = Instant.now()
        LiveUpdates.makeSource = {
            object : LoopStatusSource {
                override fun readings(minutes: Int) = reply()
                override fun loopStatus(now: Instant) = LoopStatus(written, false, LoopStatus.Reported(1.5, written), LoopStatus.Reported(20.0, written), null, null)
            }
        }
        turnOn(reading(6, 120))
        val service = run()
        val text = { notification()!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString() }
        assertTrue(text(), "IOB 1,5 ünite · COB 20 g" in text())
        written = Instant.now().minusSeconds(16 * 60)
        store.save(SavedSource(login, last = reading(6)))
        AlarmReceiver().onReceive(app, Intent())
        assertFalse(text(), "IOB" in text())
        service.destroy()
    }

    /** Günlük sunucusu: oturum kapalı başlar, şifreyle açılır. */
    private class Shared(var view: AttentionView, val password: String = "dogru") : FakeDiary() {
        var signIns = 0
        val told = mutableListOf<AttentionKind>()
        private var open = false
        override fun signIn(password: String) {
            signIns++
            if (password != this.password) throw DiaryException(DiaryProblem.WRONG_PASSWORD, "Şifre yanlış.")
            open = true
        }
        private fun check() { if (!open) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") }
        override fun attention(): AttentionView { check(); return view }
        override fun tell(kind: AttentionKind) { check(); told += kind }
    }

    private fun signal(id: String, kind: AttentionKind, mine: Boolean = false) = AttentionView(formatIso(Instant.now()),
        AttentionView.Signal(id, kind, "Teyze", mine, formatIso(Instant.now()), formatIso(Instant.now().plusSeconds(1800))))

    private fun share(diary: Shared, password: String? = "dogru") {
        val diaries = CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        diaries.save(DiaryLogin("ev:8443", "ABCDEFGHJKLMNP23", password, "Baba-${diary.hashCode()}"))
        Attentions.openStore = { diaries }
        Attentions.makeDiary = { diary }
        Attentions.setOn(app, true)
    }

    @Test fun `başkasının haberi bir kez bildirilir, düğmeyle yanıtlanır`() {
        val diary = Shared(signal("a", AttentionKind.HELP))
        share(diary)
        reply = { falling(85, 75, 65) }
        turnOn(reading(6, 85))
        Alerts.setOn(app, true)
        val service = run()
        val shown = notification(ATTENTION_ID)!!
        assertEquals("Teyze bakmanızı istiyor", shown.title)
        AlarmReceiver().onReceive(app, Intent())
        assertTrue(shown === notification(ATTENTION_ID))

        glucoseAlert!!.actions.single { it.title == "Ben ilgileniyorum" }.actionIntent.send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(AttentionKind.HANDLING), diary.told)
        assertEquals("Haber verildi", notification(ATTENTION_ID)!!.title)
        // Haber vermek uyarıyı susturmaz.
        assertNotNull(glucoseAlert)
        diary.view = signal("b", AttentionKind.HANDLING, mine = true)
        AlarmReceiver().onReceive(app, Intent())
        assertEquals("Haber verildi", notification(ATTENTION_ID)!!.title)
        diary.view = AttentionView(formatIso(Instant.now()))
        AlarmReceiver().onReceive(app, Intent())
        assertNull(notification(ATTENTION_ID))
        assertEquals(1, diary.signIns)
        service.destroy()
    }

    @Test fun `yanlış şifre bir kez denenir, verilemeyen haber söylenir`() {
        val diary = Shared(signal("a", AttentionKind.HANDLING), password = "baska")
        share(diary)
        turnOn(reading(6))
        val service = run()
        AlarmReceiver().onReceive(app, Intent())
        assertEquals(1, diary.signIns)
        assertNull(notification(ATTENTION_ID))
        Attentions.tellIntent(app, AttentionKind.HANDLING).send()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("Haber verilemedi", notification(ATTENTION_ID)!!.title)
        assertEquals(1, diary.signIns)
        // Şifre saklanmadıysa arka planda okunmaz ve düğme çıkmaz.
        share(diary, password = null)
        assertFalse(Attentions.isOn(app))
        service.destroy()
    }

    @Test fun `veri kesilince uyarır, kapalıyken uyarmaz`() {
        reply = { throw SourceException(SourceError.OFFLINE) }
        turnOn(reading(31))
        val service = run()
        assertNull(notification(DATA_ALERT_ID))
        Alerts.setOn(app, true)
        AlarmReceiver().onReceive(app, Intent())
        assertEquals("31 dakikadır veri yok", notification(DATA_ALERT_ID)!!.title)
        store.save(SavedSource(login, last = reading(31, 60)))
        LiveUpdates.setOn(app, false)
        assertFalse(Alerts.isOn(app))
        assertNull(notification(DATA_ALERT_ID))
        service.destroy()
    }

    @Test fun `giriş reddedilince uyarıların durduğunu söyler, deneme susturma sunmaz`() {
        reply = { throw SourceException(SourceError.BAD_LOGIN) }
        turnOn(reading(8))
        Alerts.setOn(app, true)
        val service = run()
        assertEquals("Uyarılar çalışmıyor", notification(DATA_ALERT_ID)!!.title)
        Alerts.test(app)
        assertNull(glucoseAlert)
        assertEquals("Deneme uyarısı", notification(TEST_ALERT_ID)!!.title)
        assertNull(notification(TEST_ALERT_ID)!!.actions)
        service.destroy()
    }

    @Test fun `yeniden inen eski ölçüm kesintiyi bitirmez, sonraki kesinti susturmayı beklemez`() {
        val old = reading(40)
        reply = { listOf(old) }
        turnOn(old)
        Alerts.setOn(app, true)
        val service = run()
        val first = notification(DATA_ALERT_ID)!!
        AlarmReceiver().onReceive(app, Intent())
        assertTrue(first === notification(DATA_ALERT_ID))
        // Kesinti sürerken geç gelen 20 dakikalık ölçüm de yeni sayılmaz.
        reply = { listOf(reading(20)) }
        AlarmReceiver().onReceive(app, Intent())
        assertNotNull(notification(DATA_ALERT_ID))
        reply = { listOf(reading(0)) }
        AlarmReceiver().onReceive(app, Intent())
        assertNull(notification(DATA_ALERT_ID))
        store.save(SavedSource(login, last = old))
        reply = { throw SourceException(SourceError.OFFLINE) }
        AlarmReceiver().onReceive(app, Intent())
        assertNotNull(notification(DATA_ALERT_ID))
        service.destroy()
    }

    private fun widget(saved: SavedSource?, on: Boolean = true) = widgetViews(app, saved, on, Instant.now()).apply(app, FrameLayout(app))
    private fun View.text(id: Int) = findViewById<TextView>(id).let { if (it.visibility == View.VISIBLE) it.text.toString() else null }

    @Test fun `bileşen durumları`() {
        val person = LibreLogin("ornek@example.com", "Deniz Örnek", "1", "https://api-eu.libreview.io", "anahtar", "ozet")
        val states = listOf(
            widget(SavedSource(login, last = reading(2))), widget(SavedSource(person, last = reading(2, 401))),
            widget(SavedSource(login, last = reading(20))), widget(SavedSource(login)), widget(null),
            widget(SavedSource(login, last = reading(2)), on = false),
        )
        assertEquals(listOf("142", "YÜKSEK", "Güncel değil", "Veri yok", "Bağlantı gerekli", "Yenileme kapalı"), states.map { it.text(R.id.value) })
        assertEquals("Deniz Örnek", states[1].text(R.id.person))
        assertEquals("", states[2].text(R.id.trend))
        assertTrue(states[0].text(R.id.age)!!.endsWith("önce"))
        assertNull(states[5].text(R.id.age))
        assertFalse("142" in states[5].contentDescription)
        capture(states, "bilesen.png")
    }

    @Test @Config(sdk = [36], qualifiers = "w400dp-h900dp-night-xhdpi")
    fun `koyu bileşen görüntüsü`() =
        capture(listOf(widget(SavedSource(login, last = reading(2))), widget(SavedSource(login, last = reading(20)))), "bilesen-koyu.png")

    @Test fun `eklenen bileşen yenilenir`() {
        val manager = AppWidgetManager.getInstance(app)
        val id = shadowOf(manager).createWidget(GlucoseWidget::class.java, R.layout.widget_glucose)
        assertEquals(id, manager.getAppWidgetIds(ComponentName(app, GlucoseWidget::class.java)).single())
        turnOn(reading(6, 120))
        val service = run()
        assertEquals("142", shadowOf(manager).getViewFor(id).text(R.id.value))
        service.destroy()
    }

    private fun capture(views: List<View>, name: String) {
        val width = 460
        val height = 190
        val bitmap = Bitmap.createBitmap(width + 40, (height + 20) * views.size + 20, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(app.getColor(R.color.segment_track)) }
        views.forEachIndexed { i, view ->
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            canvas.save()
            canvas.translate(20f, 20f + i * (height + 20))
            view.draw(canvas)
            canvas.restore()
        }
        save(bitmap, name)
    }

    private fun save(bitmap: Bitmap, name: String) = File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream()
        .use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
