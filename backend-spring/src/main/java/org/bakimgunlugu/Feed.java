package org.bakimgunlugu;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Bir sitenin kendi yayınladığı RSS 2.0 veya Atom akışı. */
final class Feed {
    /** RFC 1123 yalnız GMT ve sayısal farkı tanır; bazı akışlar ABD kısaltması yazar. */
    private static final Map<String, String> ZONES = Map.of("EST", "-0500", "EDT", "-0400", "UTC", "GMT");

    /** @param at okunamıyorsa null */
    record Entry(String title, String url, Instant at) {}

    private Feed() {}

    static List<Entry> read(byte[] body) throws IOException {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            // Dışarıdan gelen XML sunucudaki dosyaları okutamasın, belleği dolduramasın.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            var root = builder.parse(new ByteArrayInputStream(body)).getDocumentElement();
            var atom = root.getTagName().equals("feed");
            // Hata sayfası boş akış sanılmasın.
            if (!atom && !root.getTagName().equals("rss")) throw new IOException("Akış değil");
            var found = root.getElementsByTagName(atom ? "entry" : "item");
            var entries = new ArrayList<Entry>();
            for (var i = 0; i < found.getLength(); i++) {
                var entry = (Element) found.item(i);
                entries.add(atom ? new Entry(text(entry, "title"), link(entry), iso(text(entry, "published")))
                        : new Entry(text(entry, "title"), text(entry, "link"), published(text(entry, "pubDate"))));
            }
            return entries;
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException("Akış okunamadı");
        }
    }

    private static String text(Element entry, String name) {
        var found = entry.getElementsByTagName(name);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent();
    }

    private static String link(Element entry) {
        var links = entry.getElementsByTagName("link");
        for (var i = 0; i < links.getLength(); i++) {
            var link = (Element) links.item(i);
            if (link.getAttribute("rel").isEmpty() || link.getAttribute("rel").equals("alternate")) return link.getAttribute("href");
        }
        return "";
    }

    private static Instant published(String text) {
        var date = text.strip();
        var zone = date.substring(date.lastIndexOf(' ') + 1);
        try {
            return ZonedDateTime.parse(date.substring(0, date.length() - zone.length()) + ZONES.getOrDefault(zone, zone), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static Instant iso(String text) {
        try {
            return OffsetDateTime.parse(text.strip()).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }
}
