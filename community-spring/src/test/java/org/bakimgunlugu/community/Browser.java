package org.bakimgunlugu.community;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Kendi çerezleri olan tek bir kişi. */
class Browser {
    record Reply(int status, JsonNode body) {
        String code() {
            return body.path("code").asString("");
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CookieManager cookies = new CookieManager();
    private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
    private final String base;

    Browser(int port) throws Exception {
        base = "http://localhost:" + port + "/api/v1/";
        send("GET", "session", null);
    }

    Browser as(String sample) throws Exception {
        var reply = send("POST", "session/sample/" + sample, null);
        if (reply.status() != 204) throw new IllegalStateException("Giriş: " + reply);
        send("GET", "session", null);
        return this;
    }

    Reply get(String path) throws Exception {
        return send("GET", path, null);
    }

    Reply send(String method, String path, String body) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("TOPLULUK-XSRF")).findFirst().ifPresent(c -> request.header("X-XSRF-TOKEN", c.getValue()));
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(), response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body()));
    }
}
