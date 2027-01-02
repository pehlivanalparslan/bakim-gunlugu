package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nimbusds.jwt.JWTClaimsSet;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.bakimgunlugu.PersonalServer.Answer;
import org.bakimgunlugu.PersonalServer.Phone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Google, Apple ve e-postayla kayıt, giriş ve bağlama. Sağlayıcılar ve posta sunucusu sahte, kişiler uydurmadır. */
class SignInTest {
    private static final String PASSWORD = PersonalServer.PASSWORD;

    @TempDir
    Path folder;

    @ExtendWith(OutputCaptureExtension.class)
    abstract static class Rules {
        private final FakeSignIn fake = new FakeSignIn();

        abstract PersonalServer start(String... more);

        @AfterEach
        void stop() {
            fake.close();
        }

        private PersonalServer server(String... more) {
            return start(fake.settings(more));
        }

        @Test
        void unconfiguredWaysAreClosed() {
            try (var server = start()) {
                var phone = server.phone();
                assertTrue(phone.get("session").path("signIn").isMissingNode());
                assertEquals(404, phone.send("POST", "people/with/google", challenge("v", false)).status());
                assertEquals(404, phone.send("POST", "people/with/baska", challenge("v", false)).status());
                assertEquals(404, phone.send("POST", "people/email", "{\"email\":\"a@example.org\",\"challenge\":\"" + Proofs.challenge("v") + "\"}").status());
            }
        }

        @Test
        void googleOpensAnInvitedAccountAndSignsIn(CapturedOutput output) {
            try (var server = server()) {
                var operator = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var ways = operator.get("session").get("signIn");
                assertTrue(ways.get("google").asBoolean() && ways.get("apple").asBoolean() && ways.get("email").asBoolean());
                assertFalse(ways.get("open").asBoolean());

                var web = server.phone();
                var ticket = google(web, false, "g-1", "ece.anne@gmail.com", "Ece'nin annesi");
                var seen = web.ok("POST", "people/proof", ticket.body()).json();
                assertFalse(seen.get("signedIn").asBoolean());
                assertEquals("Ece'nin annesi", seen.get("name").asString());
                assertEquals(403, web.send("POST", "people/sign-up", ticket.with("\"name\":\"Anne\"")).status(), "Davetsiz hesap açılmaz");
                var code = familyCode(operator);
                web.ok("POST", "people/sign-up", ticket.with("\"name\":\"Anne\",\"code\":\"" + code + "\""));
                assertEquals(403, web.send("POST", "people/proof", ticket.body()).status(), "Bilet bir kez kullanılır");
                var account = web.get("account");
                assertEquals("ece.anne@gmail.com", account.get("login").asString());
                assertFalse(account.get("password").asBoolean());
                assertEquals("google", account.at("/signIns/0/provider").asString());
                assertEquals(0, account.get("diaries").size(), "Giriş hiçbir günlüğe erişim vermez");
                web.ok("POST", "account/diaries", "{\"name\":\"Ece\"}");

                // Adı ve e-postası değişse de aynı kişidir; başka kimlik aynı e-postayla gelse de değildir.
                var again = server.phone();
                assertTrue(again.ok("POST", "people/proof", google(again, false, "g-1", "yeni@gmail.com", "Başka ad").body()).json().get("signedIn").asBoolean());
                assertEquals("Ece", again.at("account", "/diaries/0/person"));
                var other = server.phone();
                assertFalse(other.ok("POST", "people/proof", google(other, false, "g-2", "ece.anne@gmail.com", "Anne").body()).json().get("signedIn").asBoolean());
                assertEquals(401, other.status("GET", "account"));
                // Şifresi olmayan hesaba şifreyle girilmez.
                assertEquals(403, other.send("POST", "session", "{\"name\":\"ece.anne@gmail.com\",\"password\":\"" + PASSWORD + "\"}").status());
                assertEquals(403, other.send("POST", "session", "{\"name\":\"ece.anne@gmail.com\",\"password\":\"\"}").status());
            }
            assertFalse(output.getAll().contains("ece.anne") || output.getAll().contains("g-1"), "Günlük satırlarında kişisel bilgi olmamalı");
        }

