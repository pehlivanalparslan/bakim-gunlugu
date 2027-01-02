package org.bakimgunlugu;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Kişisel kipte çalışan sunucu ve ona bağlanan telefonlar; her telefonun kendi çerezleri vardır. */
class PersonalServer implements AutoCloseable {
    static final String PASSWORD = "uzun bir deneme sifresi";
    static final String CODE = "KURULUM-KODU-2026";
    static final JsonMapper JSON = JsonMapper.builder().build();

    final ConfigurableApplicationContext context;
    private final List<Phone> phones = new ArrayList<>();

    PersonalServer(Path folder, String... extra) {
        this(folder, app -> {}, extra);
    }

    PersonalServer(Path folder, Consumer<SpringApplicationBuilder> change, String... extra) {
        var app = new SpringApplicationBuilder(Application.class);
        change.accept(app);
        context = app.run(Stream.concat(Stream.of("--server.port=0", "--spring.profiles.active=kisisel", "--separate-doses.file=",
                "--diary.setup-code=" + CODE, "--diary.database=" + folder.resolve("kisisel.db"), "--diary.key-file=" + folder.resolve("gunluk.key")), Stream.of(extra)).toArray(String[]::new));
    }

    Phone phone() {
        var phone = new Phone("http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port") + "/api/v1/");
        phones.add(phone);
        return phone;
    }

    /** İlk açılışta günlüğü kuran kişi. */
    Phone owner() {
        var phone = phone();
        phone.ok("POST", "account", "{\"setupCode\":\"" + CODE + "\",\"password\":\"" + PASSWORD + "\"}");
        return phone;
    }

    @Override
    public void close() {
        phones.forEach(p -> p.client.close());
        context.close();
    }

    record Answer(int status, String text) {
        JsonNode json() {
            return JSON.readTree(text);
        }

        String detail() {
            return json().path("detail").asString("");
        }
    }

    static class Phone {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).cookieHandler(cookies).build();
        private final String base;
        /** Uygulamada seçilen dil. */
        String language = "tr";
        /** Birden çok günlüklü sunucuda isteğin hangi günlük için olduğu. */
        String diary;

        Phone(String base) {
            this.base = base;
            send("GET", "session", null);
        }

        Answer send(String method, String path, String body) {
            return send(method, path, body, "application/json");
        }

        /** Dosya içeriği olduğu gibi gönderilir. */
        Answer file(String method, String path, String text) {
            return send(method, path, text, "application/octet-stream");
        }

        Answer jpeg(String method, String path, byte[] body) {
            return send(method, path, HttpRequest.BodyPublishers.ofByteArray(body), "image/jpeg");
        }

        private Answer send(String method, String path, String body, String type) {
            return send(method, path, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body), type);
        }

        private Answer send(String method, String path, HttpRequest.BodyPublisher body, String type) {
            var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", type).header(LanguageFilter.HEADER, language)
                    .method(method, body);
            if (diary != null) request.header(DiaryFilter.HEADER, diary);
            cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN")).findFirst()
                    .ifPresent(t -> request.header("X-XSRF-TOKEN", t.getValue()));
            try {
                var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
                return new Answer(response.statusCode(), response.body());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        /** Tarayıcının başka bir siteden gelişi: çerez ve CSRF belirteci yoktur. Yönlendirilen adres döner. */
        String visit(String method, String path, String form) {
            var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/x-www-form-urlencoded")
                    .method(method, form == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(form)).build();
            try (var browser = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
                var response = browser.send(request, HttpResponse.BodyHandlers.ofString());
                return response.headers().firstValue("Location").orElseThrow(() -> new AssertionError(path + ": " + response.statusCode() + " " + response.body()));
            } catch (java.io.IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Metin olmayan yanıt. */
        byte[] bytes(String path) {
            var request = HttpRequest.newBuilder(URI.create(base + path));
            if (diary != null) request.header(DiaryFilter.HEADER, diary);
            try {
                var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() != 200) throw new AssertionError(path + ": " + response.statusCode());
                return response.body();
            } catch (java.io.IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        Answer ok(String method, String path, String body) {
            var answer = send(method, path, body);
            if (answer.status() / 100 != 2) throw new AssertionError(method + " " + path + ": " + answer);
            return answer;
        }

        String cookie(String name) {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow().getValue();
        }

        void cookie(String name, String value) {
            // Aynı adlı çerez başka bir alan adıyla kalırsa ikisi birden gönderilir.
            var store = cookies.getCookieStore();
            store.getCookies().stream().filter(c -> c.getName().equals(name)).toList().forEach(c -> store.remove(URI.create(base), c));
            var cookie = new HttpCookie(name, value);
            cookie.setPath("/api/v1");
            cookie.setVersion(0);
            store.add(URI.create(base), cookie);
        }

        JsonNode get(String path) {
            return ok("GET", path, null).json();
        }

        String at(String path, String pointer) {
            return get(path).at(pointer).asString();
        }

        int status(String method, String path) {
            return send(method, path, "GET".equals(method) || "DELETE".equals(method) ? null : "{}").status();
        }
    }
}
