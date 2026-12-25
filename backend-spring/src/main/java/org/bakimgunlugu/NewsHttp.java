package org.bakimgunlugu;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Haber kaynaklarına giden istek. Herkes için aynıdır; kullanıcı, çerez veya kayıt bilgisi taşımaz. */
class NewsHttp {
    private static final int MAX_BYTES = 5_000_000;

    private final HttpClient http;
    private final Duration limit;

    /** @param limit bağlanmaktan yanıtın son baytına kadar geçebilecek süre */
    NewsHttp(Duration limit) {
        this.limit = limit;
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(limit).build();
    }

    byte[] get(String url, String... headers) throws IOException, InterruptedException {
        // HttpRequest.timeout yanıtın gövdesini kapsamaz; yarıda takılan yanıt kaynağı sonsuza dek meşgul etmesin.
        var read = new FutureTask<>(() -> read(url, headers));
        Thread.startVirtualThread(read);
        try {
            return read.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Yanıt " + limit.toSeconds() + " saniyede gelmedi");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException known ? known : new IOException(e.getCause());
        } finally {
            read.cancel(true);
        }
    }

    private byte[] read(String url, String... headers) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "T1DNewsReader/1.0");
        if (headers.length > 0) request.headers(headers);
        var reply = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() == 429) throw new NewsBusy("Durum 429");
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
