package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;

/** Applies the same redaction to terminal and rolling-file encoders. */
public final class SafeLogMessageConverter extends ClassicConverter {
    @Override public String convert(final ILoggingEvent event) {
        final var cause=event.getThrowableProxy();
        return LogRedaction.redact(event.getFormattedMessage())+
                (cause==null?"":System.lineSeparator()+LogRedaction.redact(ThrowableProxyUtil.asString(cause)).stripTrailing());
    }
}
