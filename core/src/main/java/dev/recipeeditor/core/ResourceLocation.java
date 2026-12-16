package dev.recipeeditor.core;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Minecraft identifiers with the conventional minecraft namespace when omitted.
 */
public record ResourceLocation(String namespace, String path) implements Comparable<ResourceLocation> {
  private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
  private static final Pattern PATH = Pattern.compile("[a-z0-9/._-]+");

  public ResourceLocation {
    Objects.requireNonNull(namespace);
    Objects.requireNonNull(path);
    if (!NAMESPACE.matcher(namespace).matches() || !PATH.matcher(path).matches())
      throw new IllegalArgumentException("Invalid resource location: " + namespace + ":" + path);
  }

  public static ResourceLocation parse(final String value) {
    Objects.requireNonNull(value);
    final int colon = value.indexOf(':');
    return colon < 0 ? new ResourceLocation("minecraft", value) : new ResourceLocation(value.substring(0, colon), value.substring(colon + 1));
  }

  @Override
  public String toString() {
    return namespace + ":" + path;
  }

  @Override
  public int compareTo(final ResourceLocation other) {
    return toString().compareTo(other.toString());
  }
}
