package dev.recipeeditor.app;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.TimeBasedRollingPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

final class LiteralLogPathTest {
  @TempDir Path root;

  @Test
  void startsAndRollsInAPathContainingPatternCharacters() throws Exception {
    final var directory = root.resolve("cache { } [ ( + $ ^ %d literal").resolve("${literal}");
    final String previous = System.getProperty("mre.logDirectory");
    System.setProperty("mre.logDirectory", directory.toString());
    final var context = new LoggerContext();
    try {
      context.setMDCAdapter(new ch.qos.logback.classic.util.LogbackMDCAdapter());
      context.start();
      final var configurator = new JoranConfigurator();
      configurator.setContext(context);
      configurator.doConfigure(getClass().getResource("/logback.xml"));
      final var rootLogger = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
      final var appender = (RollingFileAppender<?>) rootLogger.getAppender("FILE");
      assertTrue(appender.isStarted(), () -> context.getStatusManager().getCopyOfStatusList().toString());
      rootLogger.info("Before rollover");
      final var policy = (TimeBasedRollingPolicy<?>) appender.getRollingPolicy();
      policy.getTimeBasedFileNamingAndTriggeringPolicy().setCurrentTime(System.currentTimeMillis() + Duration.ofDays(1).toMillis());
      rootLogger.info("After rollover");
      context.stop();
      assertTrue(Files.readString(directory.resolve("application.log")).contains("After rollover"));
      try (var files = Files.list(directory)) {
        final var archive = files.filter(path -> path.getFileName().toString().endsWith(".log.gz")).findFirst().orElseThrow();
        try (var input = new java.util.zip.GZIPInputStream(Files.newInputStream(archive))) {
          assertTrue(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("Before rollover"));
        }
      }
    } finally {
      context.stop();
      if (previous == null) System.clearProperty("mre.logDirectory");
      else System.setProperty("mre.logDirectory", previous);
    }
  }
}