        /** Bilet, doğrulamayı başlatan cihazın gizli değeri olmadan işe yaramaz. */
        @Test
        void stolenOrForcedTicketsDoNotWork() {
            try (var server = server("--sign-up.open=true")) {
                PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var web = server.phone();
                var ticket = google(web, false, "g-1", "a@gmail.com", "A");
                assertEquals(403, server.phone().send("POST", "people/proof", "{\"ticket\":\"" + ticket.ticket + "\",\"verifier\":\"baska\"}").status());
                assertEquals(403, server.phone().send("POST", "people/proof", "{\"ticket\":\"" + ticket.ticket + "\"}").status());
                assertEquals(403, server.phone().send("POST", "people/proof", "{}").status());
                web.ok("POST", "people/proof", ticket.body());

                // Yanıt bir kez kullanılır ve yalnız kendi sağlayıcısına aittir.
                var asked = open(web, "google", "v", false);
                assertEquals("https://gunluk.example/#giris-hata=sure", web.visit("GET", "people/with/apple/return?code=x&state=" + asked.get("state"), null));
                assertEquals("https://gunluk.example/#giris-hata=sure", web.visit("GET", "people/with/google/return?code=x&state=" + asked.get("state"), null));
                assertEquals("https://gunluk.example/#giris-hata=sure", web.visit("GET", "people/with/google/return?code=x&state=uydurma", null));
                asked = open(web, "google", "v", false);
                assertEquals("https://gunluk.example/#giris-hata=iptal", web.visit("GET", "people/with/google/return?error=access_denied&state=" + asked.get("state"), null));
                asked = open(web, "google", "v", true);
                assertEquals("bakimgunlugu://giris?hata=iptal", web.visit("GET", "people/with/google/return?error=access_denied&state=" + asked.get("state"), null));
            }
        }

        @Test
        void providerAnswerIsVerified() {
            try (var server = server("--sign-up.open=true")) {
                PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var web = server.phone();
                var wrong = new HashMap<String, Consumer<JWTClaimsSet.Builder>>();
                wrong.put("başka uygulama", c -> c.audience("baskasi"));
                wrong.put("başka veren", c -> c.issuer("https://kotu.example"));
                wrong.put("süresi dolmuş", c -> c.expirationTime(Date.from(Instant.now().minusSeconds(600))));
                wrong.put("süresiz", c -> c.expirationTime(null));
                wrong.put("başka giriş", c -> c.claim("nonce", "baska"));
                wrong.put("nonce yok", c -> c.claim("nonce", null));
                wrong.put("kimlik yok", c -> c.subject(null));
                wrong.forEach((why, change) -> assertEquals("https://gunluk.example/#giris-hata=dogrulanamadi", answer(web, "google", "v", false, "g-1", "a@gmail.com", "A", change), why));
                fake.forged = true;
                assertEquals("https://gunluk.example/#giris-hata=dogrulanamadi", answer(web, "google", "v", false, "g-1", "a@gmail.com", "A", c -> {}));
                fake.forged = false;
                assertTrue(answer(web, "google", "v", false, "g-1", "a@gmail.com", "A", c -> {}).startsWith("https://gunluk.example/#giris-bilet="));
                var sent = fake.tokenRequests.getLast();
                assertEquals("https://gunluk.example/api/v1/people/with/google/return", sent.get("redirect_uri"));
                assertEquals(43, sent.get("code_verifier").length());
            }
        }

        /** Telefonda şifre yerine saklanan anahtar; çıkışta ve "öteki cihazlardan çık" ile geçersiz olur. */
        @Test
        void phoneStaysSignedInWithItsOwnKey() {
            try (var server = server("--sign-up.open=true")) {
                PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var phone = server.phone();
                var ticket = google(phone, true, "g-1", "a@gmail.com", "A");
                var key = phone.ok("POST", "people/sign-up", ticket.with("\"name\":\"A\",\"device\":true")).json().get("deviceKey").asString();
                assertTrue(phone.get("account").get("mayCreate").asBoolean());
                var login = "{\"name\":\"a@gmail.com\",\"password\":\"" + key + "\"}";
                var later = server.phone();
                later.ok("POST", "session", login);
                assertEquals(200, later.status("GET", "account"));
                // Anahtar yalnız giriş içindir, şifre yerine geçmez.
                assertEquals(403, later.send("POST", "account/confirm", "{\"password\":\"" + key + "\"}").status());
                assertEquals(403, later.send("POST", "account/deletion", "{\"password\":\"" + key + "\"}").status());

                var second = server.phone();
                var other = second.ok("POST", "people/proof", google(second, true, "g-1", "a@gmail.com", "A").with("\"device\":true")).json().get("deviceKey").asString();
                assertNotEquals(key, other);
                later.ok("DELETE", "session", null);
                assertEquals(403, server.phone().send("POST", "session", login).status(), "Çıkan telefonun anahtarı geçmez");
                second.ok("POST", "session", login.replace(key, other));
                phone.ok("POST", "account/sign-out-others", null);
                assertEquals(200, phone.status("GET", "account"));
                assertEquals(401, second.status("GET", "account"));
                assertEquals(403, second.send("POST", "session", login.replace(key, other)).status());
            }
        }

