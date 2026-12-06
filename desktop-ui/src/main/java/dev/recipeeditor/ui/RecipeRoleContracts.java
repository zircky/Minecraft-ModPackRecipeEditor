package dev.recipeeditor.ui;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Direction;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.SlotKind;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

/** Serializer-specific role evidence. A matching JSON shape alone supplies only a hint. */
final class RecipeRoleContracts {
  enum Shape { VALUE, PATTERN_KEYS, NAMED_FIELDS }

  record Rule(Direction role, SlotKind kind, Shape shape, boolean tentative, Map<String, Rule> children) {
    Rule {
      Objects.requireNonNull(role, "Contract role");
      shape = shape == null ? Shape.VALUE : shape;
      children = children == null ? Map.of() : Map.copyOf(children);
    }
  }

  private RecipeRoleContracts() {}

  static Map<String, Map<String, Rule>> bundled() {
    return Bundled.CONTRACTS;
  }

  private static final class Bundled {
    private static final Map<String, Map<String, Rule>> CONTRACTS = load();

    private static Map<String, Map<String, Rule>> load() {
      try (final var stream = Objects.requireNonNull(
          RecipeRoleContracts.class.getResourceAsStream("recipe-role-contracts.json"), "Recipe role contracts");
           final var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
        final Map<String, Map<String, Rule>> data = new Gson().fromJson(reader,
            new TypeToken<Map<String, Map<String, Rule>>>() {}.getType());
        final var contracts = new java.util.LinkedHashMap<String, Map<String, Rule>>();
        data.forEach((serializer, fields) -> contracts.put(serializer, Map.copyOf(fields)));
        return Map.copyOf(contracts);
      } catch (java.io.IOException error) {
        throw new java.io.UncheckedIOException("Cannot load recipe role contracts", error);
      }
    }
  }
}
