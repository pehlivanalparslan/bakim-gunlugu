package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import java.math.BigDecimal;
import java.util.List;

/** Hiçbir yere bağlanmaz; ekranların denenmesi için uydurma yorum döner. Ekranda test verisi olduğu yazılır. */
class TestAssistant implements Assistant {
    @Override
    public Kind kind() {
        return Kind.test;
    }

    @Override
    public NowNote now(NowData data) {
        return new NowNote(tr("Uydurma yorum: şekerin gidişi bu saatlerdeki olağan değerlerle birlikte okunur ve burada anlatılır."),
                List.of(tr("Uydurma madde: 30 dakika sonra şekere yeniden bakın."), tr("Uydurma madde: son öğünün karbonhidratını yazdığınızdan emin olun.")));
    }

    @Override
    public EstimateNote estimate(EstimateData data) {
        return new EstimateNote(tr("Uydurma yorum: kayıtların oranlar hakkında ne gösterdiği burada anlatılır."),
                List.of(tr("Uydurma madde: aykırı görünen kayıtlar burada sayılır.")),
                data.ratios().stream().filter(r -> r.offer() != null)
                        .map(r -> new Proposed(r.id(), r.current().add(r.offer()).divide(BigDecimal.TWO).doubleValue(), tr("Uydurma neden: değişiklik iki adımda yapılır."))).toList());
    }
}
