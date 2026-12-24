package org.bakimgunlugu;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** Haber kaynaklarına giden istek. Herkes için aynıdır; kullanıcı, çerez veya kayıt bilgisi taşımaz. */
class NewsHttp {
    private static final int MAX_BYTES = 5_000_000;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(5)).build();

    byte[] get(String url, String... headers) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "T1DNewsReader/1.0").timeout(Duration.ofSeconds(10));
        if (headers.length > 0) request.headers(headers);
        var reply = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() != 200) throw new IOException("Durum " + reply.statusCode());
            var bytes = body.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Yanıt çok büyük");
            return bytes;
        }
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
