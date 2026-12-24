package org.bakimgunlugu;

import ch.qos.logback.classic.spi.ILoggingEvent;
import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/** Google Cloud satırın önemini `severity` alanından okur; AWS ve diğerleri `log.level` alanını kullanır. */
class LogSeverity implements StructuredLoggingJsonMembersCustomizer<ILoggingEvent> {
    @Override
    public void customize(Members<ILoggingEvent> members) {
        members.add("severity", (ILoggingEvent event) -> "WARN".equals(event.getLevel().toString()) ? "WARNING" : event.getLevel().toString());
    }
}
