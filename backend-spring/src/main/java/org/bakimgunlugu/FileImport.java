package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.bakimgunlugu.Glucose.Reading;
import org.bakimgunlugu.ImportDates.Order;
import org.bakimgunlugu.ImportedRecords.Stored;
import org.bakimgunlugu.Model.Event;
import org.springframework.stereotype.Service;

/** Clarity, LibreView ve CareLink dosyalarının ön izlemesi ve günlüğe eklenmesi. Dosyanın kendisi saklanmaz. */
@Service
class FileImport {
    /** found = added + known. known: günlükte zaten var. */
    record Line(String title, int found, int added, int known) {}

    record Skipped(String text, int count) {}

    /** Gün ve ayın sırası dosyadan anlaşılamadı; o sırayla okununca ilk ve son gün. */
    record DateChoice(Order order, String from, String to) {}

    /**
     * dateChoices doluysa kişi seçmeden hiçbir şey okunmamıştır.
     * low, high: sayı yerine "Low" veya "High" yazan ölçümler.
     * possibleDuplicates: kaydettikten sonra başka bir dozun kopyası olabileceği için toplama girmeyenler.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String source, String person, String from, String to, List<DateChoice> dateChoices, List<Line> lines, int added, int low, int high,
            List<Skipped> skipped, Integer possibleDuplicates) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Imported(String source, int readings, int records, String from, String to) {}

    private final Diary diary;
    private final Glucose glucose;
    private final ImportedRecords imported;

    FileImport(Diary diary, Glucose glucose, ImportedRecords imported) {
        this.diary = diary;
        this.glucose = glucose;
        this.imported = imported;
    }

    View preview(byte[] bytes, Order order, Instant now) {
        try {
            var file = read(bytes, order, now);
            return view(file, fresh(file), ImportMatch.of(file, diary.events(), now), null);
        } catch (ImportDates.Ambiguous e) {
            return new View(null, null, null, null, Stream.of(Order.values()).map(o -> choice(o, e.texts)).toList(), List.of(), 0, 0, 0, List.of(), null);
        }
    }

    /** Yarıda kalırsa yeniden denemek güvenlidir: eklenmiş kayıtlar ikinci kez eklenmez. */
    View save(byte[] bytes, Order order, Instant now) {
        ImportFile file;
        try {
            file = read(bytes, order, now);
        } catch (ImportDates.Ambiguous e) {
            throw ImportFile.problem(tr("Dosyadaki tarihlerde önce günün mü ayın mı yazdığını seçin"));
        }
        var fresh = fresh(file);
        // Kopya sayılanlar da saklanır; hangisinin gösterileceğine okurken karar verilir (Glucose.withoutCopies).
        if (!file.readings.isEmpty()) glucose.add(file.source, file.readings, now);
        var match = new ImportMatch.Result[1];
        diary.addImported(file.source, events -> {
            match[0] = ImportMatch.of(file, events, now);
            return match[0].fresh();
        });
        return view(file, fresh, match[0], duplicates(match[0].fresh()));
    }

    /** Dosyadan alınmış kayıtlar, kaynağa göre. */
    List<Imported> list() {
        var records = imported.days();
        var readings = glucose.sources();
        return ImportFile.SOURCES.stream().map(source -> {
            var ofSource = records.stream().filter(d -> d.source().equals(source)).toList();
            var days = new TreeSet<String>();
            ofSource.forEach(d -> days.add(d.day()));
            var counts = readings.getOrDefault(source, Map.of());
            days.addAll(counts.keySet());
            return days.isEmpty() ? null : new Imported(source, counts.values().stream().mapToInt(Integer::intValue).sum(),
                    ofSource.stream().mapToInt(d -> d.records().size()).sum(), days.first(), days.last());
        }).filter(Objects::nonNull).toList();
    }