        @Test
        void appleHidesTheAddressAndIsRevokedOnDeletion() {
            try (var server = server("--sign-up.open=true")) {
                PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var web = server.phone();
                var asked = open(web, "apple", "v", false);
                assertEquals("form_post", asked.get("response_mode"));
                assertFalse(asked.containsKey("code_challenge"));
                fake.claims = c -> c.subject("a-1").claim("nonce", asked.get("nonce")).claim("email", "x7@privaterelay.appleid.com").claim("email_verified", "true");
                // Apple başka siteden form gönderir; CSRF belirteci ve çerez yoktur.
                var back = web.visit("POST", "people/with/apple/return", "code=x&state=" + asked.get("state") + "&user=%7B%22name%22%3A%7B%22firstName%22%3A%22Ay%C5%9Fe%22%2C%22lastName%22%3A%22Kaya%22%7D%7D");
                var ticket = new Held(back.substring(back.indexOf('=') + 1), "v");
                assertEquals("Ayşe Kaya", web.ok("POST", "people/proof", ticket.body()).json().get("name").asString());
                web.ok("POST", "people/sign-up", ticket.with("\"name\":\"Ayşe\""));
                assertEquals("x7@privaterelay.appleid.com", web.at("account", "/signIns/0/email"));
                web.ok("POST", "account/diaries", "{\"name\":\"Ece\"}");

                assertEquals(403, web.send("POST", "account/deletion", "{}").status(), "Silmeden önce yeniden doğrulanır");
                var stranger = google(web, false, "g-9", "b@gmail.com", "B");
                assertEquals(403, web.send("POST", "account/confirm", stranger.body()).status(), "Başka birinin hesabıyla doğrulanmaz");
                web.ok("POST", "account/confirm", apple(web, "a-1").body());
                web.ok("POST", "account/deletion", "{}");
                assertEquals(401, web.status("GET", "account"));
                assertEquals("yenileme-1", fake.revoked.getFirst().get("token"));
                assertFalse(web.ok("POST", "people/proof", apple(web, "a-1").body()).json().get("signedIn").asBoolean());
            }
        }

        @Test
        void emailSignUpAndForgottenPassword() {
            try (var server = server()) {
                var operator = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var web = server.phone();
                var invite = familyCode(operator);
                var ticket = email(web, " Ayse@Example.org ", invite);
                assertEquals(403, web.send("POST", "people/proof", ticket.body()).status(), "Kod yazılmadan kanıt yoktur");
                assertEquals(403, web.send("POST", "people/email/code", ticket.with("\"code\":\"00000000\"")).status());
                web.ok("POST", "people/email/code", ticket.with("\"code\":\"" + fake.code() + "\""));
                assertFalse(web.ok("POST", "people/proof", ticket.body()).json().get("account").asBoolean());
                assertEquals(400, web.send("POST", "people/sign-up", ticket.with("\"name\":\"Ayşe\",\"password\":\"kisa\",\"code\":\"" + invite + "\"")).status());
                web.ok("POST", "people/sign-up", ticket.with("\"name\":\"Ayşe\",\"password\":\"" + PASSWORD + "\",\"code\":\"" + invite + "\""));
                var phone = server.phone();
                phone.ok("POST", "session", "{\"name\":\"AYSE@example.org\",\"password\":\"" + PASSWORD + "\"}");
                assertEquals("ayse@example.org", phone.at("account", "/login"));

                var lost = server.phone();
                var reset = email(lost, "ayse@example.org", null);
                lost.ok("POST", "people/email/code", reset.with("\"code\":\"" + fake.code() + "\""));
                assertTrue(lost.ok("POST", "people/proof", reset.body()).json().get("account").asBoolean());
                assertEquals(401, lost.status("GET", "account"), "Kod tek başına içeri almaz");
                lost.ok("POST", "people/password", reset.with("\"password\":\"yepyeni uzun sifre\""));
                assertEquals(200, lost.status("GET", "account"));
                assertEquals(401, phone.status("GET", "account"), "Eski oturumlar kapanmalı");
                assertEquals(403, phone.send("POST", "session", "{\"name\":\"ayse@example.org\",\"password\":\"" + PASSWORD + "\"}").status());
                assertEquals(403, lost.send("POST", "people/password", reset.with("\"password\":\"" + PASSWORD + "\"")).status(), "Bilet bir kez kullanılır");
            }
        }

