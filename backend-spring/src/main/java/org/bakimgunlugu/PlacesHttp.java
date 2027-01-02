package org.bakimgunlugu;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Yer kaynaklarına giden istek. Kullanıcı, çerez veya kayıt bilgisi taşımaz; hata iletisi adres ve konum içermez. */
final class PlacesHttp {
    private static final int MAX_BYTES = 8_000_000;

    private final HttpClient http;
    private final Duration limit;

    PlacesHttp(Duration limit) {
        this.limit = limit;
        // Yönlendirme izlenmez: konum, ayarda yazan adresten başkasına gitmez.
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(limit).build();
    }

    byte[] send(HttpRequest.Builder request) throws IOException, InterruptedException {
        // HttpRequest.timeout yanıtın gövdesini kapsamaz.
        var read = new FutureTask<>(() -> read(request.header("User-Agent", "T1DPlaces/1.0").build()));
        Thread.startVirtualThread(read);
        try {
            return read.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Yanıt " + limit.toSeconds() + " saniyede gelmedi");
        } catch (ExecutionException e) {
            throw new IOException(e.getCause() instanceof IOException known && known.getMessage() != null && known.getMessage().startsWith("Durum") ? known.getMessage() : "Bağlanılamadı");
        } finally {
            read.cancel(true);
        }
    }

    static HttpRequest.Builder to(String url) {
        return HttpRequest.newBuilder(URI.create(url));
    }

    private byte[] read(HttpRequest request) throws IOException, InterruptedException {
        var reply = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = reply.body()) {
            if (reply.statusCode() != 200) throw new IOException("Durum " + reply.statusCode());
            var bytes = body.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Durum: yanıt çok büyük");
            return bytes;
        }
    }
}
