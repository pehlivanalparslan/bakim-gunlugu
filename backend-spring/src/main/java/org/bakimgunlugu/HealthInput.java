package org.bakimgunlugu;

import static org.bakimgunlugu.CareInput.require;
import static org.bakimgunlugu.Texts.tr;
import static org.bakimgunlugu.Texts.trOf;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.bakimgunlugu.HealthModel.Measure;
import org.bakimgunlugu.HealthModel.MeasureType;

/** Belge ve ölçü girişleri. Sınırlar yalnız yazım hatasını yakalar; tıbbi değerlendirme değildir. */
final class HealthInput {
    private static final LocalDate EARLIEST = LocalDate.of(1990, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(2100, 1, 1);
    private static final int MAX_NAME = 100;
    private static final int MAX_TEXT = 500;
    private static final int MAX_UNIT = 20;
    private static final int MAX_IMPORT = 2000;
    private static final int MAX_NOTICE_DAYS = 365;

    private HealthInput() {}

    record DocumentInput(String type, String title, LocalDate issued, LocalDate validUntil, String institution, String notes, Integer noticeDays) {
        void check(LocalDate today) {
            require(type != null && HealthFile.DOCUMENTS.containsKey(type), tr("Belge türü seçilmeli"));
            require(title == null || title.length() <= MAX_NAME, tr("Belgenin adı en çok 100 karakter olmalı"));
            require(institution == null || institution.length() <= MAX_NAME, tr("Kurum adı en çok 100 karakter olmalı"));
            require(notes == null || notes.length() <= MAX_TEXT, tr("Not en çok 500 karakter olmalı"));
            if (issued != null) checkDay(issued, today);
            require(validUntil == null || !validUntil.isBefore(issued == null ? EARLIEST : issued) && validUntil.isBefore(LATEST),
                    tr("Bitiş tarihi belge tarihinden önce olamaz"));
            require(noticeDays == null || CareInput.within(noticeDays, 1, MAX_NOTICE_DAYS), tr("Hatırlatma 1 ile 365 gün önce arasında olmalı"));
        }
    }

    record MeasureInput(String type, LocalDate day, BigDecimal value, BigDecimal value2, String name, String unit, BigDecimal low, BigDecimal high) {
        void check(LocalDate today) {
            var kind = kind(type);
            require(day != null, tr("Tarih gerekli"));
            checkDay(day, today);
            checkValues(kind, value, value2);
            var other = type.equals(HealthFile.OTHER_LAB);
            require(other == (filled(name) && filled(unit)) && (other || name == null && unit == null), tr("Ad ve birim yalnız diğer tahlilde ve birlikte yazılır"));
            require(!other || name.length() <= MAX_NAME && unit.length() <= MAX_UNIT, tr("Ad en çok 100, birim en çok 20 karakter olmalı"));
            require(low == null && high == null || kind.group().equals("lab"), tr("Referans aralığı yalnız tahlilde yazılır"));
            for (var limit : new BigDecimal[] {low, high}) {
                require(limit == null || CareInput.between(limit, "0", "1000000", 3), tr("Referans aralığı geçersiz"));
            }
            require(low == null || high == null || low.compareTo(high) < 0, tr("Referans aralığının altı üstünden küçük olmalı"));
        }

        Measure measure(String id) {
            return new Measure(id, type, day, value, value2, name == null ? null : name.strip(), unit == null ? null : unit.strip(), low, high, null, null);
        }
    }

    /** Telefonun sağlık uygulamasından gelen günlük değerler. */
    record Import(String source, List<Item> measures) {
        record Item(String type, LocalDate day, BigDecimal value, BigDecimal value2) {}

        void check(LocalDate today) {
            require(filled(source) && source.length() <= 50, tr("Kaynağın adı gerekli"));
            require(measures != null && !measures.isEmpty() && measures.size() <= MAX_IMPORT, tr("Aktarımda 1 ile 2000 arasında değer olmalı"));
            for (var m : measures) {
                require(m != null && !kind(m.type).group().equals("lab"), tr("Aktarılan değerin türü geçersiz"));
                require(m.day != null, tr("Tarih gerekli"));
                checkDay(m.day, today);
                checkValues(kind(m.type), m.value, m.value2);
            }
        }
    }

    private static MeasureType kind(String type) {
        require(type != null && HealthFile.MEASURES.containsKey(type), tr("Ölçü türü seçilmeli"));
        return HealthFile.MEASURES.get(type);
    }

    private static void checkDay(LocalDate day, LocalDate today) {
        require(!day.isAfter(today), tr("Tarih gelecekte olamaz"));
        require(!day.isBefore(EARLIEST), tr("Tarih çok eski"));
    }

    private static void checkValues(MeasureType kind, BigDecimal value, BigDecimal value2) {
        require(value != null && CareInput.between(value, kind.min().toPlainString(), kind.max().toPlainString(), kind.decimals()),
                tr("{0} {1} ile {2} {3} arasında, {4} olmalı", trOf(kind.name()), HealthFile.number(kind.min()), HealthFile.number(kind.max()), trOf(kind.unit()), kind.decimals() == 0 ? tr("tam sayı") : tr("en çok {0} ondalıklı", kind.decimals())));
        if (kind.code().equals(HealthFile.PRESSURE)) {
            require(value2 != null && CareInput.between(value2, "20", "200", 0) && value2.compareTo(value) < 0, tr("Küçük tansiyon büyük tansiyondan küçük bir tam sayı olmalı"));
        } else {
            require(value2 == null, tr("İkinci değer yalnız tansiyonda olur"));
        }
    }

    private static boolean filled(String text) {
        return text != null && !text.isBlank();
    }
}