    void delete(String source) {
        if (!ImportFile.SOURCES.contains(source)) throw ImportFile.problem(tr("Bu kaynaktan dosya aktarılmadı"));
        glucose.deleteSource(source);
        diary.deleteImported(source);
    }

    private static ImportFile read(byte[] bytes, Order order, Instant now) {
        var file = ImportFile.read(bytes, order, now);
        var kept = new HashMap<Long, Reading>();
        // Aynı ana iki değer yazıldıysa düşük olan kalır; düşük ölçüm kaybolmamalıdır.
        for (var r : file.readings) kept.merge(r.at().getEpochSecond(), r, (a, b) -> a.mgDl() <= b.mgDl() ? a : b);
        file.readings.clear();
        file.readings.addAll(kept.values());
        if (file.readings.isEmpty() && file.items.isEmpty() && file.skipped.isEmpty()) throw ImportFile.problem(tr("Dosyada aktarılabilecek kayıt yok"));
        return file;
    }

    /** Raporu değiştirecek, yani günlükte aynı anda ölçümü olmayan ölçümlerin sayısı. */
    private int fresh(ImportFile file) {
        var stored = glucose.on(file.readings.stream().map(r -> Glucose.day(r.at())).collect(Collectors.toSet()));
        var same = new HashSet<Instant>();
        var near = new TreeSet<Instant>();
        for (var r : stored) (r.source().equals(file.source) ? same : near).add(r.at());
        return (int) file.readings.stream().filter(r -> !same.contains(r.at()) && !Glucose.isNear(near, r.at())).count();
    }

    private int duplicates(List<Stored> added) {
        var ids = added.stream().map(Stored::id).collect(Collectors.toSet());
        return (int) diary.events().stream().filter(e -> e.possibleDuplicateOf() != null && (ids.contains(e.id()) || ids.contains(e.possibleDuplicateOf())))
                .map(Event::id).distinct().count();
    }

    private static View view(ImportFile file, int fresh, ImportMatch.Result match, Integer duplicates) {
        var lines = new ArrayList<Line>();
        if (!file.readings.isEmpty()) lines.add(new Line(tr("Sensör ölçümü"), file.readings.size(), fresh, file.readings.size() - fresh));
        add(lines, tr("Parmak ucu ölçümü"), match, "fingerstick", null);
        add(lines, tr("Öğün karbonhidratı"), match, "meal", null);
        add(lines, tr("Hızlı etkili insülin dozu"), match, "insulin", "bolus");
        add(lines, tr("Otomatik mikrobolus"), match, "insulin", "microbolus");
        add(lines, tr("Uzun etkili insülin dozu"), match, "insulin", CareRules.LONG_ACTING);
        var days = Stream.concat(file.readings.stream().map(Reading::at), file.items.stream().map(ImportFile.Item::at)).map(t -> Glucose.day(t).toString()).sorted().toList();
        return new View(file.source, file.person, days.isEmpty() ? null : days.getFirst(), days.isEmpty() ? null : days.getLast(), null, lines,
                lines.stream().mapToInt(Line::added).sum(), file.low, file.high,
                file.skipped.entrySet().stream().map(s -> new Skipped(trOf(s.getKey().text), s.getValue())).toList(), duplicates);
    }

    private static void add(List<Line> lines, String title, ImportMatch.Result match, String type, String delivery) {
        int known = count(match.known(), type, delivery), added = count(match.fresh(), type, delivery);
        if (known + added > 0) lines.add(new Line(title, known + added, added, known));
    }

    private static int count(List<Stored> records, String type, String delivery) {
        return (int) records.stream().filter(r -> r.type().equals(type) && (delivery == null || delivery.equals(r.delivery()))).count();
    }

    private static DateChoice choice(Order order, List<String> texts) {
        var dates = new ImportDates(order);
        var days = texts.stream().map(t -> Glucose.day(dates.at(t).orElseThrow()).toString()).sorted().toList();
        return new DateChoice(order, days.getFirst(), days.getLast());
    }
}
