package org.bakimgunlugu;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Listedeki bir kişinin bloğunun kendi yayınladığı RSS akışı. */
class BlogPosts implements NewsSource {
    private static final int NEWEST = 5;

    private final NewsHttp http;
    private final Creators.Creator creator;

    BlogPosts(NewsHttp http, Creators.Creator creator) {
        this.http = http;
        this.creator = creator;
    }

    @Override
    public Kind kind() {
        return Kind.post;
    }

    @Override
    public List<Item> read() throws IOException, InterruptedException {
        var body = http.get(creator.feed());
        try {
            var factory = DocumentBuilderFactory.newInstance();
            // Dışarıdan gelen XML sunucudaki dosyaları okutamasın, belleği dolduramasın.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            var entries = builder.parse(new ByteArrayInputStream(body)).getElementsByTagName("item");
            var items = new ArrayList<Item>();
            for (var i = 0; i < entries.getLength() && items.size() < NEWEST; i++) {
                var entry = (Element) entries.item(i);
                NewsSource.item(Kind.post, text(entry, "title"), text(entry, "link"), creator.name(), creator.lang(), published(text(entry, "pubDate")), false)
                        .ifPresent(items::add);
            }
            return items;
        } catch (SAXException | ParserConfigurationException e) {
            throw new IOException("Akış okunamadı");
        }
    }

    private static String text(Element entry, String name) {
        var found = entry.getElementsByTagName(name);
        return found.getLength() == 0 ? "" : found.item(0).getTextContent();
    }

    private static Instant published(String text) {
        try {
            return ZonedDateTime.parse(text.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeException e) {
            return null;
        }
    }
}
