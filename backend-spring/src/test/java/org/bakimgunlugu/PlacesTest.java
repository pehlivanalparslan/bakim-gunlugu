package org.bakimgunlugu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Hastane ve eczane kaynakları sahte sunucuyla; gerçek servislere bağlanılmaz. */
class PlacesTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TURKEY = "{\"type\":\"area\",\"id\":1,\"tags\":{\"ISO3166-1\":\"TR\",\"admin_level\":\"2\"}}";
    private static final Places.Spot SPOT = Places.Spot.rounded(41.00049, 29.00051);

    @TempDir
    Path folder;

    private final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    private volatile String map, duty;
    private HttpServer stub;
    private String url;

    @BeforeEach
    void open() throws IOException {
        stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", exchange -> {
            var overpass = exchange.getRequestURI().getPath().equals("/map");
            asked.add(overpass ? URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8)
                    : exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("X-NSYP"));
            var reply = overpass ? map : duty;
            var body = (reply == null ? "" : reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply == null ? 504 : 200, body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        url = "http://127.0.0.1:" + stub.getAddress().getPort();
    }

    @AfterEach
    void close() {
        stub.stop(0);
    }

    private Places places() {
        return new MapPlaces(new PlacesHttp(Duration.ofSeconds(10)), JSON, url + "/map");
    }

    private static String node(String name, double north, String tags) {
        return "{\"type\":\"node\",\"id\":1,\"lat\":" + (41 + north) + ",\"lon\":29.001,\"tags\":{\"amenity\":\"hospital\"" + (name == null ? "" : ",\"name\":\"" + name + "\"") + tags + "}}";
    }

    private static String elements(String... all) {
        return "{\"elements\":[" + String.join(",", all) + "]}";
    }

    @Test
    void nearestFirstAndUnknownStaysUnknown() throws Exception {
        map = elements(TURKEY, node("Uzak", 0.03, ",\"emergency\":\"yes\",\"phone\":\"+90 212 000 00 00;+90 212 000 00 01\""), node("Acilsiz", 0.001, ",\"emergency\":\"no\""),
                node(null, 0.01, ",\"phone\":\"santral\""),
                "{\"type\":\"way\",\"id\":2,\"center\":{\"lat\":41.0301,\"lon\":29.001},\"tags\":{\"name\":\"UZAK\"}}", "{\"type\":\"relation\",\"id\":3,\"tags\":{\"name\":\"Yeri yok\"}}");
        var found = places().near(Places.Kind.hospital, SPOT);
        assertEquals("TR", found.country());
        // Bina ve nokta olarak iki kez yazılan hastane tek satırdır; acili olmadığı yazan en yakın olsa da sondadır.
        assertEquals(java.util.Arrays.asList(null, "Uzak", "Acilsiz"), found.places().stream().map(Places.Place::name).toList());
        var unnamed = found.places().getFirst();
        assertNull(unnamed.emergency());
        assertNull(unnamed.phone());
        assertEquals(1112, unnamed.distanceM(), 2);
        assertEquals("+90 212 000 00 00", found.places().get(1).phone());
        assertEquals(1, asked.size());
        // Konum yuvarlanmış gider.
        assertTrue(asked.getFirst().contains("(around:5000,41.000,29.001)"), asked.getFirst());
    }

    @Test
    void looksFurtherWhenFewAreNear() throws Exception {
        map = elements(TURKEY, node("Tek", 0.01, ""));
        assertEquals(1, places().near(Places.Kind.pharmacy, SPOT).places().size());
        assertEquals(3, asked.size());
        assertTrue(asked.getLast().contains("\"amenity\"=\"pharmacy\"](around:40000,"));
    }

    @Test
    void halfAnswerIsNotAList() {
        map = "{\"elements\":[],\"remark\":\"runtime error: Query timed out\"}";
        assertThrows(IOException.class, () -> places().near(Places.Kind.hospital, SPOT));
        map = "<html>busy</html>";
        assertThrows(IOException.class, () -> places().near(Places.Kind.hospital, SPOT));
        map = null;
        var error = assertThrows(IOException.class, () -> places().near(Places.Kind.hospital, SPOT));
        assertEquals("Durum 504", error.getMessage());
    }

    private static String pharmacy(String name, String from, String until) {
        return "{\"pharmacyName\":\"" + name + "\",\"phone\":\"02120000000\",\"address\":\"Örnek Sokak\",\"pharmacyDutyStart\":\"" + from + "\",\"pharmacyDutyEnd\":\"" + until
                + "\",\"latitude\":41.01,\"longitude\":29.001}";
    }

    private static String duties(String... all) {
        return "{\"status\":\"success\",\"data\":[" + String.join(",", all) + "]}";
    }

    @Test
    void onlyPharmaciesOnDutyNow() throws Exception {
        duty = duties(pharmacy("Şimdi", "2026-12-28 19:00:00", "2026-12-29 09:00:00"), pharmacy("Dün", "2026-12-27 19:00:00", "2026-12-28 09:00:00"),
                pharmacy("Yarın", "2026-12-29 19:00:00", "2026-12-30 09:00:00"), pharmacy("Saatsiz", "", ""));
        // Türkiye'de 20.00.
        var clock = Clock.fixed(Instant.parse("2026-12-28T17:00:00Z"), ZoneOffset.UTC);
        var source = new DutyPharmacies(new PlacesHttp(Duration.ofSeconds(10)), JSON, clock, url + "/duty", "anahtar", 1);
        var open = source.near(SPOT);
        assertEquals(List.of("Şimdi"), open.stream().map(Places.Place::name).toList());
        assertTrue(open.getFirst().dutyUntil().startsWith("2026-12-29T09:00"), open.getFirst().dutyUntil());
        assertEquals("/duty?latitude=41.000&longitude=29.001 anahtar", asked.getFirst());
        assertThrows(IOException.class, () -> source.near(SPOT));
        assertEquals(1, asked.size());
    }

    @Test
    void personalServerAsksOnlyWithARoundedPlace() {
        map = elements(TURKEY, node("A", 0.01, ""), node("B", 0.02, ""), node("C", 0.03, ""));
        duty = duties(pharmacy("Nöbetçi", "2020-01-01 00:00:00", "2099-01-01 00:00:00"));
        try (var server = new PersonalServer(folder, "--places.overpass-url=" + url + "/map", "--places.duty-service=nosyapi", "--places.duty-key=k", "--places.duty-url=" + url + "/duty")) {
            var body = "{\"kind\":\"%s\",\"latitude\":41.0004,\"longitude\":29.0006}";
            // Giriş yapmayan arayamaz.
            assertEquals(401, server.phone().send("POST", "places", body.formatted("hospital")).status());
            var owner = server.owner();
            var hospitals = owner.send("POST", "places", body.formatted("hospital"));
            assertEquals(200, hospitals.status());
            assertEquals(3, hospitals.json().path("places").size());
            assertEquals("off", hospitals.json().path("duty").asString());
            assertFalse(hospitals.json().path("places").get(0).has("emergency"));
            var pharmacies = owner.send("POST", "places", body.formatted("pharmacy")).json();
            assertEquals("listed", pharmacies.path("duty").asString());
            assertEquals("Nöbetçi", pharmacies.path("places").get(0).path("name").asString());
            // Yurt dışında ücretli servise sorulmaz.
            asked.clear();
            map = map.replace("\"TR\"", "\"GR\"");
            assertEquals("off", owner.send("POST", "places", body.formatted("pharmacy")).json().path("duty").asString());
            assertEquals(1, asked.size());
            // Nöbetçi listesi gelmezse genel liste, bunun nöbetçi listesi olmadığı bilgisiyle gelir.
            map = map.replace("\"GR\"", "\"TR\"");
            duty = null;
            var plain = owner.send("POST", "places", body.formatted("pharmacy")).json();
            assertEquals("failed", plain.path("duty").asString());
            assertEquals(3, plain.path("places").size());
            map = null;
            assertEquals(503, owner.send("POST", "places", body.formatted("hospital")).status());
            assertEquals(400, owner.send("POST", "places", "{\"kind\":\"hospital\",\"latitude\":95,\"longitude\":29}").status());
            assertTrue(asked.stream().noneMatch(a -> a.contains("41.0004")));
        }
    }

    @Test
    void everyEmergencyNumberCanBeDialled() throws Exception {
        var numbers = JSON.readTree(Files.readString(Path.of("../contract/emergency-numbers.json")));
        assertEquals("112", numbers.path("TR").asString());
        numbers.properties().forEach(n -> assertTrue(n.getKey().matches("[A-Z]{2}") && n.getValue().asString().matches("\\d{2,5}"), n.getKey()));
    }
}
