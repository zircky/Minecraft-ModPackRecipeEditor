package dev.recipeeditor.recipeengine.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/** Loader metadata evaluated before the recipe serializer sees a resource. */
public final class RecipeLoadConditions {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<String> KEYS = List.of("neoforge:conditions", "forge:conditions");

  private RecipeLoadConditions() {}

  public static boolean present(final String raw) {
    final var object = parse(raw);
    return object != null && KEYS.stream().anyMatch(object::has);
  }

  public static ObjectNode serializerPayload(final ObjectNode recipe) {
    final var payload = recipe.deepCopy();
    for (final var key : KEYS) {
      final var conditions = payload.remove(key);
      if (conditions != null && !conditions.isArray())
        throw new IllegalArgumentException(key + " must be an array of loader conditions");
    }
    return payload;
  }

  public static boolean matchesObservation(final String original, final String observed) {
    final var source = parse(original);
    final var runtime = parse(observed);
    if (source == null || runtime == null) return false;
    for (final var key : KEYS) {
      if (!runtime.has(key) && source.path(key).isArray()) source.remove(key);
    }
    return source.equals(runtime);
  }

  public static String preserve(final String original, final String revision) {
    final var source = parse(original);
    if (source == null || KEYS.stream().noneMatch(source::has)) return revision;
    final var result = parse(revision);
    if (result == null) throw new IllegalArgumentException("Cannot preserve loader conditions in invalid recipe JSON");
    boolean changed = false;
    for (final var key : KEYS) {
      final var value = source.get(key);
      if (value != null && !value.equals(result.get(key))) {
        result.set(key, value);
        changed = true;
      }
    }
    return changed ? result.toString() : revision;
  }

  private static ObjectNode parse(final String raw) {
    try {
      final JsonNode node = JSON.readTree(raw);
      return node instanceof ObjectNode object ? object : null;
    } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
      return null;
    }
  }
}
