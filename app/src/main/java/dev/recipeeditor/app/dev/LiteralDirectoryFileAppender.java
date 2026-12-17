package dev.recipeeditor.app.dev;

import ch.qos.logback.core.rolling.RollingFileAppender;
import dev.recipeeditor.core.ApplicationDirectories;

import java.nio.file.Path;

/** Resolves the active file without interpolating path characters through Logback XML. */
public final class LiteralDirectoryFileAppender<E> extends RollingFileAppender<E> {
  public LiteralDirectoryFileAppender() {
    final String configured = System.getProperty("mre.logDirectory");
    final var directory = configured == null ? ApplicationDirectories.current().logs() : Path.of(configured);
    setFile(directory.resolve("application.log").toString());
  }
}