        /** Kayıtlı ve kayıtsız adres aynı yanıtı ve aynı sınırı görür; posta yalnız gerekliyse gider. */
        @Test
        void addressesAreNotRevealedAndCodesAreLimited() {
            try (var server = server("--sign-in.mail-daily-limit=7")) {
                var operator = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                addEmail(operator, "yonetici@example.org");
                assertEquals(1, fake.mails.size());
                var stranger = server.phone();
                for (var i = 0; i < 5; i++) email(stranger, "kimse@example.org", "YANLIS-KOD");
                assertEquals(1, fake.mails.size(), "Davetsiz adrese posta gitmez");
                Held known = null;
                for (var i = 0; i < 4; i++) known = email(stranger, "yonetici@example.org", null);
                assertEquals(5, fake.mails.size());
                for (var address : List.of("kimse@example.org", "yonetici@example.org")) assertEquals(429, ask(stranger, address, null, "v").status(), address);
                assertEquals(400, ask(stranger, "gecersiz\\r\\nBcc: x@example.org", null, "v").status());

                // Beş yanlıştan sonra doğru kod da geçmez.
                for (var i = 0; i < 5; i++) assertEquals(403, stranger.send("POST", "people/email/code", known.with("\"code\":\"1\"")).status());
                assertEquals(403, stranger.send("POST", "people/email/code", known.with("\"code\":\"" + fake.code() + "\"")).status());

                var invite = familyCode(operator);
                email(stranger, "yeni1@example.org", invite);
                email(stranger, "yeni2@example.org", invite);
                assertEquals(429, ask(stranger, "yeni3@example.org", invite, "v").status(), "Günlük sınır");
                assertEquals(7, fake.mails.size());
            }
        }

        @Test
        void waysAreAddedAndRemoved() {
            try (var server = server("--sign-up.open=true")) {
                var person = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var google = google(person, false, "g-1", "a@gmail.com", "A");
                assertEquals(403, person.send("POST", "account/sign-ins", google.body()).status(), "Açık bırakılmış oturuma yol eklenemez");
                assertEquals(403, person.send("POST", "account/confirm", "{\"password\":\"yanlis sifre 123\"}").status());
                confirm(person);
                person.ok("POST", "account/sign-ins", google.body());
                assertEquals(409, person.send("POST", "account/sign-ins", google(person, false, "g-2", "b@gmail.com", "B").body()).status(), "Aynı türden ikinci hesap");
                var web = server.phone();
                assertTrue(web.ok("POST", "people/proof", google(web, false, "g-1", "a@gmail.com", "A").body()).json().get("signedIn").asBoolean());
                assertEquals("yonetici", web.at("account", "/login"));
                assertEquals(403, web.status("DELETE", "account/sign-ins/google"), "Onay öteki oturumdaydı");

                // Başka hesaba bağlı olan giriş alınamaz.
                var other = server.phone();
                other.ok("POST", "people/sign-up", google(other, false, "g-3", "c@gmail.com", "C").with("\"name\":\"C\""));
                other.ok("POST", "account/confirm", google(other, false, "g-3", "c@gmail.com", "C").body());
                assertEquals(409, other.send("DELETE", "account/sign-ins/google", null).status(), "Tek yol kaldırılamaz");
                other.ok("POST", "account/sign-ins", apple(other, "a-1").body());
                confirm(person);
                assertEquals(409, person.send("POST", "account/sign-ins", apple(person, "a-1").body()).status());
                other.ok("DELETE", "account/sign-ins/google", null);
                assertEquals(409, other.send("DELETE", "account/sign-ins/apple", null).status());

                // Şifre ancak onunla girilebilecek bir ad varsa belirlenir.
                assertEquals(409, other.send("PUT", "account/password", "{\"password\":\"" + PASSWORD + "\"}").status());
                addEmailConfirmed(other, "c@example.org");
                other.ok("PUT", "account/password", "{\"password\":\"" + PASSWORD + "\"}");
                other.ok("POST", "session", "{\"name\":\"c@example.org\",\"password\":\"" + PASSWORD + "\"}");
                confirm(other);
                other.ok("DELETE", "account/sign-ins/apple", null);
                assertEquals(409, other.send("DELETE", "account/sign-ins/email", null).status());

                // Kullanıcı adı ve şifresi olan kişi hepsini kaldırabilir.
                person.ok("DELETE", "account/sign-ins/google", null);
                assertEquals(0, person.get("account").get("signIns").size());
                assertFalse(web.ok("POST", "people/proof", google(web, false, "g-1", "a@gmail.com", "A").body()).json().get("signedIn").asBoolean());
            }
        }

