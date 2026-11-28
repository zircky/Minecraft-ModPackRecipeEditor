package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.*;

final class DeveloperDiagnosticsTest {
    @TempDir Path directory;

    @Test void defaultsToProductionAndOnlyAttachesInDev() {
        final var context=(LoggerContext)LoggerFactory.getILoggerFactory();
        final var logger=context.getLogger("dev.recipeeditor");
        assertEquals(ApplicationMode.PRODUCTION, ApplicationMode.parse(null));
        assertEquals(ApplicationMode.DEV, ApplicationMode.parse(" dev "));
        assertTrue(DeveloperDiagnostics.activate(ApplicationMode.PRODUCTION).isEmpty());
        assertNull(logger.getAppender("DEVELOPER_CONSOLE"));
        final var previous=logger.getLevel();
        try(final var diagnostics=DeveloperDiagnostics.activate(ApplicationMode.DEV).orElseThrow()) {
            assertNotNull(logger.getAppender("DEVELOPER_CONSOLE"));
            assertEquals(Level.DEBUG, logger.getLevel());
        }
        assertNull(logger.getAppender("DEVELOPER_CONSOLE"));
        assertEquals(previous, logger.getLevel());
    }

    @Test void capturesConcurrentEventsAndEvictsOldEntries() {
        final var context=new LoggerContext();
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter());
        try {
            final var buffer=new DeveloperLogBuffer(100);
            final var logger=context.getLogger("dev.recipeeditor.modpackparser.Scanner");
            logger.setLevel(Level.DEBUG);
            final var appender=new DeveloperConsoleAppender(buffer);
            appender.setContext(context);
            appender.start();
            logger.addAppender(appender);
            try(final var worker=Executors.newFixedThreadPool(8)) {
                for(int index=0;index<2000;index++)worker.execute(()->logger.debug("Indexed existing archive"));
            }
            final var captured=buffer.read(0,100);
            assertEquals(100,captured.entries().size());
            assertEquals(1900,captured.dropped());
            assertEquals(1901,captured.entries().getFirst().sequence());
            assertEquals(2000,captured.entries().getLast().sequence());
        } finally { context.stop(); }
    }

    @Test void combinesFiltersAndRedactsTextAndNestedExceptionsInExports() throws Exception {
        final var context=new LoggerContext();
        context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter());
        try {
            final var buffer=new DeveloperLogBuffer(5);
            final var logger=context.getLogger("dev.recipeeditor.exporters.Exporter");
            final var appender=new DeveloperConsoleAppender(buffer);
            appender.setContext(context);
            appender.start();
            logger.addAppender(appender);
            logger.warn("Export rejected authorization=Bearer hidden-value",
                    new IllegalStateException("Export unavailable",new IllegalArgumentException("password=hidden-password")));
            final var event=buffer.read(0,5).entries().getFirst().event();
            assertTrue(event.matches(Level.WARN,"Export","export rejected"));
            assertFalse(event.matches(Level.INFO,"Export","export rejected"));
            assertFalse(event.matches(Level.WARN,"Import","export rejected"));
            assertFalse(event.matches(Level.WARN,"Export","another topic"));
            final var saved=directory.resolve("developer.log");
            DeveloperConsoleWindow.write(saved,List.of(event));
            final var output=Files.readString(saved);
            assertTrue(output.contains("[REDACTED]"));
            assertTrue(output.contains("Caused by: java.lang.IllegalArgumentException"));
            assertFalse(output.contains("hidden-value"));
            assertFalse(output.contains("hidden-password"));
        } finally { context.stop(); }
    }
}
