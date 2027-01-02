package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bakimgunlugu.FamilyFeedModel.Item;
import org.bakimgunlugu.FamilyFeedModel.Live;
import org.bakimgunlugu.FamilyFeedModel.MessageInput;
import org.bakimgunlugu.FamilyFeedModel.News;
import org.bakimgunlugu.FamilyFeedModel.NewsItem;
import org.bakimgunlugu.FamilyFeedModel.NewsView;
import org.bakimgunlugu.FamilyFeedModel.Quote;
import org.bakimgunlugu.FamilyFeedModel.View;
import org.bakimgunlugu.FamilyFeedStore.Row;
import org.bakimgunlugu.FamilyFeedStore.Topic;
import org.bakimgunlugu.Model.Event;
import org.bakimgunlugu.TaskModel.Who;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Aile akışı: günlükteki ölçüm, öğün, doz ve görevlerin kişinin izinleriyle süzülmüş, zaman sırasındaki görünümü ve kişilerin mesajları.
 * Kayıtlar kendi yerinden okunur, kopyaları tutulmaz; mesaj hiçbir zaman doz veya öğün kaydı oluşturmaz.
 */
@Component
class FamilyFeed {
    private static final int MAX_TEXT = 1000, QUOTED = 80;
    /** Bundan geç gelen kayıtta ne zaman ulaştığı da yazılır. */
    private static final Duration LATE = Duration.ofMinutes(15);
    /** Eski günlerin kayıtlarını sonradan giren kişi ötekilere bildirim yağdırmaz. */
    private static final Duration RECENT = Duration.ofHours(3);
    /** Saniyeye yuvarlanan kaydın iki sorgunun arasında kaybolmaması için son anlar sonraki sorguya kalır. */
    private static final Duration SETTLE = Duration.ofSeconds(2);
    private static final int LOW = 70;
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm"), DAY_HOUR = DateTimeFormatter.ofPattern("d.MM HH:mm");
    private static final Pattern DOSE = Pattern.compile("\\d+(?:[.,]\\d+)?\\s*(?:ü|u|iu|ünite|unite|units?)(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Akıştaki satır ve ona yanıtın kime görüneceği. also: birleşen kayıtların eski kimlikleri. */
    private record Entry(Item item, Instant arrived, Who by, News news, Topic topic, List<String> also) {
        boolean is(String id) {
            return item.id().equals(id) || also.contains(id);
        }
    }

    private final FamilyFeedStore store;
    private final Diary diary;
    private final Glucose glucose;
    private final Tasks tasks;
    private final MealPhotos photos;
    private final Settings settings;
    private final Members members;
    private final PhoneAlerts phones;
    private final Clock clock;

    FamilyFeed(FamilyFeedStore store, Diary diary, Glucose glucose, Tasks tasks, MealPhotos photos, Settings settings, Members members, PhoneAlerts phones, Clock clock) {
        this.store = store;
        this.diary = diary;
        this.glucose = glucose;
        this.tasks = tasks;
        this.photos = photos;
        this.settings = settings;
        this.members = members;
        this.phones = phones;
        this.clock = clock;
    }

    // Görünüm

    View view(Person person, String day) {
        var now = now();
        var today = Glucose.day(now);
        var date = day == null ? today : date(day);
        requireDay(person, date, today);
        var items = entries(person, date, today).stream().map(Entry::item).sorted(Comparator.comparing((Item i) -> CareRules.instant(i.at())).thenComparing(Item::id)).toList();
        var hidden = Stream.of(Permission.GLUCOSE, Permission.INSULIN, Permission.MEALS, Permission.TASKS).filter(p -> !person.may(p)).map(Permission::code).toList();
        return new View(date.toString(), today.toString(), CareRules.iso(now), person.may(Permission.GLUCOSE) ? live(today, now) : null,
                members.with(Permission.FEED).stream().map(Person::name).toList(), hidden.isEmpty() ? null : hidden, items);
    }

    private Live live(LocalDate today, Instant now) {
        var readings = glucose.between(today.minusDays(1), today);
        if (readings.isEmpty()) return null;
        var last = readings.getLast();
        return new Live(last.mgDl(), CareRules.iso(last.at()), last.at().isBefore(now.minus(LiveReading.STALE)));
    }

    /** Kişinin o gün görebileceği her şey. */
    private List<Entry> entries(Person person, LocalDate date, LocalDate today) {
        var days = new HashMap<LocalDate, List<Entry>>();
        days.put(date, records(person, date));
        var rows = new HashMap<LocalDate, List<Row>>();
        rows.put(date, store.of(date));
        var result = new ArrayList<>(days.get(date));
        for (var row : rows.get(date)) {
            if (row.signal() != null) {
                if (person.may(Permission.GLUCOSE)) result.add(signal(row, person));
            } else if (row.topic() == null) {
                result.add(message(row, person, null));
            } else if (seesTopic(person, row.topic(), today)) {
                var topicDay = LocalDate.parse(row.topic().day());
                var quote = quote(row.topic(), days.computeIfAbsent(topicDay, d -> records(person, d)), rows.computeIfAbsent(topicDay, store::of), person);
                result.add(message(row, person, quote));
            }
        }
        return result;
    }

    /** Yanıt, konusunu göremeyen kişiye de görünmez: metni konunun içeriğini söyleyebilir. */
    private boolean seesTopic(Person person, Topic topic, LocalDate today) {
        if (!person.may(topic.needs().toArray(Permission[]::new))) return false;
        if (!topic.day().equals(today.toString()) && !person.may(Permission.HISTORY)) return false;
        if (topic.task() != null && !tasks.visible(person, topic.task())) return false;
        // Kayıt sonradan başka türe çevrilmiş olabilir.
        return diary.events().stream().filter(e -> ("event:" + e.id()).equals(topic.id())).allMatch(e -> person.may(DayController.shows(e.type())));
    }

    private static Quote quote(Topic topic, List<Entry> records, List<Row> rows, Person person) {
        return Stream.concat(records.stream(), rows.stream().map(r -> r.signal() != null ? signal(r, person) : message(r, person, null)))
                .filter(e -> e.is(topic.id())).findFirst()
                .map(e -> new Quote(e.item().id(), topic.day(), e.item().kind().equals("message") ? e.item().by() + ": " + shortened(e.item().title()) : e.item().title(), e.item().at()))
                .orElseGet(() -> new Quote(topic.id(), topic.day(), topic.id().startsWith("message:") ? tr("Silinmiş mesaj") : tr("Silinmiş kayıt"), null));
    }

    private static String shortened(String text) {
        return text.codePointCount(0, text.length()) <= QUOTED ? text : text.substring(0, text.offsetByCodePoints(0, QUOTED)) + "…";
    }

    private static Entry message(Row row, Person person, Quote quote) {
        var id = "message:" + row.id();
        var at = Instant.ofEpochMilli(row.at());
        var mine = row.by().id().equals(person.id());
        var topic = row.topic() == null ? new Topic(id, row.day(), List.of(), null) : new Topic(id, row.day(), row.topic().needs(), row.topic().task());
        return new Entry(new Item(id, "message", CareRules.iso(at), row.text(), null, null, null, row.by().name(), mine, null, null, null, null, quote,
                DOSE.matcher(row.text()).find() ? true : null, mine || person.isOwner() ? true : null), at, row.by(), News.MESSAGE, topic, List.of());
    }

    private static Entry signal(Row row, Person person) {
        var help = row.signal() == Attention.Kind.HELP;
        var at = Instant.ofEpochMilli(row.at());
        // Bildirimi uyarı kanalından ayrıca gider; akış onu ikinci kez haber vermez.
        return entry("attention:" + row.id(), "attention", at, help ? tr("{0} bakmanızı istiyor", row.by().name()) : tr("{0} ilgileniyor", row.by().name()),
                help ? null : tr("Şeker verildiği anlamına gelmez"), null, help ? "help" : null, row.by(), person, null, null, null, null, at, null, row.day(), List.of(Permission.GLUCOSE), null);
    }

    /** Günlükte ve görevlerde duran kayıtlar. */
    private List<Entry> records(Person person, LocalDate date) {
        var result = new ArrayList<Entry>();
        var day = date.toString();
        var target = settings.target();
        if (person.may(Permission.GLUCOSE)) {
            var hours = new TreeMap<Instant, List<Glucose.Reading>>();
            glucose.between(date, date).forEach(r -> hours.computeIfAbsent(r.at().truncatedTo(ChronoUnit.HOURS), h -> new ArrayList<>()).add(r));
            hours.forEach((hour, readings) -> result.add(sensor(hour, readings.stream().map(Glucose.Reading::mgDl).toList(), readings.getLast().at(), person, day, target)));
        }
        var all = person.may(Permission.MEALS) ? photos.all() : Map.<String, List<String>>of();
        var micro = new TreeMap<Instant, List<Event>>();
        var sensor = new TreeMap<Instant, List<Event>>();
        for (var e : CareRules.eventsOf(diary.events(), date)) {
            if (!person.may(DayController.shows(e.type()))) continue;
            var at = CareRules.instant(e.effectiveAt());
            var late = e.arrivedAt() != null && CareRules.instant(e.arrivedAt()).isAfter(at.plus(LATE)) ? e.arrivedAt() : null;
            switch (e.type()) {
                case "sensor" -> sensor.computeIfAbsent(at.truncatedTo(ChronoUnit.HOURS), h -> new ArrayList<>()).add(e);
                case "fingerstick" -> result.add(event(e, at, tr("Parmak ucu: {0} mg/dL", e.value()), null, late(e, at, late), tone(e.value(), e.value(), target), person, late, null, day));
                case "meal" -> result.add(event(e, at, e.name() == null ? tr("Öğün") : e.name(), e.consumedCarbsG() == null ? tr("Karbonhidrat bilinmiyor") : tr("{0} g karbonhidrat", number(e.consumedCarbsG())),
                        late(e, at, late), null, person, late, all.get(e.id()), day));
                default -> {
                    if ("microbolus".equals(e.delivery())) micro.computeIfAbsent(at.truncatedTo(ChronoUnit.HOURS), h -> new ArrayList<>()).add(e);
                    // Bazal dilimler ve verilmemiş öneriler akışı doldurmaz; günlük ekranındadır.
                    else if (!"basal".equals(e.delivery()) && !"recommended".equals(e.status())) result.add(dose(e, at, person, late, day));
                }
            }
        }
        // Yalnız örnek kipte: sensör ölçümleri örnek kayıtların içindedir.
        sensor.forEach((hour, events) -> {
            var ordered = events.stream().sorted(Comparator.comparing((Event e) -> CareRules.instant(e.effectiveAt()))).toList();
            result.add(sensor(hour, ordered.stream().map(Event::value).toList(), CareRules.instant(ordered.getLast().effectiveAt()), person, day, target));
        });
        micro.forEach((hour, events) -> result.add(micro(hour, events, person, day)));
        if (person.may(Permission.TASKS)) {
            for (var s : tasks.steps(person)) {
                if (!CareRules.day(s.at()).equals(date) || s.insulin() && !person.may(Permission.INSULIN)) continue;
                var at = CareRules.instant(s.at());
                result.add(entry("task:" + s.task() + ":" + s.step(), "task", at, s.by().name() + " " + s.text(), s.title(), null, null, s.by(), person, null, null, null, null, at, News.TASK, day,
                        s.insulin() ? List.of(Permission.TASKS, Permission.INSULIN) : List.of(Permission.TASKS), s.task()));
            }
        }
        return result;
    }

    private static Entry sensor(Instant hour, List<Integer> values, Instant last, Person person, String day, Target target) {
        int min = values.stream().min(Integer::compare).orElseThrow(), max = values.stream().max(Integer::compare).orElseThrow();
        var title = values.size() == 1 ? tr("Sensör: {0} mg/dL", sensorValue(min)) : tr("Sensör: {0} → {1} mg/dL", sensorValue(values.getFirst()), sensorValue(values.getLast()));
        var detail = values.size() == 1 ? null : tr("En düşük {0}, en yüksek {1}", sensorValue(min), sensorValue(max));
        return entry("glucose:" + CareRules.iso(hour), "glucose", last, title, detail, null, tone(min, max, target), null, person, null, null, null, values, last, null, day, List.of(Permission.GLUCOSE), null);
    }

    /** Sensör 40-400 dışında sayı vermez; kaynaklar bu durumda 39 ve 401 gönderir. */
    private static String sensorValue(int mgDl) {
        return mgDl < 40 ? tr("40 altı") : mgDl > 400 ? tr("400 üstü") : String.valueOf(mgDl);
    }

    private static String tone(int min, int max, Target target) {
        return min < LOW || min < target.lowMgDl() ? "low" : max > target.highMgDl() ? "high" : null;
    }

    private static Entry dose(Event e, Instant at, Person person, String late, String day) {
        var name = CareRules.LONG_ACTING.equals(e.delivery()) ? tr("Uzun etkili insülin") : tr("Bolus");
        var given = e.deliveredUnits();
        String title, check = null;
        if ("conflict".equals(e.verification())) {
            title = tr("{0}: verilen miktar belirsiz", name);
            check = tr("Kaynaklar farklı miktar bildiriyor. Toplama katılmadı");
        } else if ("started".equals(e.status())) {
            title = e.requestedUnits() == null ? tr("{0}: miktarı henüz kesinleşmedi", name) : tr("{0}: {1} ünite istendi", name, number(e.requestedUnits()));
            check = tr("Ne kadarının verildiği henüz kesin değil. Toplama katılmadı");
        } else if (given == null) {
            title = "cancelled".equals(e.status()) ? tr("{0} iptal edildi", name) : tr("{0}: verilen miktar bilinmiyor", name);
            check = tr("Toplama katılmadı");
        } else {
            title = tr("{0}: {1} ünite", name, number(given));
            if (e.possibleDuplicateOf() != null) check = tr("Aynı dozun ikinci kaydı olabilir. Toplama katılmadı");
            else if ("cancelled".equals(e.status())) check = tr("İptal edilen dozun bildirilen miktarı. Toplama katılmadı");
            else if ("partial".equals(e.status()) && e.requestedUnits() != null) check = tr("Kısmen verildi; {0} ünite istenmişti", number(e.requestedUnits()));
        }
        var note = Stream.of(check, late(e, at, late)).filter(Objects::nonNull).reduce((a, b) -> a + ". " + b).orElse(null);
        return event(e, at, title, e.source().shown().name(), note, check == null ? null : "check", person, late, null, day);
    }

    private static Entry micro(Instant hour, List<Event> events, Person person, String day) {
        var known = events.stream().filter(e -> "verified".equals(e.verification()) && e.possibleDuplicateOf() == null && List.of("completed", "partial").contains(e.status()) && e.deliveredUnits() != null).toList();
        var milli = known.stream().mapToLong(e -> Math.round(e.deliveredUnits() * 1000)).sum();
        var last = events.stream().map(e -> CareRules.instant(e.effectiveAt())).max(Comparator.naturalOrder()).orElseThrow();
        var unknown = events.size() - known.size();
        return entry("micro:" + CareRules.iso(hour), "insulin", last, known.isEmpty() ? tr("Otomatik mikro boluslar: miktarı kesinleşmedi") : tr("Otomatik mikro boluslar: {0} ünite", number(milli / 1000.0)),
                tr("{0} kayıt", events.size()), unknown == 0 ? null : tr("{0} kaydın miktarı kesin değil, bu sayıya katılmadı", unknown), unknown == 0 ? null : "check", null, person,
                null, null, null, null, last, null, day, List.of(Permission.INSULIN), null);
    }

    private static Entry event(Event e, Instant at, String title, String detail, String note, String tone, Person person, String late, List<String> photos, String day) {
        var manual = "manual".equals(e.source().kind()) && Boolean.TRUE.equals(e.editable());
        var arrived = e.arrivedAt() == null ? at : CareRules.instant(e.arrivedAt());
        var news = e.addedBy() != null && !at.isBefore(arrived.minus(RECENT)) ? News.ofEntry(e.type()) : null;
        var entry = entry("event:" + e.id(), e.type(), at, title, detail, note, tone, e.addedBy(), person, late, manual ? e.id() : null, photos, null, arrived, news, day,
                List.of(DayController.shows(e.type())), null);
        // Elle girilen doz sonradan gelen pompa kaydıyla birleşince kimliği değişir; ona yazılmış yanıt kaydını kaybetmesin.
        var also = e.mergedFrom() == null ? List.<String>of() : e.mergedFrom().stream().map(m -> "event:" + m.sourceEventId()).toList();
        return new Entry(entry.item(), entry.arrived(), entry.by(), entry.news(), entry.topic(), also);
    }

    private static Entry entry(String id, String kind, Instant at, String title, String detail, String note, String tone, Who by, Person person, String late, String entry,
            List<String> photos, List<Integer> values, Instant arrived, News news, String day, List<Permission> needs, String task) {
        return new Entry(new Item(id, kind, CareRules.iso(at), title, detail, note, tone, by == null ? null : by.name(), by != null && by.id().equals(person.id()), late, entry, photos, values, null, null, null),
                arrived, by, news, new Topic(id, day, needs, task), List.of());
    }

    private static String late(Event e, Instant at, String arrived) {
        if (arrived == null) return null;
        var came = CareRules.instant(arrived);
        if ("manual".equals(e.source().kind())) return tr("Saat {0} için; günlüğe {1} zamanında eklendi", HOUR.format(at.atOffset(CareRules.TURKEY)), DAY_HOUR.format(came.atOffset(CareRules.TURKEY)));
        return tr("Geç geldi: saat {0} için, günlüğe {1} sonra, {2} zamanında ulaştı", HOUR.format(at.atOffset(CareRules.TURKEY)), length(Duration.between(at, came)), DAY_HOUR.format(came.atOffset(CareRules.TURKEY)));
    }

    private static String length(Duration time) {
        if (time.toDays() >= 2) return tr("{0} gün", time.toDays());
        return time.toHours() == 0 ? tr("{0} dakika", time.toMinutes()) : tr("{0} sa {1} dk", time.toHours(), time.toMinutesPart());
    }

    private static String number(double value) {
        return new BigDecimal(String.valueOf(Math.round(value * 1000) / 1000.0)).stripTrailingZeros().toPlainString().replace(".", Texts.decimal());
    }

    // Mesajlar

    /** Yanıtı kaybolan istek aynı kimlikle yinelenince ikinci mesaj oluşmaz. Yazılmış mesaj değiştirilmez, silinebilir. */
    void write(Person person, UUID uuid, MessageInput input) {
        var text = input.text() == null ? "" : input.text().strip();
        if (text.isEmpty() || text.length() > MAX_TEXT) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Mesaj 1 ile {0} karakter arasında olmalı", MAX_TEXT));
        var now = clock.instant();
        var today = Glucose.day(now);
        var id = uuid.toString();
        var old = store.find(id);
        if (old.isPresent()) {
            if (old.get().by().id().equals(person.id()) && text.equals(old.get().text())) return;
            throw new ResponseStatusException(HttpStatus.CONFLICT, tr("Bu kimlikle başka bir mesaj var"));
        }
        var topic = input.replyTo() == null ? null : topic(person, input.replyTo(), today);
        if (!store.add(new Row(id, today.toString(), now.toEpochMilli(), new Who(person.id(), person.name()), text, null, topic))) return;
        announce(person, News.MESSAGE, reader -> topic == null || seesTopic(reader, topic, today));
    }

    private Topic topic(Person person, FamilyFeedModel.ReplyTo to, LocalDate today) {
        if (to.id() == null || to.day() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Yanıtın konusu eksik"));
        var date = date(to.day());
        requireDay(person, date, today);
        return entries(person, date, today).stream().filter(e -> e.is(to.id())).findFirst().map(Entry::topic)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, tr("Yanıtladığınız kayıt artık yok")));
    }

