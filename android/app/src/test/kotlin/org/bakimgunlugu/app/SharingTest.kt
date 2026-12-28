package org.bakimgunlugu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import java.time.Instant
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import org.bakimgunlugu.core.CareTask
import org.bakimgunlugu.core.DiaryException
import org.bakimgunlugu.core.DiaryLogin
import org.bakimgunlugu.core.DiaryProblem
import org.bakimgunlugu.core.DoseCandidate
import org.bakimgunlugu.core.HistoryLine
import org.bakimgunlugu.core.Invite
import org.bakimgunlugu.core.Me
import org.bakimgunlugu.core.MemberInput
import org.bakimgunlugu.core.MembersView
import org.bakimgunlugu.core.PermissionInfo
import org.bakimgunlugu.core.PreviewLine
import org.bakimgunlugu.core.RoleInfo
import org.bakimgunlugu.core.SavedSource
import org.bakimgunlugu.core.SharePreview
import org.bakimgunlugu.core.TaskAction
import org.bakimgunlugu.core.TaskInput
import org.bakimgunlugu.core.TaskPerson
import org.bakimgunlugu.core.TaskStage
import org.bakimgunlugu.core.TasksView
import org.bakimgunlugu.core.parseCare
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NOW = "2026-12-23T18:30:00+03:00"
private val LOGIN = DiaryLogin("192.168.1.20:8443", "ABCDEFGHJKLMNP23", name = "Teyze")

