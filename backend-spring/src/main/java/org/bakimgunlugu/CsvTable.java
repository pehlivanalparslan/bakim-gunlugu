package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Ayrılmış metin dosyası. Kodlamayı ve ayırıcıyı (virgül, noktalı virgül, sekme) kendisi bulur. */
record CsvTable(List<List<String>> rows) {
    private static final int SAMPLE = 20_000;

    static CsvTable read(byte[] bytes) {
        if (bytes.length > 1 && bytes[0] == 'P' && bytes[1] == 'K') throw ImportFile.problem(tr("Bu bir Excel dosyası. Üreticinin sitesinden CSV olarak indirip o dosyayı seçin"));
        var text = decode(bytes);
        var sample = text.substring(0, Math.min(SAMPLE, text.length()));
        var separator = ',';
        for (var c : new char[] {';', '\t'}) {
            if (count(sample, c) > count(sample, separator)) separator = c;
        }
        return new CsvTable(split(text, separator));
    }

    private static long count(String text, char c) {
        return text.chars().filter(x -> x == c).count();
    }

    private static String decode(byte[] bytes) {
        String text;
        if (bytes.length > 1 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xfe || bytes.length > 1 && (bytes[0] & 0xff) == 0xfe && (bytes[1] & 0xff) == 0xff) {
            text = new String(bytes, StandardCharsets.UTF_16);
        } else {
            try {
                text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (CharacterCodingException e) {
                // Eski Windows programlarıyla kaydedilmiş dosya.
                text = new String(bytes, Charset.forName("windows-1254"));
            }
        }
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static List<List<String>> split(String text, char separator) {
        var rows = new ArrayList<List<String>>();
        var row = new ArrayList<String>();
        var cell = new StringBuilder();
        var quoted = false;
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            if (quoted) {
                if (c != '"') cell.append(c);
                else if (i + 1 < text.length() && text.charAt(i + 1) == '"') cell.append(text.charAt(++i));
                else quoted = false;
            } else if (c == '"' && cell.isEmpty()) quoted = true;
            else if (c == separator || c == '\n') {
                row.add(cell.toString().strip());
                cell.setLength(0);
                if (c == '\n') {
                    rows.add(row);
                    row = new ArrayList<>();
                }
            } else cell.append(c);
        }
        if (quoted) throw ImportFile.problem(tr("Dosya yarım kalmış görünüyor. Yeniden indirip deneyin"));
        if (!cell.isEmpty() || !row.isEmpty()) {
            row.add(cell.toString().strip());
            rows.add(row);
        }
        return rows;
    }

    /** Satır kısaysa veya sütun yoksa (-1) boş metin. */
    static String cell(List<String> row, int column) {
        return column < 0 || column >= row.size() ? "" : row.get(column);
    }

    /** Adı verilen metinle başlayan ilk sütun; yoksa -1. */
    static int column(List<String> header, String name) {
        for (var i = 0; i < header.size(); i++) {
            if (header.get(i).regionMatches(true, 0, name, 0, name.length())) return i;
        }
        return -1;
    }
}
