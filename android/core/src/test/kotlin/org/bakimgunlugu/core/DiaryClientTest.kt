package org.bakimgunlugu.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Arka uçtaki PhoneConnection ve Security gibi davranan sahte HTTPS sunucusu. */
class DiaryClientTest {
    private val requests = mutableListOf<String>()
    private var reply: (HttpExchange, String) -> Pair<Int, String> = { _, _ -> 204 to "" }
    private val folder = Files.createTempDirectory("gunluk")
    private val store = certificate(folder)
    private val server = HttpsServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "deneme-sifre".toCharArray()) }
        httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) })
        createContext("/api/v1/") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            val path = exchange.requestURI.toString().removePrefix("/api/v1/")
            requests += "${exchange.requestMethod} $path $body".trim()
            val (status, text) = reply(exchange, path)
            val bytes = text.toByteArray()
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
            exchange.close()
        }
        start()
    }
    private val code = serverCode(store.getCertificate("t").encoded)
    private val address = "127.0.0.1:${server.address.port}"

    @AfterTest fun stop() {
        server.stop(0)
        folder.toFile().deleteRecursively()
    }

    private fun signedInServer() {
        reply = { exchange, path ->
            val cookies = exchange.requestHeaders.getFirst("Cookie").orEmpty()
            when {
                path == "session" && exchange.requestMethod == "GET" -> {
                    exchange.responseHeaders.add("Set-Cookie", "XSRF-TOKEN=belirtec; Path=/; Secure")
                    200 to """{"personal":true,"accountExists":true,"signedIn":false}"""
                }
                exchange.requestMethod != "GET" && exchange.requestHeaders.getFirst("X-XSRF-TOKEN") != "belirtec" -> 403 to ""
                path == "session" -> {
                    exchange.responseHeaders.add("Set-Cookie", "JSESSIONID=oturum; Path=/; Secure; HttpOnly")
                    204 to ""
                }
                "JSESSIONID=oturum" !in cookies || "XSRF-TOKEN=belirtec" !in cookies -> 401 to ""
                exchange.requestMethod == "GET" -> 200 to File("../../contract/expected/day-2026-12-23.json").readText()
                else -> 204 to ""
            }
        }
    }

    @Test fun `giriş yapar, okur ve kayıt gönderir`() {
        signedInServer()
        val diary = DiaryLogin.parse(address, code.chunked(4).joinToString("-").lowercase(), null).makeDiary()
        assertEquals(DiaryProblem.SIGNED_OUT, assertFailsWith<DiaryException> { diary.day("today") }.problem)
        diary.signIn("uzun \"deneme\" şifresi")
        assertEquals("2026-12-23", diary.day("today").day)
        diary.saveEntry("kimlik", Entry("meal", "2026-12-23T08:00:00+03:00", mealName = "Çorba"))
        assertEquals("""PUT entries/kimlik {"type":"meal","effectiveAt":"2026-12-23T08:00:00+03:00","mealName":"Çorba"}""", requests.last())
        diary.setSeparate("a b", "c/d", true)
        assertEquals("PUT insulin/a%20b/separate-from/c%2Fd", requests.last())
        val bolus = PumpEvents.Item("a", "bolus", "2026-12-23T08:00:00Z", deliveredUnits = 1.8)
        diary.savePumpEvents(PumpEvents(PumpEvents.Source("loop", "Nightscout"), "2026-12-22T12:00:00Z", "2026-12-23T12:00:00Z", listOf(bolus)))
        assertEquals(
            """PUT pump-events {"source":{"kind":"loop","name":"Nightscout"},"from":"2026-12-22T12:00:00Z","to":"2026-12-23T12:00:00Z",""" +
                """"events":[{"id":"a","delivery":"bolus","at":"2026-12-23T08:00:00Z","deliveredUnits":1.8}]}""",
            requests.last(),
        )
        diary.signOut()
        assertEquals(DiaryProblem.SIGNED_OUT, assertFailsWith<DiaryException> { diary.day("today") }.problem)
    }

    @Test fun `randevu istekleri doğru adrese gider, eski sunucuda bölüm kapalıdır`() {
        val diary = DiaryLogin.parse(address, code, null).makeDiary()
        reply = { _, _ -> 404 to "" }
        assertEquals(false, diary.appointments().enabled)
        reply = { _, _ -> 200 to "[]" }
        assertEquals(emptyList(), diary.professionals(ONLINE))
        assertTrue(requests.last().startsWith("GET appointments/professionals?type=online"))
        reply = { _, _ -> 204 to "" }
        diary.book("k", Booking("d", ONLINE, "2026-12-30T09:00:00+03:00", informed = true, notEmergency = true, version = "v1"))
        assertEquals("""PUT appointments/k {"professional":"d","visit":"online","startsAt":"2026-12-30T09:00:00+03:00","informed":true,"notEmergency":true,"version":"v1"}""", requests.last())
        diary.share("a/b", SharingInput(listOf("glucose"), 7, "end", true))
        assertEquals("""PUT appointments/a%2Fb/sharing {"parts":["glucose"],"days":7,"keep":"end","consent":true}""", requests.last())
        reply = { _, _ -> 409 to """{"detail":"Bu saat doldu"}""" }
        assertEquals("Randevu alınmadı: Bu saat doldu.", assertFailsWith<DiaryException> { diary.book("k", Booking("d", ONLINE, "x", informed = true, notEmergency = true, version = "v1")) }.message)
        reply = { _, _ -> 500 to "" }
        assertTrue("görüyor olabilir" in assertFailsWith<DiaryException> { diary.stopSharing("k") }.message)
        reply = { _, _ -> 200 to """{"sample":false,"url":"wss://g.example","ticket":"b","endsAt":"2026-12-30T09:30:00+03:00"}""" }
        val page = diary.joinCall("k")
        assertEquals("https://$address/gorusme.html", page.address)
        assertEquals(false, page.knows(ByteArray(3)))
    }

    @Test fun `belge dosyasını kendi türüyle gönderir ve baytlarını bozmadan okur`() {
        val diary = DiaryLogin.parse(address, code, null).makeDiary()
        var type: String? = null
        reply = { exchange, _ -> type = exchange.requestHeaders.getFirst("Content-Type"); 204 to "" }
        diary.saveFile("belge", "dosya", PDF, "%PDF-1".toByteArray())
        assertEquals("PUT health/documents/belge/files/dosya %PDF-1", requests.last())
        assertEquals(PDF, type)
        diary.deleteImported("Apple Sağlık")
        assertEquals("DELETE health/imports?source=Apple%20Sa%C4%9Fl%C4%B1k", requests.last())
        reply = { _, _ -> 200 to "\u0000ÿ" }
        assertEquals("\u0000ÿ", diary.file("belge", "dosya").decodeToString())
        reply = { _, _ -> 413 to """{"detail":"Dosya en çok 15 MB olabilir"}""" }
        assertEquals("Belge kaydedildi, dosya yüklenemedi: Dosya en çok 15 MB olabilir.", assertFailsWith<DiaryException> { diary.saveFile("b", "d", JPEG, ByteArray(1)) }.message)
        reply = { _, _ -> 404 to "" }
        assertTrue("eski sürüm" in assertFailsWith<DiaryException> { diary.health() }.message)
    }

    @Test fun `her istek günlüğünü söyler, günlük değişince aynı oturum sürer`() {
        val asked = mutableListOf<Pair<String, String?>>()
        reply = { exchange, path ->
            asked += path to exchange.requestHeaders.getFirst("Diary-Id")
            when {
                path == "session" && exchange.requestMethod == "GET" -> 200 to """{"personal":true,"accountExists":true,"signedIn":true,"manyDiaries":true,"consent":{"version":"v1","controller":"Ali","place":"Paris"}}"""
                path == "session" -> { exchange.responseHeaders.add("Set-Cookie", "JSESSIONID=oturum; Path=/; Secure; HttpOnly"); 204 to "" }
                "JSESSIONID=oturum" !in exchange.requestHeaders.getFirst("Cookie").orEmpty() -> 401 to ""
                path == "account" -> 200 to """{"login":"teyze","name":"Teyze","mayCreate":false,"operator":false,"diaries":[{"id":"a","person":"Ece","role":"Refakatçi","owner":false}]}"""
                else -> 204 to ""
            }
        }
        val account = DiaryLogin(address, code, name = "teyze", many = true).makeDiary()
        account.signIn("uzun bir şifre 1")
        assertEquals(listOf("Ece"), account.account().diaries.map { it.person })
        assertTrue(asked.all { it.second == null })
        account.open("a").saveEntry("k", Entry("meal", "2026-12-23T08:00:00+03:00"))
        account.open("b").deleteEntry("k")
        assertEquals(listOf<Pair<String, String?>>("entries/k" to "a", "entries/k" to "b"), asked.takeLast(2))
        DiaryLogin(address, code, name = "teyze", many = true, diary = "b").makeDiary().let { diary ->
            assertEquals(null, diary.me())
            assertEquals("v1", diary.consent?.version)
            assertEquals("session" to "b", asked.last())
        }
    }

    @Test fun `davet bağlantısı adresi ve kodları taşır, bozuk olan açılmaz`() {
        val home = InviteLink("192.168.1.20:8443", "ABCDEFGHJKLMNP23", "ABCD-1234")
        assertEquals("https://192.168.1.20:8443/#davet=ABCD-1234&kod=ABCDEFGHJKLMNP23", home.web)
        assertEquals(home, InviteLink.parse(home.web))
        val cloud = InviteLink("gunluk.example.com:443", "", "A B/ç")
        assertEquals("https://gunluk.example.com/#davet=A%20B%2F%C3%A7", cloud.web)
        assertEquals(cloud, InviteLink.parse(" ${cloud.web} "))
        assertEquals(home, InviteLink.parse("bakimgunlugu://davet?sunucu=192.168.1.20%3A8443&davet=ABCD-1234&kod=ABCDEFGHJKLMNP23"))
        listOf("ABCD-1234", "http://x.example/#davet=A", "https://x.example/", "https://x.example/#davet=", "https://x.example/#davet=%E0%", "bakimgunlugu://davet?davet=A", "https://a@x.example/#davet=A")
            .forEach { assertEquals(null, InviteLink.parse(it), it) }
    }

    @Test fun `davetle katılır, sonraki girişi adıyla yapar`() {
        var signedIn = false
        reply = { exchange, path ->
            when {
                path == "session" && exchange.requestMethod == "GET" -> 200 to """{"personal":true,"accountExists":true,"signedIn":$signedIn""" +
                    (if (signedIn) ""","me":{"id":"x","name":"Teyze","roleName":"Geçici refakatçi","owner":false,"permissions":["glucose"],"until":"2027-03-05T09:30:00+03:00"}}""" else "}")
                path == "join" -> 204.also { signedIn = true } to ""
                path == "session" -> 403 to """{"detail":"Ad veya şifre yanlış"}"""
                path == "tasks" -> 404 to """{"detail":"Yok"}"""
                path.endsWith("/invite") -> 200 to """{"code":"ABCD-EFGH","validUntil":"2027-03-07T09:30:00+03:00"}"""
                path == "members/k" && exchange.requestMethod == "DELETE" -> 403 to """{"detail":"Bu bölüm sizinle paylaşılmıyor"}"""
                else -> 204 to ""
            }
        }
        val diary = DiaryLogin(address, code).makeDiary()
        assertEquals("Teyze", diary.join("abcd", "uzun bir şifre 1"))
        assertTrue("""POST join {"code":"abcd","password":"uzun bir şifre 1"}""" in requests)
        assertEquals(listOf("glucose"), diary.me()!!.permissions)
        assertEquals(DiaryProblem.WRONG_PASSWORD, assertFailsWith<DiaryException> { diary.signIn("yanlış") }.problem)
        assertEquals("""POST session {"password":"yanlış","name":"Teyze"}""", requests.last())
        diary.actOnTask("g", "i", TaskAction("take", 1))
        assertEquals("""PUT tasks/g/actions/i {"action":"take","version":1}""", requests.last())
        assertEquals("ABCD-EFGH", diary.inviteMember("k").code)
        assertTrue("eski sürüm" in assertFailsWith<DiaryException> { diary.tasks() }.message)
        assertEquals("Bu bölüm sizinle paylaşılmıyor.", assertFailsWith<DiaryException> { diary.withdrawMember("k") }.message)
        signedIn = false
        assertEquals(DiaryProblem.SIGNED_OUT, assertFailsWith<DiaryException> { diary.me() }.problem)
    }

    @Test fun `yiyecek tablosunu okur, fotoğrafı JPEG olarak gönderir`() {
        var type: String? = null
        reply = { exchange, path ->
            type = exchange.requestHeaders.getFirst("Content-Type")
            if (path == "foods") 200 to """{"photo":"claude","weighedMargin":0.15,"photoMargin":0.35,"foods":[]}"""
            else 200 to """{"test":false,"items":[{"name":"Pilav","grams":150.0,"carbsPer100g":28.0,"margin":0.3}]}"""
        }
        val diary = DiaryLogin(address, code).makeDiary()
        assertEquals(PhotoService.CLAUDE, diary.foods().photo)
        assertEquals(PhotoResult(false, listOf(PhotoItem(null, "Pilav", 150.0, 28.0, 0.3))), diary.readPhoto("foto".toByteArray()))
        assertEquals("image/jpeg", type)
        assertEquals("POST meal-photo foto", requests.last())
        reply = { _, _ -> 503 to """{"detail":"Fotoğraf incelenemedi"}""" }
        assertTrue("listeden seçin" in assertFailsWith<DiaryException> { diary.readPhoto(ByteArray(3)) }.message)
    }

    @Test fun `bakım bölümünü okur ve gönderir`() {
        signedInServer()
        val session = reply
        reply = { exchange, path ->
            when (path) {
                "care" -> 200 to File("../../contract/expected/care.json").readText()
                "care/exercise-check" -> 200 to """{"level":"stop","title":"Başlamayın","steps":["Bekleyin"]}"""
                else -> session(exchange, path)
            }
        }
        val diary = DiaryLogin.parse(address, code, null).makeDiary()
        diary.signIn("gizli")
        assertEquals("2026-12-23T14:00:00+03:00", diary.care().now)
        diary.saveCare("kimlik", CareRecord("ketone", "2026-12-23T08:00:00+03:00", ketoneMmolL = 0.8))
        assertEquals("""PUT care/records/kimlik {"kind":"ketone","at":"2026-12-23T08:00:00+03:00","ketoneMmolL":0.8}""", requests.last())
        diary.saveCard(CareCard(name = "Örnek"))
        assertEquals("""PUT care/card {"name":"Örnek"}""", requests.last())
        diary.deleteCare("kimlik")
        assertEquals("DELETE care/records/kimlik", requests.last())
        assertEquals("stop", diary.checkExercise(ExerciseCheck(80, null, falling = true, severeLow = false, loop = false)).level)
        assertEquals("""POST care/exercise-check {"glucoseMgDl":80,"falling":true,"severeLow":false,"loop":false}""", requests.last())
    }

    @Test fun `kod uyuşmazsa sunucuya hiçbir şey gönderilmez`() {
        signedInServer()
        val wrong = (if (code[0] == 'A') "B" else "A") + code.drop(1)
        val error = assertFailsWith<DiaryException> { DiaryLogin.parse(address, wrong, null).makeDiary().signIn("gizli") }
        assertTrue("Şifreniz gönderilmedi" in error.message)
        assertEquals(emptyList(), requests.toList())
    }

    @Test fun `kod boşsa yalnız güvenilen sertifikaya bağlanır`() {
        signedInServer()
        fun signIn(host: String) = DiaryLogin.parse("$host:${server.address.port}", "", null).makeDiary().signIn("gizli")
        val error = assertFailsWith<DiaryException> { signIn("127.0.0.1") }
        assertTrue("güvenlik kodunu da yazın" in error.message)
        assertEquals(emptyList(), requests.toList())

        val usual = HttpsURLConnection.getDefaultSSLSocketFactory()
        val authority = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(KeyStore.getInstance("PKCS12").apply { load(null); setCertificateEntry("t", store.getCertificate("t")) }) }
        HttpsURLConnection.setDefaultSSLSocketFactory(SSLContext.getInstance("TLS").apply { init(null, authority.trustManagers, null) }.socketFactory)
        try {
            // Sertifika 127.0.0.1 için yazılmıştır; aynı sunucunun başka adı kabul edilmez.
            assertTrue("doğrulanamadı" in assertFailsWith<DiaryException> { signIn("localhost") }.message)
            assertEquals(emptyList(), requests.toList())
            signIn("127.0.0.1")
            assertEquals("""POST session {"password":"gizli"}""", requests.last())
        } finally {
            HttpsURLConnection.setDefaultSSLSocketFactory(usual)
        }
        server.stop(0)
        assertTrue("internet bağlantınızı" in assertFailsWith<DiaryException> { signIn("127.0.0.1") }.message)
    }

    @Test fun `hatalar anlaşılır iletiye çevrilir`() {
        val diary = DiaryClient("https://$address", code)
        fun failure(status: Int, body: String, call: (Diary) -> Unit): DiaryException {
            reply = { exchange, _ -> if (exchange.requestMethod == "GET") 200 to """{"personal":true,"accountExists":true}""" else status to body }
            return assertFailsWith<DiaryException> { call(diary) }
        }
        val entry = Entry("meal", "2026-12-23T08:00:00+03:00", mealName = "Çorba")
        assertEquals(DiaryProblem.WRONG_PASSWORD, failure(403, """{"detail":"Şifre yanlış"}""") { it.signIn("x") }.problem)
        // Nedeni olmayan 403 şifreyle ilgili değildir; saklanan şifre silinmez.
        assertEquals(DiaryProblem.OTHER, failure(403, """{"error":"Forbidden"}""") { it.signIn("x") }.problem)
        assertEquals("Çok fazla yanlış deneme.", failure(429, """{"detail":"Çok fazla yanlış deneme"}""") { it.signIn("x") }.message)
        assertEquals("Kaydedilmedi: Kayıt zamanı gelecekte olamaz.", failure(400, """{"detail":"Kayıt zamanı gelecekte olamaz"}""") { it.saveEntry("a", entry) }.message)
        assertTrue("iki kez eklenmez" in failure(500, """{"detail":"iç hata"}""") { it.saveEntry("a", entry) }.message)
        reply = { _, _ -> 200 to """{"personal":true,"accountExists":false}""" }
        assertTrue("henüz belirlenmemiş" in assertFailsWith<DiaryException> { diary.signIn("x") }.message)
        reply = { _, _ -> 200 to """{"personal":false,"accountExists":false}""" }
        assertTrue("örnek veri" in assertFailsWith<DiaryException> { diary.signIn("x") }.message)
        server.stop(0)
        assertTrue("ulaşılamadı" in assertFailsWith<DiaryException> { diary.day("today") }.message)
    }

    @Test fun `adres ve kod denetlenir`() {
        assertEquals("192.168.1.20:8443", DiaryLogin.parse(" https://192.168.1.20/ ", code, null).address)
        assertEquals("ev.local:9000", DiaryLogin.parse("ev.local:9000", code, null).address)
        listOf("", "http://192.168.1.20", "a b", "ad@192.168.1.20", "192.168.1.20/yol").forEach {
            assertFailsWith<DiaryException>(it) { DiaryLogin.parse(it, code, null) }
        }
        assertEquals(DiaryLogin("gunluk.example.com:443", ""), DiaryLogin.parse("https://gunluk.example.com", " ", null))
        listOf("ABCD", code + "A", "1".repeat(16)).forEach { assertFailsWith<DiaryException>(it) { DiaryLogin.parse(address, it, null) } }
    }

    private fun certificate(folder: Path): KeyStore {
        val file = folder.resolve("t.p12")
        val keytool = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "t", "-keyalg", "EC",
            "-groupname", "secp256r1", "-dname", "CN=deneme", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12", "-keystore", "$file", "-storepass", "deneme-sifre",
        ).redirectErrorStream(true).start()
        val output = keytool.inputStream.readBytes().decodeToString()
        check(keytool.waitFor() == 0) { output }
        return KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, "deneme-sifre".toCharArray()) } }
    }

    /** Yavaş yorum beklenirken doz rakamının denetimi gecikmez. */
    @Test fun `yapay zeka yorumu diğer istekleri bekletmez`() {
        server.stop(0)
        val slow = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val release = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        slow.executor = Executors.newCachedThreadPool()
        slow.createContext("/api/v1/") { exchange ->
            val text = if (exchange.requestURI.path.endsWith("/now/ai")) {
                assertEquals("again=true", exchange.requestURI.query)
                waiting.countDown()
                release.await(20, TimeUnit.SECONDS)
                """{"by":"ai","test":false,"summary":"Yorum","points":[],"proposals":[]}"""
            } else """{"service":"claude","on":true,"mayChange":true,"consent":[]}"""
            exchange.sendResponseHeaders(200, text.length.toLong())
            exchange.responseBody.use { it.write(text.toByteArray()) }
        }
        slow.start()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val diary = DiaryClient("http://127.0.0.1:${slow.address.port}")
            val comment = pool.submit<AiAnswer> { diary.askAiNow(again = true) }
            assertTrue(waiting.await(10, TimeUnit.SECONDS))
            assertTrue(diary.ai().on)
            assertTrue(!comment.isDone)
            release.countDown()
            assertEquals("Yorum", comment.get(10, TimeUnit.SECONDS).summary)
        } finally {
            release.countDown()
            pool.shutdownNow()
            slow.stop(0)
            (slow.executor as java.util.concurrent.ExecutorService).shutdownNow()
        }
    }
}
