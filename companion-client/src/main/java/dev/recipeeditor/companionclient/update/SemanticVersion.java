package dev.recipeeditor.companionclient.update;

import java.math.BigInteger;
import java.util.List;
import java.util.regex.Pattern;

public final class SemanticVersion implements Comparable<SemanticVersion> {
  private static final Pattern SYNTAX = Pattern.compile(
      "(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*)?");
  private final List<BigInteger> numbers;
  private final List<String> prerelease;

  public SemanticVersion(final String version) {
    final var match = SYNTAX.matcher(version);
    if (version.length() > 160 || !match.matches()) throw new IllegalArgumentException("Invalid SemVer: " + version);
    numbers = List.of(new BigInteger(match.group(1)), new BigInteger(match.group(2)), new BigInteger(match.group(3)));
    prerelease = match.group(4) == null ? List.of() : List.of(match.group(4).split("\\."));
    if (prerelease.stream().anyMatch(value -> digits(value) && value.length() > 1 && value.startsWith("0")))
      throw new IllegalArgumentException("Invalid numeric prerelease identifier");
  }

  public boolean preview() { return !prerelease.isEmpty(); }

  @Override public int compareTo(final SemanticVersion other) {
    for (int i = 0; i < numbers.size(); i++) {
      final int comparison = numbers.get(i).compareTo(other.numbers.get(i));
      if (comparison != 0) return comparison;
    }
    if (preview() != other.preview()) return preview() ? -1 : 1;
    for (int i = 0; i < Math.min(prerelease.size(), other.prerelease.size()); i++) {
      final String a = prerelease.get(i), b = other.prerelease.get(i);
      final boolean aNumeric = digits(a), bNumeric = digits(b);
      final int comparison = aNumeric && bNumeric ? new BigInteger(a).compareTo(new BigInteger(b))
          : aNumeric != bNumeric ? aNumeric ? -1 : 1 : a.compareTo(b);
      if (comparison != 0) return comparison;
    }
    return Integer.compare(prerelease.size(), other.prerelease.size());
  }

  private boolean digits(final String value) { return value.matches("[0-9]+"); }
}
