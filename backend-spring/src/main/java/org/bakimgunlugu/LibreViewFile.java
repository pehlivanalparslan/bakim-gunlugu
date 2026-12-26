package org.bakimgunlugu;

import static org.bakimgunlugu.CsvTable.cell;
import static org.bakimgunlugu.CsvTable.column;

import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.bakimgunlugu.ImportFile.Skip;

/** LibreView dosyası. İlk satır dosya bilgisi, ikinci satır başlıktır; başlığın dili tanınmıyorsa sütunun yeri kullanılır. */
class LibreViewFile implements ImportFormat {
    private static final int HEADER_WITHIN = 5;

    /** Glikoz sütunları yan yana iki tane olan ilk satır; yoksa -1. */
    private static int headerRow(CsvTable table) {
        return IntStream.range(0, Math.min(HEADER_WITHIN, table.rows().size())).filter(i -> {
            var row = table.rows().get(i);
            return hasUnit(cell(row, at(row, "Historic Glucose", 4))) && hasUnit(cell(row, at(row, "Scan Glucose", 5)));
        }).findFirst().orElse(-1);
    }

    private static boolean hasUnit(String title) {
        return title.contains("mg/dL") || title.contains("mmol/L");
    }

    private static int at(List<String> header, String name, int usual) {
        var found = column(header, name);
        return found < 0 ? usual : found;
    }

    @Override
    public boolean recognizes(CsvTable table) {
        return headerRow(table) >= 0;
    }

    @Override
    public ImportFile read(CsvTable table, ImportDates.Order order, Instant now) {
        var headerRow = headerRow(table);
        var header = table.rows().get(headerRow);
        int time = at(header, "Device Timestamp", 2), type = at(header, "Record Type", 3), historic = at(header, "Historic Glucose", 4), scan = at(header, "Scan Glucose", 5);
        int rapidMark = at(header, "Non-numeric Rapid", 6), rapid = at(header, "Rapid-Acting Insulin", 7), foodMark = at(header, "Non-numeric Food", 8);
        int carbs = at(header, "Carbohydrates (grams)", 9), servings = at(header, "Carbohydrates (servings)", 10);
        int longMark = at(header, "Non-numeric Long", 11), longActing = at(header, "Long-Acting Insulin", 12);
        int notes = at(header, "Notes", 13), strip = at(header, "Strip Glucose", 14), ketone = at(header, "Ketone", 15);
        int meal = at(header, "Meal Insulin", 16), correction = at(header, "Correction Insulin", 17);
        var mmol = header.get(historic).contains("mmol/L");
        var data = table.rows().subList(headerRow + 1, table.rows().size());
        var file = new ImportFile(ImportFile.LIBREVIEW);
        if (headerRow > 0 && table.rows().getFirst().size() > 4 && !cell(table.rows().getFirst(), 4).isBlank()) file.person = cell(table.rows().getFirst(), 4);
        var rows = new ImportRows(file, ImportDates.of(data.stream().map(r -> cell(r, time)).toList(), order, now), now);
        for (var row : data) {
            if (row.stream().allMatch(String::isEmpty)) continue;
            var at = rows.time(cell(row, time)).orElse(null);
            if (at == null) continue;
            var glucose = cell(row, historic).isEmpty() ? cell(row, scan) : cell(row, historic);
            if (!glucose.isEmpty()) rows.sensor(at, glucose, mmol);
            else if (List.of("0", "1").contains(cell(row, type))) file.skip(Skip.SENSOR_ERROR);
            if (!cell(row, strip).isEmpty()) rows.fingerstick(at, cell(row, strip), mmol);
            // Miktarı sayıyla yazılmamış doz da verilmiştir; sıfır sayılmaz.
            if (!cell(row, rapid).isEmpty()) rows.dose(at, "bolus", "", cell(row, rapid), "manual");
            else if (!cell(row, rapidMark).isEmpty() || !cell(row, meal).isEmpty() || !cell(row, correction).isEmpty()) rows.unknownDose(at, "bolus", "manual");
            if (!cell(row, longActing).isEmpty()) rows.dose(at, CareRules.LONG_ACTING, "", cell(row, longActing), "manual");
            else if (!cell(row, longMark).isEmpty()) rows.unknownDose(at, CareRules.LONG_ACTING, "manual");
            if (!cell(row, carbs).isEmpty()) rows.meal(at, cell(row, carbs));
            else if (!cell(row, foodMark).isEmpty() || !cell(row, servings).isEmpty()) file.items.add(ImportFile.Item.meal(at, null));
            if (!cell(row, ketone).isEmpty()) file.skip(Skip.KETONE);
            if (!cell(row, notes).isEmpty()) file.skip(Skip.NOTE);
        }
        return file;
    }
}
