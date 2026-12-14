package ch.qos.logback.core.rolling;

import ch.qos.logback.core.Context;
import ch.qos.logback.core.rolling.helper.FileNamePattern;
import ch.qos.logback.core.util.FileSize;

import java.nio.file.Path;

/** Keeps the directory out of Logback's pattern parser and archive-matching regex. */
public final class LiteralDirectoryRollingPolicy<E> extends TimeBasedRollingPolicy<E> {
  private FileSize maxFileSize;

  public void setMaxFileSize(final FileSize size) {
    maxFileSize = size;
  }

  @Override
  public void start() {
    final Path directory = Path.of(getParentsRawFileProperty()).toAbsolutePath().getParent();
    final var trigger = new SizeAndTimeBasedFileNamingAndTriggeringPolicy<E>(SizeAndTimeBasedFileNamingAndTriggeringPolicy.Usage.EMBEDDED) {
      @Override
      public void start() {
        // Logback initializes both converters before this callback, and its archive scanner needs only the basename regex.
        fileNamePattern = new InDirectory(fileNamePattern.getPattern(), directory, getContext());
        fileNamePatternWithoutCompSuffix = new InDirectory(fileNamePatternWithoutCompSuffix.getPattern(), directory, getContext());
        super.start();
      }
    };
    trigger.setMaxFileSize(maxFileSize);
    setTimeBasedFileNamingAndTriggeringPolicy(trigger);
    super.start();
  }

  private static final class InDirectory extends FileNamePattern {
    private final Path directory;

    InDirectory(final String fileName, final Path directory, final Context context) {
      super(fileName, context);
      this.directory = directory;
    }

    @Override
    public String convert(final Object value) {
      return directory.resolve(super.convert(value)).toString();
    }

    @Override
    public String convertMultipleArguments(final Object... values) {
      return directory.resolve(super.convertMultipleArguments(values)).toString();
    }
  }
}