/** Ayrı hesaplar, izinler ve bakım devri. Kurallar sunucudadır; burada telefonun gösterdiği ve gönderdiği sınanır. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h2600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharingTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val sent = mutableListOf<Any>()
    private var problem: DiaryException? = null
    private var me: Me? = member("glucose", "card", "tasks")
    private var task = CareTask("t1", 1, "insulin", "Öğle dozu", "Yemekten önce", NOW, 3.0, "Anne", listOf("Anne", "Teyze"), "waiting", "Henüz kimse üstlenmedi",
        stages = listOf(TaskStage("read", "Okundu", "waiting", "Henüz kimse açmadı"), TaskStage("confirmed", "Cihaz teyidi", "review", "Teyit yok. Bu miktar insülin toplamına girmedi")),
        actions = listOf("take", "report", "cancel"), history = listOf(HistoryLine(NOW, "Anne", "görevi oluşturdu")))

    private fun member(vararg permissions: String) = Me("x", "Teyze", "Geçici refakatçi", false, permissions.toList(), "2026-12-25T18:30:00+03:00")

    private open inner class Server : FakeDiary() {
        private fun check() = problem?.let { throw it }
        override fun me() = this@SharingTest.me
        override fun signIn(password: String) { sent += "giriş $password" }
        override fun join(invite: String, password: String): String { sent += "katıl $invite $password"; return "Teyze" }
        override fun day(day: String) = expected("2026-12-23").let { view ->
            val hidden = listOf("glucose", "insulin", "meals").filterNot { me?.may(it) ?: true }
            view.copy(hidden = hidden, overview = view.overview?.copy(meals = view.overview?.meals.takeIf { "meals" !in hidden }), events = view.events.filterNot { (it.type == "meal" && "meals" in hidden) || (it.type == "insulin" && "insulin" in hidden) })
        }
        override fun care() = parseCare(File("../../contract/expected/care.json").readText()).copy(hidden = listOf("care", "card").filterNot { me?.may(it) ?: true })
        override fun tasks() = TasksView(NOW, listOf(TaskPerson("owner", "Anne"), TaskPerson("x", "Teyze"), TaskPerson("y", "Öğretmen")), listOf(task))
        override fun readTask(id: String) { sent += "okundu $id" }
        override fun createTask(id: String, task: TaskInput) { sent += task }
        override fun actOnTask(id: String, request: String, action: TaskAction) { sent += request to action; check() }
    }

    private fun start(login: DiaryLogin? = LOGIN, server: FakeDiary = Server()) {
        val store = CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        login?.let(store::save)
        val sample = object : FakeDiary() { override fun day(day: String) = expected("2026-12-23") }
        val diary = DayViewModel(store, sample, makeDiary = { server }, clock = { Instant.parse("2026-12-23T15:30:20Z") }, io = Dispatchers.Unconfined)
        val live = LiveViewModel(CredentialStore(File(folder.root, "source"), SavedSource.serializer()) { error("kullanılmaz") })
        compose.setContent { AppTheme { MainScreen(live, diary) } }
    }

    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).onFirst().assertExists()
    private fun hides(text: String) {
        compose.onAllNodesWithText(text, substring = true).assertCountEquals(0)
        compose.onAllNodesWithContentDescription(text).assertCountEquals(0)
    }
    private fun click(text: String) {
        compose.onNode((hasText(text) or hasContentDescription(text)) and hasClickAction() and hasSetTextAction().not()).performClick()
        compose.waitForIdle()
    }
    private fun type(label: String, text: String) {
        compose.onNode(hasContentDescription(label, substring = true) and hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }
    private fun openTask() {
        click("Bakım")
        click("Kim ilgileniyor?")
        click("Öğle dozu")
    }

    @Test fun `paylaşılmayan veri ve yapılamayacak iş görünmez`() {
        start()
        shows("Sizinle paylaşılmayanlar: insülin kayıtları, öğünler.")
        shows("Teyze olarak girdiniz. Erişiminiz 25 Aralık 18:30 zamanına kadar.")
        listOf("Teyitli insülin", "Rapor", "Kayıt ekle", "Önceki gün", "Şimdi ne yapmalı?", "Paylaşım", "Öğün", "İnsülin").forEach(::hides)
        capture("paylasim-kisitli.png")
        click("Bakım")
        shows("Bakım kayıtları sizinle paylaşılmıyor.")
        shows("Acil çağrı: 112")
        listOf("Yapılacaklar", "Düzenle", "Değişim kaydet").forEach(::hides)
    }

    @Test fun `ekleme menüsü yalnız izin verilen türleri gösterir`() {
        me = member("glucose", "care", "write")
        start()
        compose.onNodeWithContentDescription("Kayıt ekle").performClick()
        compose.waitForIdle()
        shows("Ne eklenecek?")
        listOf("Keton", "İlaç", "HbA1c").forEach(::shows)
        listOf("Öğün", "Uyku", "Not", "Kilo", "Tansiyon").forEach { compose.onAllNodes(hasText(it) and hasClickAction()).assertCountEquals(0) }
        // Günlük bölümü paylaşılmayan kişi de bakım kaydı ekleyebilir.
        compose.onNode(hasText("Keton") and hasClickAction()).performClick()
        compose.waitForIdle()
        shows("Keton ölçümü")
    }

    @Test fun `özel bölümler yalnız sahibine görünür, yazma izni olmayan düzenleyemez`() {
        me = member("glucose", "insulin", "meals", "history", "care", "card")
        start(server = object : Server() { override fun report(days: Int) = throw DiaryException(DiaryProblem.OTHER, "Yok.") })
        click("Bakım")
        shows("Yapılacaklar")
        shows("Hepsi ne zaman biter?")
        listOf("Seyahat ekle", "Notlar ve sorular", "Soru ekle", "Uyku kaydet", "Tıbbi belgeler", "Malzeme ekle", "Düzenle").forEach(::hides)
        click("Rapor")
        shows("Öğünler")
        listOf("Uyku", "Randevu").forEach(::hides)
    }

    @Test fun `kart paylaşımı bitince internetsiz kopya silinir`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val open = OfflineCards.openStore
        OfflineCards.openStore = { CredentialStore(File(folder.root, "card"), org.bakimgunlugu.core.OfflineCard.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") } }
        try {
            val view = Server().care()
            OfflineCards.turnOn(context, "a", view)
            assertTrue(OfflineCards.isOn(context))
            OfflineCards.update(context, "a", view.copy(hidden = listOf("card")))
            assertTrue(!OfflineCards.isOn(context))
            assertNull(OfflineCards.openStore(context).load())
        } finally {
            OfflineCards.openStore = open
        }
    }

    @Test fun `davetli kişi sunucuya ulaşamazken telefondaki kartı açar`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val open = OfflineCards.openStore
        val cards = CredentialStore(File(folder.root, "card"), org.bakimgunlugu.core.OfflineCard.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }
        OfflineCards.openStore = { cards }
        try {
            OfflineCards.turnOn(context, "192.168.1.20:8443 Teyze", Server().care())
            start(server = object : Server() { override fun me(): Me? = throw DiaryException(DiaryProblem.OTHER, "Ulaşılamadı.") })
            click("Bakım")
            shows("İzinleriniz sunucuya ulaşılınca görünecek.")
            click("Acil durum kartını aç")
            shows("Son eşitleme")
        } finally {
            OfflineCards.turnOff(context)
            OfflineCards.openStore = open
        }
    }

    @Test fun `hiç günlük izni olmayan kişiye kayıt yok denmez`() {
        me = member("card", "tasks")
        start(server = object : Server() { override fun day(day: String) = error("istenmemeli") })
        shows("Şeker, insülin ve öğün kayıtları sizinle paylaşılmıyor.")
        shows("Çıkış yap")
        hides("Kayıtlar")
        click("Bakım")
        shows("1 açık görev")
    }

    @Test fun `yanıt kaybolunca aynı kimlikle yeniden gönderir`() {
        start()
        openTask()
        assertEquals(listOf<Any>("okundu t1"), sent)
        shows("Teyit yok. Bu miktar insülin toplamına girmedi")
        capture("gorev.png")
        problem = DiaryException(DiaryProblem.OTHER, "Yanıt alınamadı; işlem kaydedilmiş olabilir.")
        click("Ben ilgileniyorum")
        shows("Yanıt alınamadı")
        problem = null
        click("Ben ilgileniyorum")
        hides("Yanıt alınamadı")
        assertEquals(sent[1], sent[2])
        assertEquals(TaskAction("take", 1), (sent[1] as Pair<*, *>).second)
    }

    @Test fun `başkası üstlendiyse nedenini ve yeni durumu gösterir`() {
        start()
        openTask()
        problem = DiaryException(DiaryProblem.OTHER, "Öğretmen az önce üstlendi.")
        task = task.copy(version = 2, status = "taken", statusText = "Öğretmen ilgileniyor")
        click("Ben ilgileniyorum")
        shows("Öğretmen az önce üstlendi.")
        shows("Öğretmen ilgileniyor")
        problem = null
        click("Görevi devral")
        assertEquals(TaskAction("take", 2, replace = true), (sent.last() as Pair<*, *>).second)
    }

    @Test fun `kısmi dozda bilinmeyen miktar boş gider`() {
        start()
        openTask()
        click("Sonucu bildir")
        click("Bildir")
        shows("Sonucu seçin.")
        click("Kısmen")
        shows("Bildirim insülin toplamını değiştirmez")
        capture("gorev-bildir.png")
        click("Bildir")
        val action = (sent.last() as Pair<*, *>).second as TaskAction
        assertEquals("partial", action.outcome)
        assertNull(action.units)
        shows("Bildirildi.")
    }

    @Test fun `yakındaki doz kaydı kişi seçmeden eşleşmez`() {
        task = task.copy(status = "review", statusText = "Uygulandığı bildirildi, kayıtla teyit edilmedi", actions = listOf("report", "link", "record"),
            candidates = listOf(DoseCandidate("d1", NOW, 3.0, "Pompa", true)))
        start()
        openTask()
        shows("Bildirilen dozla aynı mı?")
        assertEquals(1, sent.size)
        click("Ayrı doz, günlüğe ekle")
        assertEquals(TaskAction("record", 1, separate = true), (sent.last() as Pair<*, *>).second)
        click("Aynı doz, eşleştir")
        assertEquals(TaskAction("link", 1, eventId = "d1"), (sent.last() as Pair<*, *>).second)
    }

    @Test fun `görev kaydetmeden önce kimin göreceğini yazar`() {
        start()
        click("Bakım")
        click("Kim ilgileniyor?")
        click("Görev ekle")
        type("Ne yapılacak?", "Şeker ölç")
        type("Miktar", "2")
        click("Şeker")
        click("Öğretmen")
        shows("Görevi, notu ve yapılan işlemleri görecekler: Anne, Teyze.")
        click("Kaydet")
        assertEquals(TaskInput("glucose", "Şeker ölç", listOf("owner", "x")), sent.last())
        shows("Görev eklendi.")
    }

    @Test fun `davet koduyla katılır, adı saklanır`() {
        start(login = null)
        click("Kişisel günlüğe bağlan")
        click("Adresi kendim yazacağım")
        type("Adres", "192.168.1.20")
        type("Güvenlik kodu", "abcd-efgh-jklm-np23")
        click("Davet kodum var")
        type("Davet kodu", "KODU-KODU")
        type("Yeni şifre (en az", "uzun bir şifre 1")
        type("Yeni şifre, tekrar", "başka")
        capture("katil.png")
        click("Katıl")
        shows("İki şifre aynı değil.")
        assertTrue(sent.isEmpty())
        type("Yeni şifre, tekrar", "uzun bir şifre 1")
        click("Katıl")
        shows("Teyze olarak girdiniz")
        assertEquals(listOf<Any>("katıl KODU-KODU uzun bir şifre 1"), sent)
        val saved = CredentialStore(File(folder.root, "diary"), DiaryLogin.serializer()) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }.load()!!
        assertEquals("Teyze", saved.name)
        assertNull(saved.password)
    }

    @Test fun `erişimi biten kişinin ekranında veri kalmaz`() {
        start(LOGIN.copy(password = "eski şifre"), object : Server() {
            override fun me(): Me? = if (ended) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") else super.me()
            override fun care() = if (ended) throw DiaryException(DiaryProblem.SIGNED_OUT, "Oturum kapandı.") else super.care()
            override fun signIn(password: String) = throw DiaryException(DiaryProblem.WRONG_PASSWORD, "Ad veya şifre yanlış ya da erişiminiz sona erdi.")
        })
        shows("Teyze olarak girdiniz")
        ended = true
        click("Bakım")
        shows("erişiminiz sona erdi")
        hides("Acil çağrı")
        click("Davet kodum var")
        shows("Davet kodu")
    }
    private var ended = false

    @Test fun `kişi önce önizlenir, sonra kaydedilip davet edilir`() {
        me = Me("owner", "Anne", "Günlük sahibi", true, listOf("glucose", "insulin", "meals", "history", "card", "care", "tasks", "write", "dose", "settings", "sharing"))
        val permissions = listOf(PermissionInfo("glucose", "Şeker değerleri", "Bugünün ölçümleri", false), PermissionInfo("card", "Okul kartı", "Kart", false), PermissionInfo("tasks", "Bakım görevleri", "Görevler", true))
        start(LOGIN.copy(name = ""), object : Server() {
            override fun members() = MembersView(NOW, "Anne", listOf(RoleInfo("school", "Okul", 120, 366, listOf("card", "tasks"))), permissions, emptyList())
            override fun previewMember(input: MemberInput) = SharePreview("Önizleme metni", listOf(PreviewLine(false, "Şeker değerleri", "görmez", ""), PreviewLine(true, "Okul kartı", "görür", "Kart")))
            override fun saveMember(id: String, input: MemberInput) { sent += input }
            override fun inviteMember(id: String) = Invite("ABCD-EFGH", "2026-12-25T18:30:00+03:00")
        })
        click("Paylaşım")
        capture("paylasim.png")
        click("Kişi ekle")
        type("Ad (girişte", "Öğretmen")
        click("Önizle")
        shows("Rol seçin.")
        click("Okul")
        capture("paylasim-kisi.png")
        click("Önizle")
        shows("Şeker değerleri: görmez")
        capture("paylasim-onizleme.png")
        assertTrue(sent.isEmpty())
        click("Kaydet ve davet kodu al")
        assertEquals(listOf<Any>(MemberInput("Öğretmen", "school", listOf("card", "tasks"), "2027-04-22T18:30:00+03:00")), sent)
        shows("ABCD-EFGH")
        click("Tamam")
        shows("Kişiler")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/screenshots").apply { mkdirs() }.resolve(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