        /** Başkasının adresini kullanıcı adı yapmak ne o kişinin girişini engeller ne de iki hesabı birleştirir. */
        @Test
        void addressUsedAsAUserNameIsHarmless() {
            try (var server = server("--sign-up.open=true")) {
                var operator = PeopleTest.Rules.signUp(server, PersonalServer.CODE, "yonetici", "Yönetici");
                var squatter = PeopleTest.Rules.signUp(server, familyCode(operator), "ayse@gmail.com", "Başkası");
                var real = server.phone();
                var ticket = email(real, "ayse@gmail.com", null);
                real.ok("POST", "people/email/code", ticket.with("\"code\":\"" + fake.code() + "\""));
                assertFalse(real.ok("POST", "people/proof", ticket.body()).json().get("account").asBoolean());
                real.ok("POST", "people/sign-up", ticket.with("\"name\":\"Ayşe\",\"password\":\"baska uzun bir sifre\""));
                real.ok("POST", "session", "{\"name\":\"ayse@gmail.com\",\"password\":\"baska uzun bir sifre\"}");
                assertEquals("Ayşe", real.at("account", "/name"));
                squatter.ok("POST", "session", "{\"name\":\"ayse@gmail.com\",\"password\":\"" + PASSWORD + "\"}");
                assertEquals("Başkası", squatter.at("account", "/name"));
                // Aynı adresli Google hesabı kişiye söylenir ama kendiliğinden bağlanmaz.
                var web = server.phone();
                var seen = web.ok("POST", "people/proof", google(web, false, "g-1", "ayse@gmail.com", "Ayşe").body()).json();
                assertFalse(seen.get("signedIn").asBoolean());
                assertTrue(seen.get("emailInUse").asBoolean());
                // Google'ın yönetmediği adres bugün başkasının olabilir; kayıtlı olduğu söylenmez.
                addEmailConfirmed(confirm(squatter), "ayse@firma.example");
                assertTrue(web.ok("POST", "people/proof", google(web, false, "g-2", "ayse@firma.example", "Ayşe").body()).json().path("emailInUse").isMissingNode());
            }
        }

        @Test
        void firstAccountStillNeedsTheSetupCode() {
            try (var server = server("--sign-up.open=true")) {
                var web = server.phone();
                var ticket = google(web, false, "g-1", "a@gmail.com", "A");
                assertEquals(403, web.send("POST", "people/sign-up", ticket.with("\"name\":\"A\"")).status());
                web.ok("POST", "people/sign-up", ticket.with("\"name\":\"A\",\"code\":\"" + PersonalServer.CODE + "\""));
                assertTrue(web.get("account").get("operator").asBoolean());
            }
        }

        // Yardımcılar

        private record Held(String ticket, String verifier) {
            String body() {
                return "{\"ticket\":\"" + ticket + "\",\"verifier\":\"" + verifier + "\"}";
            }

