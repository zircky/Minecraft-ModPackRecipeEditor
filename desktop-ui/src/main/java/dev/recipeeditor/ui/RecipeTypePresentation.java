package dev.recipeeditor.ui;

import com.fasterxml.jackson.databind.*;
import dev.recipeeditor.core.ApplicationDirectories;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;

record RecipeTypePresentation(ResourceLocation icon, List<String> layout, Map<String, Integer> capacity,
                              Map<String, Fluid> implicitFluids, String chanceScale, Map<String, ResourceLocation> tierIcons) {
  record Fluid(ResourceLocation id, Direction role) {}
  private static final RecipeTypePresentation EMPTY = new RecipeTypePresentation(null, List.of(), Map.of(), Map.of(), null, Map.of());
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RecipeTypePresentation.class);
  private static final ObjectReader JSON = new ObjectMapper().reader()
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

  private static final class Catalog {
    static final Map<String, RecipeTypePresentation> BUNDLED = bundled();
    static String warning = "";
    static volatile Map<String, RecipeTypePresentation> USER = user();
  }

  static RecipeTypePresentation get(String serializer, String type) {
    return resolve(Catalog.USER, Catalog.BUNDLED, serializer, type);
  }

  static RecipeTypePresentation resolve(Map<String, RecipeTypePresentation> user, Map<String, RecipeTypePresentation> bundled,
                                        String serializer, String type) {
    final String fallback = Objects.requireNonNullElse(type, "");
    for (var map : List.of(user, bundled)) {
      if (map.containsKey(serializer)) return map.get(serializer);
      if (map.containsKey(fallback)) return map.get(fallback);
      String best = null;
      for (String pattern : map.keySet()) {
        if (!pattern.endsWith("*")) continue;
        final var prefix = pattern.substring(0, pattern.length() - 1);
        if ((serializer.startsWith(prefix) || fallback.startsWith(prefix)) &&
            (best == null || pattern.length() > best.length())) best = pattern;
      }
      if (best != null) return map.get(best);
    }
    return EMPTY;
  }

  static String warning() { return Catalog.warning; }

  static void reload() {
    Catalog.warning = "";
    Catalog.USER = user();
  }

  private static Map<String, RecipeTypePresentation> bundled() {
    try (var in = RecipeTypePresentation.class.getResourceAsStream("recipe-type-presentation.json")) {
      if (in == null) throw new IOException("Missing recipe-type-presentation.json");
      return parse(JSON.readTree(in), LOG::warn);
    } catch (IOException | IllegalArgumentException error) {
      LOG.error("Invalid bundled recipe presentation", error);
    }
    return Map.of();
  }

  private static Map<String, RecipeTypePresentation> user() {
    final var path = ApplicationDirectories.current().roaming().resolve("recipe-type-presentation.user.json");
    if (Files.isRegularFile(path)) {
      try (var in = Files.newInputStream(path)) {
        return parse(JSON.readTree(in), message -> LOG.warn("{}: {}", path, message));
      } catch (IOException | IllegalArgumentException error) {
        Catalog.warning = path + " - " + error.getMessage();
        LOG.warn("Ignoring {}: {}", path, error.getMessage());
      }
    }
    return Map.of();
  }

  static Map<String, RecipeTypePresentation> parse(JsonNode root, Consumer<String> warning) {
    require(root != null && root.isObject(), "Expected an object keyed by recipe serializer or type");
    final var entries = new HashMap<String, RecipeTypePresentation>();
    root.fields().forEachRemaining(entry -> {
      final String key = entry.getKey();
      final var value = entry.getValue();
      try {
        ResourceLocation.parse(key.endsWith("*") ? key.substring(0, key.length() - 1) + "x" : key);
        checkFields(value, Set.of("icon", "layout", "capacity", "implicitFluids", "chanceScale", "tierIcons"), key, warning);
        require(!value.has("icon") || value.get("icon").isTextual(), "icon must be an item ID");
        final var icon = value.has("icon") ? ResourceLocation.parse(value.get("icon").asText("")) : null;
        final var tierIcons = new HashMap<String, ResourceLocation>();
        if (value.has("tierIcons")) {
          require(value.get("tierIcons").isObject(), "tierIcons must map required_type values to item IDs");
          value.get("tierIcons").fields().forEachRemaining(pair -> {
            require(!pair.getKey().isBlank() && pair.getValue().isTextual(), "invalid tierIcons entry");
            tierIcons.put(pair.getKey(), ResourceLocation.parse(pair.getValue().textValue()));
          });
        }
        final var layout = new ArrayList<String>();
        if (value.has("layout")) {
          require(value.get("layout").isArray(), "layout must be an array");
          for (var node : value.get("layout")) {
            final String path = node.asText("");
            if (!path.equals("->")) validatePath(path);
            require(!layout.contains(path), "duplicate layout entry " + path);
            layout.add(path);
          }
          require(layout.indexOf("->") > 0 && !layout.getLast().equals("->"), "layout requires inputs -> outputs");
        }
        final var sizes = new HashMap<String, Integer>();
        final var fluids = new HashMap<String, Fluid>();
        for (String field : List.of("capacity", "implicitFluids")) {
          if (!value.has(field)) continue;
          require(value.get(field).isObject(), field + " must be a map of JSON pointers");
          value.get(field).fields().forEachRemaining(pair -> {
            final var path = pair.getKey();
            validatePath(path);
            final var node = pair.getValue();
            if (field.equals("capacity")) {
              require(node.isIntegralNumber() && node.canConvertToInt() && node.intValue() > 0 && node.intValue() <= 256,
                  "capacity " + path + " must be an integer from 1 to 256");
              sizes.put(path, node.intValue());
            } else {
              checkFields(node, Set.of("id", "role"), key + path, warning);
              final String role = node.path("role").asText("");
              require(Set.of("input", "output").contains(role), path + " requires role input or output");
              require(node.path("id").isTextual(), path + " requires a fluid ID");
              fluids.put(path, new Fluid(ResourceLocation.parse(node.path("id").asText("")), Direction.valueOf(role.toUpperCase(Locale.ROOT))));
            }
          });
        }
        final String scale = value.has("chanceScale") ? value.get("chanceScale").asText("") : null;
        require(scale == null || Set.of("fraction", "percent", "gtDivide", "weight").contains(scale), "invalid chanceScale");
        entries.put(key, new RecipeTypePresentation(icon, List.copyOf(layout), Map.copyOf(sizes), Map.copyOf(fluids), scale, Map.copyOf(tierIcons)));
      } catch (IllegalArgumentException error) {
        throw new IllegalArgumentException(key + ": " + error.getMessage(), error);
      }
    });
    return Map.copyOf(entries);
  }

  private static void checkFields(JsonNode node, Set<String> known, String path, Consumer<String> warning) {
    require(node.isObject(), path + " must be an object");
    node.fieldNames().forEachRemaining(name -> {
      if (!known.contains(name)) warning.accept(path + ": ignoring unknown field " + name);
    });
  }

  private static void validatePath(String path) {
    require(path.matches("(/([^~/]|~[01])+)+"), "invalid JSON pointer " + path);
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new IllegalArgumentException(message);
  }
}
