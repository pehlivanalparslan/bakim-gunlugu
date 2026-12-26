package org.bakimgunlugu;

import static org.bakimgunlugu.CsvTable.cell;
import static org.bakimgunlugu.CsvTable.column;
import static org.bakimgunlugu.Texts.tr;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import org.bakimgunlugu.ImportFile.Skip;

/**
 * Medtronic CareLink dosyası: "-------" ile ayrılan bölümler, her bölümde kendi başlığı. Her bolus istenen ve verilen miktarla iki satırda
 * yazılır; yalnız verilen satır dozdur. "Aggregated" bölümü günlük otomatik insülin toplamlarıdır, doz sayılırsa toplam iki katına çıkar.
 */
class CareLinkFile implements ImportFormat {
    private record Row(List<String> header, List<String> cells, boolean totals) {
        String get(String column) {
            return cell(cells, column(header, column));
        }

        boolean mmol(String column) {
            return cell(header, column(header, column)).contains("mmol/L");
        }

        String time() {
            return get("Date") + " " + get("Time");
        }

        /** İstenen ve verilen satırlarını eşler. Eski dosyalarda numara yoktur; orada aynı dakikadaki aynı istek eşleşir. */
        String bolus() {
            var number = get("Bolus Number");
            return number.isEmpty() ? get("Date") + " " + get("Time").replaceFirst("^(\\d+:\\d+).*", "$1") + " " + get("Bolus Volume Selected") : number;
        }
    }

    @Override
    public boolean recognizes(CsvTable table) {
        return table.rows().stream().limit(60).anyMatch(r -> cell(r, 0).startsWith("-------") || isHeader(r) || r.stream().anyMatch(c -> c.contains("MiniMed")));
    }

    private static boolean isHeader(List<String> row) {
        return cell(row, 0).equalsIgnoreCase("Index") && column(row, "Date") > 0 && column(row, "Time") > 0
                && (column(row, "Sensor Glucose") > 0 || column(row, "Bolus Volume Delivered") > 0);
    }

    @Override
    public ImportFile read(CsvTable table, ImportDates.Order order, Instant now) {
        var file = new ImportFile(ImportFile.CARELINK);
        file.person = person(table);
        var data = rows(table);
        if (data.isEmpty()) throw ImportFile.problem(tr("CareLink dosyasının sütunları tanınmadı. CareLink'in dilini İngilizce yapıp CSV dosyasını yeniden indirin"));
        var rows = new ImportRows(file, ImportDates.of(data.stream().map(Row::time).toList(), order, now), now);
        // Otomatik insülin toplamı varsa pompa insülini kendisi de ayarlıyordur; doz hesabı ve oran tahmini bunu bilmelidir.
        var automatic = data.stream().anyMatch(r -> r.totals() && isPositive(r.get("Bolus Volume Delivered")) || r.get("Bolus Source").contains("CLOSED_LOOP"));
        var delivered = new HashSet<String>();
        for (var r : data) if (!r.totals() && !r.get("Bolus Volume Delivered").isEmpty()) delivered.add(r.bolus());
        for (var r : data) {
            if (r.totals()) {
                file.skip(Skip.AUTO_INSULIN);
                continue;
            }
            var at = rows.time(r.time()).orElse(null);
            if (at != null) read(r, at, rows, file, delivered, automatic ? "loop" : "pump");
        }
        return file;
    }

    private static void read(Row r, Instant at, ImportRows rows, ImportFile file, HashSet<String> delivered, String kind) {
        if (!r.get("Sensor Glucose").isEmpty()) rows.sensor(at, r.get("Sensor Glucose"), r.mmol("Sensor Glucose"));
        else if (!r.get("Sensor Exception").isEmpty()) file.skip(Skip.SENSOR_ERROR);
        if (!r.get("BG Reading").isEmpty()) rows.fingerstick(at, r.get("BG Reading"), r.mmol("BG Reading"));

        var given = r.get("Bolus Volume Delivered");
        var origin = r.get("Bolus Source").toUpperCase(Locale.ROOT);
        if (origin.contains("AUTO_INSULIN")) file.skip(Skip.AUTO_INSULIN);
        else if (!given.isEmpty()) {
            var small = origin.contains("MICRO") || origin.contains("AUTO_BASAL");
            rows.dose(at, small ? "microbolus" : "bolus", r.get("Bolus Volume Selected"), given, kind);
        } else if (!r.get("Bolus Volume Selected").isEmpty() && !delivered.contains(r.bolus())) file.skip(Skip.UNDELIVERED);

        if (!r.get("Basal Rate").isEmpty()) file.skip(Skip.BASAL);
        if (!r.get("BWZ Carb Input (grams)").isEmpty()) rows.meal(at, r.get("BWZ Carb Input (grams)"));
        else if (isPositive(r.get("BWZ Carb Input"))) file.skip(Skip.EXCHANGES);
    }

    private static boolean isPositive(String text) {
        var value = ImportRows.number(text);
        return value != null && value.signum() > 0;
    }

    private static List<Row> rows(CsvTable table) {
        var result = new ArrayList<Row>();
        List<String> header = null;
        var totals = false;
        for (var row : table.rows()) {
            if (cell(row, 0).startsWith("-------")) {
                header = null;
                totals = row.stream().anyMatch(c -> c.toLowerCase(Locale.ROOT).contains("aggregated"));
            } else if (isHeader(row)) header = row;
            else if (header != null && !cell(row, column(header, "Date")).isEmpty()) result.add(new Row(header, row, totals));
        }
        return result;
    }

    private static String person(CsvTable table) {
        for (var i = 0; i + 1 < Math.min(10, table.rows().size()); i++) {
            var header = table.rows().get(i);
            var first = column(header, "First Name");
            var last = column(header, "Last Name");
            if (first < 0 || last < 0) continue;
            var name = (cell(table.rows().get(i + 1), first) + " " + cell(table.rows().get(i + 1), last)).strip();
            return name.isEmpty() ? null : name;
        }
        return null;
    }
}
