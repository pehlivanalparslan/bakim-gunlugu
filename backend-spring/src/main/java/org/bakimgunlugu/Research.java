package org.bakimgunlugu;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bilimsel yayınlar: ABD Ulusal Tıp Kütüphanesi'nin PubMed veritabanı (E-utilities, ücretsiz, saniyede en çok 3 istek).
 * Yalnız insanlarda yapılan rastgele karşılaştırmalı çalışmalar ve derlemeler; tek hasta bildirimleri alınmaz.
 */
class Research implements NewsSource {
    static final String URL = "https://eutils.ncbi.nlm.nih.gov/entrez/eutils";
    private static final String QUERY = "\"Diabetes Mellitus, Type 1\"[majr] AND (randomized controlled trial[pt] OR systematic review[pt] OR meta-analysis[pt])";
    private static final DateTimeFormatter ADDED = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

    private final NewsHttp http;
    private final JsonMapper json;
    private final String url;

    Research(NewsHttp http, JsonMapper json, String url) {
        this.http = http;
        this.json = json;
        this.url = url;
    }

    @Override
    public Kind kind() {
        return Kind.research;
    }

    @Override
    public List<Item> read() throws IOException, InterruptedException {
        try {
            var ids = new ArrayList<String>();
            tree("esearch.fcgi?db=pubmed&retmode=json&retmax=30&reldate=180&datetype=edat&term=" + NewsHttp.encode(QUERY))
                    .required("esearchresult").required("idlist").forEach(id -> ids.add(id.asString()));
            if (ids.isEmpty()) return List.of();
            var found = tree("esummary.fcgi?db=pubmed&retmode=json&id=" + String.join(",", ids)).required("result");
            var items = new ArrayList<Item>();
            for (var id : ids) {
                var paper = found.path(id);
                NewsSource.item(Kind.research, paper.path("title").asString(""), "https://pubmed.ncbi.nlm.nih.gov/" + id + "/",
                        paper.path("source").asString("PubMed"), "en", added(paper), false).ifPresent(items::add);
            }
            return items;
        } catch (JacksonException e) {
            throw new IOException("PubMed yanıtı okunamadı");
        }
    }

    private JsonNode tree(String path) throws IOException, InterruptedException {
        return json.readTree(http.get(url + "/" + path));
    }

    /** Derginin yazdığı yayın tarihi ileri bir ay olabilir; bu yüzden veritabanına eklendiği gün kullanılır. */
    private static Instant added(JsonNode paper) {
        for (var step : paper.path("history")) {
            if (!"entrez".equals(step.path("pubstatus").asString(""))) continue;
            try {
                return LocalDateTime.parse(step.path("date").asString(""), ADDED).toInstant(ZoneOffset.UTC);
            } catch (DateTimeException e) {
                return null;
            }
        }
        return null;
    }
}