            String with(String more) {
                return body().replace("}", "," + more + "}");
            }
        }

        private static String familyCode(Phone operator) {
            return operator.ok("POST", "account/family-invites", "{}").json().get("code").asString();
        }

        private static String challenge(String verifier, boolean app) {
            return "{\"challenge\":\"" + Proofs.challenge(verifier) + "\",\"app\":" + app + "}";
        }

        /** Sağlayıcının sayfasına giden adresteki değerler. */
        private static Map<String, String> open(Phone phone, String provider, String verifier, boolean app) {
            var url = phone.ok("POST", "people/with/" + provider, challenge(verifier, app)).json().get("url").asString();
            return FakeSignIn.values(url.substring(url.indexOf('?') + 1));
        }

        private String answer(Phone phone, String provider, String verifier, boolean app, String subject, String email, String name, Consumer<JWTClaimsSet.Builder> change) {
            var asked = open(phone, provider, verifier, app);
            fake.claims = c -> {
                c.subject(subject).claim("nonce", asked.get("nonce")).claim("email", email).claim("email_verified", true).claim("name", name);
                change.accept(c);
            };
            return phone.visit("GET", "people/with/" + provider + "/return?code=x&state=" + asked.get("state"), null);
        }

        private Held google(Phone phone, boolean app, String subject, String email, String name) {
            var verifier = Proofs.secret();
            var back = answer(phone, "google", verifier, app, subject, email, name, c -> {});
            assertTrue(back.startsWith(app ? "bakimgunlugu://giris?bilet=" : "https://gunluk.example/#giris-bilet="), back);
            return new Held(back.substring(back.indexOf('=') + 1), verifier);
        }

        private Held apple(Phone phone, String subject) {
            var back = answer(phone, "apple", "v", false, subject, "x7@privaterelay.appleid.com", null, c -> {});
            return new Held(back.substring(back.indexOf('=') + 1), "v");
        }

        private static Answer ask(Phone phone, String address, String invite, String verifier) {
            return phone.send("POST", "people/email", "{\"email\":\"" + address + "\",\"challenge\":\"" + Proofs.challenge(verifier) + "\"" + (invite == null ? "" : ",\"invite\":\"" + invite + "\"") + "}");
        }

        private static Held email(Phone phone, String address, String invite) {
            var answer = ask(phone, address, invite, "v");
            assertEquals(200, answer.status(), answer.text());
            return new Held(answer.json().get("ticket").asString(), "v");
        }

        private static Phone confirm(Phone person) {
            person.ok("POST", "account/confirm", "{\"password\":\"" + PASSWORD + "\"}");
            return person;
        }

        private void addEmail(Phone person, String address) {
            addEmailConfirmed(confirm(person), address);
        }

        private void addEmailConfirmed(Phone person, String address) {
            var ticket = email(person, address, null);
            person.ok("POST", "people/email/code", ticket.with("\"code\":\"" + fake.code() + "\""));
            person.ok("POST", "account/sign-ins", ticket.body());
        }
    }

    @Nested
    class AtHome extends Rules {
        @Override
        PersonalServer start(String... more) {
            return SignInTest.start(folder, more);
        }
    }

    @Nested
    @Testcontainers(disabledWithoutDocker = true)
    class OnPostgres extends Rules {
        @Container
        private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");
        private String database;

        @BeforeEach
        void emptyDatabase() {
            database = "giris_" + java.util.UUID.randomUUID().toString().replace("-", "");
            JdbcClient.create(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())).sql("CREATE DATABASE " + database).update();
        }

        @Override
        PersonalServer start(String... more) {
            var all = new ArrayList<>(List.of("--spring.datasource.url=" + DATABASE.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1"),
                    "--spring.datasource.username=" + DATABASE.getUsername(), "--spring.datasource.password=" + DATABASE.getPassword(), "--spring.datasource.hikari.maximum-pool-size=4"));
            all.addAll(List.of(more));
            return SignInTest.start(folder, all.toArray(String[]::new));
        }
    }

    private static PersonalServer start(Path folder, String... more) {
        var all = new ArrayList<>(List.of("--diary.many=true", "--push.worker=false"));
        all.addAll(List.of(more));
        return new PersonalServer(folder, all.toArray(String[]::new));
    }
}
