package dev.recipeeditor.companionprotocol;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Monotonic counts distinguish viewer work from repeated transport heartbeats. */
public final class ViewerProgress {
  private static final Pattern STAGE = Pattern.compile("(emi|jei|rei) recipe viewer slots: ([0-9]{1,9})(?: entries| / [0-9]{1,9})");
  private final Map<String, Integer> counts = new HashMap<>();

  public boolean advances(final String stage) {
    final var matcher = STAGE.matcher(stage);
    if (!matcher.matches()) return false;
    final String viewer = matcher.group(1);
    final int count = Integer.parseInt(matcher.group(2));
    if (count <= counts.getOrDefault(viewer, 0)) return false;
    counts.put(viewer, count);
    return true;
  }
}
