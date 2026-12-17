package dev.recipeeditor.companionprotocol;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Monotonic counts distinguish viewer work from repeated transport heartbeats. */
public final class ViewerProgress {
  private static final Pattern STAGE = Pattern.compile("(emi|jei|rei) recipe viewer slots: ([0-9]{1,9})(?: entries| / [0-9]{1,9})");
  private static final Pattern TELEMETRY = Pattern.compile("(.+) \\| fps=([0-9]{1,6}) \\| eta=(-1|[0-9]{1,9})");
  private final Map<String, Integer> counts = new HashMap<>();

  public record Update(String stage, int fps, long secondsRemaining) {
    public static Update parse(final String message) {
      final var matcher = TELEMETRY.matcher(message);
      if (!matcher.matches() || !STAGE.matcher(matcher.group(1)).matches()) return new Update(message, -1, -1);
      return new Update(matcher.group(1), Integer.parseInt(matcher.group(2)), Long.parseLong(matcher.group(3)));
    }

    public String encode() {
      return fps < 0 ? stage : stage + " | fps=" + fps + " | eta=" + secondsRemaining;
    }
  }

  public static long estimateSeconds(final long completed, final long total, final long elapsedNanos) {
    if (total <= 0 || completed < 0 || completed > total) return -1;
    if (completed == total) return 0;
    // The first recipes can include layout initialization on a slow render thread.
    if (elapsedNanos < 3_000_000_000L || completed < Math.max(100, total / 50)) return -1;
    return Math.min(999_999_999L,
        (long) Math.ceil((total - completed) * ((double) elapsedNanos / completed) / 1_000_000_000d));
  }

  public boolean advances(final String stage) {
    final var matcher = STAGE.matcher(Update.parse(stage).stage());
    if (!matcher.matches()) return false;
    final String viewer = matcher.group(1);
    final int count = Integer.parseInt(matcher.group(2));
    if (count <= counts.getOrDefault(viewer, 0)) return false;
    counts.put(viewer, count);
    return true;
  }
}
