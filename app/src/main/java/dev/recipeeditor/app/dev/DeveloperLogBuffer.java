package dev.recipeeditor.app.dev;

import ch.qos.logback.classic.Level;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class DeveloperLogBuffer {
  record Event(Instant at, Level level, String module, String logger, String thread, String operation, String message,
               String stack) {
    String line() {
      return at + " " + level + " " + module + " [" + thread + "] " + logger + (operation.isBlank() ? "" : " operation=" + operation) + " - " + message;
    }

    String details() {
      return line() + (stack.isBlank() ? "" : System.lineSeparator() + stack);
    }

    boolean matches(final Level selectedLevel, final String selectedModule, final String search) {
      return (selectedLevel == null || selectedLevel.equals(level)) && (selectedModule == null || selectedModule.equals(module))
          && (search.isBlank() || details().toLowerCase(Locale.ROOT).contains(search));
    }
  }

  record Entry(long sequence, Event event) {
  }

  record Batch(List<Entry> entries, long dropped) {
  }

  private final int capacity;
  private final ArrayDeque<Entry> history = new ArrayDeque<>();
  private long sequence, dropped;

  DeveloperLogBuffer(final int capacity) {
    if (capacity < 1 || capacity > 50_000)
      throw new IllegalArgumentException("Developer console capacity must be 1–50000");
    this.capacity = capacity;
  }

  int capacity() {
    return capacity;
  }

  synchronized long latest() {
    return sequence;
  }

  synchronized void append(final Event event) {
    if (history.size() == capacity) {
      history.removeFirst();
      dropped++;
    }
    history.addLast(new Entry(++sequence, event));
  }

  synchronized Batch read(final long after, final int limit) {
    if (after >= sequence) return new Batch(List.of(), dropped);
    final var result = new ArrayList<Entry>();
    for (final var entry : history) {
      if (entry.sequence() <= after) continue;
      result.add(entry);
      if (result.size() == limit) break;
    }
    return new Batch(List.copyOf(result), dropped);
  }
}
