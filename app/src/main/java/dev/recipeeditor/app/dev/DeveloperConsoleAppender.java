package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.UnsynchronizedAppenderBase;

import java.time.Instant;

final class DeveloperConsoleAppender extends UnsynchronizedAppenderBase<ILoggingEvent> {
  private final DeveloperLogBuffer buffer;

  DeveloperConsoleAppender(final DeveloperLogBuffer buffer) {
    this.buffer = buffer;
  }

  @Override
  protected void append(final ILoggingEvent event) {
    final String logger = event.getLoggerName();
    final var cause = event.getThrowableProxy();
    buffer.append(new DeveloperLogBuffer.Event(Instant.ofEpochMilli(event.getTimeStamp()), event.getLevel(), module(logger),
        logger, safe(event.getThreadName(), 256), safe(event.getMDCPropertyMap().getOrDefault("operationId", ""), 256),
        safe(event.getFormattedMessage(), 4096), cause == null ? "" : safe(ThrowableProxyUtil.asString(cause), 32768)));
  }

  private String safe(final String value, final int limit) {
    final String text = LogRedaction.redact(value);
    return text.length() <= limit ? text : text.substring(0, limit) + " [truncated]";
  }

  private String module(final String logger) {
    if (logger.contains(".performance.")) return "Performance";
    if (logger.contains(".project.")) return "Project";
    if (logger.contains("DefaultStaticAnalysis")) return "Indexing";
    if (logger.contains("RegistryMergeService")) return "Registry";
    if (logger.contains(".modpackparser.")) return "Import";
    if (logger.contains("GregTech")) return "GTCEu";
    if (logger.contains("Snapshot")) return "Snapshot";
    if (logger.contains(".companionclient.")) return "Companion protocol";
    if (logger.contains(".exporters.")) return "Export";
    if (logger.contains(".rendering.")) return "Preview";
    if (logger.contains("RecipeBrowser") || logger.contains("RecipeEditorService")) return "Recipes";
    if (logger.contains(".ui.")) return "UI";
    return "Application";
  }
}
