package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recipeeditor.core.ResourceLocation;

import java.util.Set;

/** Formatting and strict decoding shared by the GTCEu 7.5.3 recipe emitters. */
final class GregTechBuilder {
  private final StringBuilder script = new StringBuilder();

  void start(final ResourceLocation type, final String argument) {
    script.append("    event.recipes").append(member(type.namespace())).append(member(type.path()))
        .append('(').append(quote(argument)).append(')');
  }

  void call(final String method, final String... arguments) {
    script.append("\n        .").append(method).append('(').append(String.join(", ", arguments)).append(')');
  }

  String finish() {
    return script + ";\n";
  }

  static String member(final String name) {
    return name.matches("[a-z_][a-z_0-9]*") ? "." + name : "[" + quote(name) + "]";
  }

  static String quote(final String value) {
    final var json = new ExportText().quote(value);
    return "'" + json.substring(1, json.length() - 1).replace("'", "\\'") + "'";
  }

  static void fields(final JsonNode node, final Set<String> allowed, final String path) {
    if (!node.isObject()) throw unsupported(path, "expected an object");
    node.fieldNames().forEachRemaining(key -> {
      if (!allowed.contains(key)) throw unsupported(path + "." + key, "no verified native mapping");
    });
  }

  static long integer(final JsonNode node, final long min, final long max, final String path) {
    if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < min || node.longValue() > max)
      throw unsupported(path, "expected an integer from " + min + " to " + max);
    return node.longValue();
  }

  static String string(final JsonNode node, final String path) {
    if (!node.isTextual() || node.textValue().isBlank()) throw unsupported(path, "expected a nonempty string");
    return node.textValue();
  }

  static String id(final JsonNode node, final String path) {
    return ResourceLocation.parse(string(node, path)).toString();
  }

  static IllegalArgumentException unsupported(final String path, final String reason) {
    return new IllegalArgumentException("GTCEu native export: " + path + ": " + reason);
  }
}
