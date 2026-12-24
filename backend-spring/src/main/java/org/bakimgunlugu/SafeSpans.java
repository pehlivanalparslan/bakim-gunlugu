package org.bakimgunlugu;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;

/**
 * İzlerde yalnız burada sayılan alanlar kalır. İsteğin gerçek adresi gün ve kayıt kimliği, hata iletisi ise kaydın
 * içeriğini taşıyabilir; kütüphanelerin sonradan ekleyeceği alanlar da kendiliğinden dışarıda kalır. Süzme, her
 * göndericinin önünde yapılır: Micrometer'ın kendi süzgeci hata iletisini durum açıklamasından silemiyor.
 */
@Component
class SafeSpans implements BeanPostProcessor {
    /** `uri` adres kalıbıdır: /api/v1/days/{day}. */
    private static final Set<String> KEPT = Set.of("method", "uri", "status", "outcome", "exception");

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        return bean instanceof SpanExporter exporter ? new Exporter(exporter) : bean;
    }

    private record Exporter(SpanExporter target) implements SpanExporter {
        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            return target.export(spans.stream().<SpanData>map(Safe::new).toList());
        }

        @Override
        public CompletableResultCode flush() {
            return target.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return target.shutdown();
        }
    }

    private static class Safe extends DelegatingSpanData {
        Safe(SpanData span) {
            super(span);
        }

        @Override
        public Attributes getAttributes() {
            return super.getAttributes().toBuilder().removeIf(key -> !KEPT.contains(key.getKey())).build();
        }

        /** Hata iletisi ve yığın izi olay olarak eklenir. */
        @Override
        public List<EventData> getEvents() {
            return List.of();
        }

        @Override
        public StatusData getStatus() {
            return StatusData.create(super.getStatus().getStatusCode(), "");
        }
    }
}
