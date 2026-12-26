package org.bakimgunlugu;

import static org.bakimgunlugu.CsvTable.cell;
import static org.bakimgunlugu.CsvTable.column;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.bakimgunlugu.ImportFile.Skip;

/**
 * Dexcom Clarity dosyası. Başlıklar hesabın diliyle yazılır; tanınmayan dilde sütunun yeri kullanılır.
 * Uyarı ve cihaz satırlarındaki şeker, ölçüm değil uyarı sınırıdır; onlar alınmaz.
 */
class ClarityFile implements ImportFormat {
    private static final String READING = "EGV";
    private static final Pattern CALIBRATION = Pattern.compile("[ck]alibr.*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LONG = Pattern.compile(".*(long|uzun|lang|lent|larga|lunga|prolong).*"), RAPID = Pattern.compile(".*(fast|rapid|rápid|hızlı|schnell|snel|short|kısa).*");

    @Override
    public boolean recognizes(CsvTable table) {
        if (table.rows().isEmpty()) return false;
        var header = table.rows().getFirst();
        return header.size() >= 13 && hasUnit(cell(header, glucoseColumn(header)))
                && (column(header, "Transmitter") >= 0 || table.rows().stream().anyMatch(r -> READING.equals(cell(r, 2))));
    }

    private static boolean hasUnit(String title) {
        return title.contains("mg/dL") || title.contains("mmol/L");
    }

    private static int glucoseColumn(List<String> header) {
        return at(header, "Glucose Value", 7);
    }

    private static int at(List<String> header, String name, int usual) {
        var found = column(header, name);
        return found < 0 ? usual : found;
    }

    @Override
    public ImportFile read(CsvTable table, ImportDates.Order order, Instant now) {
        var header = table.rows().getFirst();
        int time = at(header, "Timestamp", 1), type = at(header, "Event Type", 2), subtype = at(header, "Event Subtype", 3), patient = at(header, "Patient Info", 4);
        int glucose = glucoseColumn(header), insulin = at(header, "Insulin Value", 8), carbs = at(header, "Carb Value", 9);
        var mmol = header.get(glucose).contains("mmol/L");
        var data = table.rows().subList(1, table.rows().size());
        var file = new ImportFile(ImportFile.CLARITY);
        var name = data.stream().limit(5).filter(r -> cell(r, time).isEmpty()).map(r -> cell(r, patient)).filter(n -> n.matches(".*\\p{L}.*")).limit(2).toList();
        if (!name.isEmpty()) file.person = String.join(" ", name);
        var rows = new ImportRows(file, ImportDates.of(data.stream().map(r -> cell(r, time)).toList(), order, now), now);
        for (var row : data) {
            var event = cell(row, type);
            var reading = READING.equalsIgnoreCase(event);
            var calibration = CALIBRATION.matcher(event).matches();
            var dose = cell(row, insulin);
            var food = cell(row, carbs);
            if (!reading && !calibration && dose.isEmpty() && food.isEmpty()) continue;
            var at = rows.time(cell(row, time));
            if (at.isEmpty()) continue;
            if (reading) {
                if (cell(row, glucose).isEmpty()) file.skip(Skip.SENSOR_ERROR);
                else rows.sensor(at.get(), cell(row, glucose), mmol);
            } else if (calibration) rows.fingerstick(at.get(), cell(row, glucose), mmol);
            else {
                if (!dose.isEmpty()) dose(file, rows, at.get(), cell(row, subtype), dose);
                if (!food.isEmpty()) rows.meal(at.get(), food);
            }
        }
        return file;
    }

    /** Türü yazmayan insülin tahmin edilmez: uzun etkili doz hızlı etkili sayılırsa etkisi süren insülin yanlış çıkar. */
    private static void dose(ImportFile file, ImportRows rows, Instant at, String subtype, String units) {
        var kind = subtype.toLowerCase(Locale.ROOT);
        if (LONG.matcher(kind).matches()) rows.dose(at, CareRules.LONG_ACTING, "", units, "manual");
        else if (RAPID.matcher(kind).matches()) rows.dose(at, "bolus", "", units, "manual");
        else file.skip(Skip.INSULIN_KIND);
    }
}