    /** Kişi kendi mesajını, günlük sahibi her mesajı silebilir. Göremediği mesajın varlığı söylenmez. */
    void delete(Person person, UUID uuid) {
        var row = store.find(uuid.toString()).filter(r -> r.signal() == null).orElse(null);
        if (row == null || !person.isOwner() && !row.by().id().equals(person.id())) {
            if (row == null) return;
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, tr("Yalnız kendi mesajınızı silebilirsiniz"));
        }
        store.delete(row.id());
    }

    void signal(Person person, Attention.Kind kind) {
        var now = clock.instant();
        store.add(new Row(FamilyFeedStore.newId(), Glucose.day(now).toString(), now.toEpochMilli(), new Who(person.id(), person.name()), null, kind, null));
    }

    /** Haberini geri alan kişinin süren haberi akıştan da kalkar; bitmiş haberler geçmişte kalır. */
    void withdrawSignal(Person person) {
        var now = clock.instant();
        var from = now.minus(Attention.LIFE);
        Stream.of(Glucose.day(from), Glucose.day(now)).distinct().flatMap(d -> store.of(d).stream())
                .filter(r -> r.signal() != null && r.by().id().equals(person.id()) && r.at() > from.toEpochMilli())
                .max(Comparator.comparing(Row::at)).ifPresent(r -> store.delete(r.id()));
    }

    // Bildirimler

    FamilyFeedStore.Choice choice(Person person) {
        return store.choice(person.id());
    }

    void choose(Person person, FamilyFeedStore.Choice choice) {
        if (choice.messages() == null || choice.records() == null || choice.tasks() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Bildirim seçimi eksik"));
        store.saveChoice(person.id(), choice);
    }

    /** Elle yeni eklenen kayıt. Pompadan kendiliğinden gelen doz bildirilmez. */
    void entryAdded(Person person, EntryInput entry) {
        if (entry.effectiveAt().toInstant().isBefore(clock.instant().minus(RECENT))) return;
        announce(person, News.ofEntry(entry.type()), reader -> reader.may(DayController.shows(entry.type())));
    }

    void taskChanged(Person person, UUID task) {
        var insulin = tasks.steps(person).stream().anyMatch(s -> s.task().equals(task.toString()) && s.insulin());
        announce(person, News.TASK, reader -> reader.may(Permission.TASKS) && (!insulin || reader.may(Permission.INSULIN)) && tasks.visible(reader, task.toString()));
    }

    private void announce(Person sender, News news, Predicate<Person> sees) {
        phones.feed(sender, reader -> reader.may(Permission.FEED) && news.wanted(store.choice(reader.id())) && sees.test(reader), () -> news.title(sender.name()));
    }

    /** Kendi sorup bildirim gösteren telefon için: after'dan sonra başkasının eklediği, bu kişinin görebildiği ve istediği haberler. */
    NewsView news(Person person, String after) {
        var until = now().minus(SETTLE);
        Instant from;
        try {
            from = after == null ? until : CareRules.instant(after);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("after bir zaman olmalı"));
        }
        var choice = store.choice(person.id());
        var today = Glucose.day(until);
        // Gece yarısından hemen önceki haber kaybolmasın; başlıkta içerik olmadığı için geçmiş izni gerekmez.
        var found = Stream.of(today.minusDays(1), today).filter(d -> !d.isBefore(Glucose.day(from))).flatMap(d -> entries(person, d, today).stream())
                .filter(e -> e.news() != null && e.news().wanted(choice) && !e.by().id().equals(person.id()))
                .filter(e -> {
                    var arrived = e.arrived().truncatedTo(ChronoUnit.SECONDS);
                    return arrived.isAfter(from) && !arrived.isAfter(until);
                })
                .sorted(Comparator.comparing(Entry::arrived)).map(e -> new NewsItem(e.item().id(), e.news().title(e.by().name()))).toList();
        return new NewsView(CareRules.iso(until), found);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private static void requireDay(Person person, LocalDate date, LocalDate today) {
        if (!date.equals(today)) person.require(Permission.HISTORY, tr("Geçmiş günler sizinle paylaşılmıyor"));
    }

    private static LocalDate date(String day) {
        return DayController.date(day).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, tr("Gün YYYY-MM-DD biçiminde olmalı")));
    }
}
