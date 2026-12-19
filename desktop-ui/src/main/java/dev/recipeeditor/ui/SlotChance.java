package dev.recipeeditor.ui;

import com.google.gson.*;
import java.math.BigDecimal;
import java.util.List;
import static dev.recipeeditor.ui.InferredRecipeSlots.*;

record SlotChance(List<Step> owner, BigDecimal raw, String scale) {
  static SlotChance find(JsonObject root, Slot slot, String scale, boolean onlyOutput) {
    for (int depth = slot.valueAddress().size(); depth >= slot.address().size(); depth--) {
      final var path = slot.valueAddress().subList(0, depth);
      final var chance = at(root, path, scale);
      if (chance != null) return chance;
    }
    return onlyOutput ? at(root, List.of(), scale) : null;
  }

  private static SlotChance at(JsonObject root, List<Step> path, String scale) {
    JsonElement value = root;
    for (var step : path) value = step.get(value);
    if (!(value instanceof JsonObject obj) || !(obj.get("chance") instanceof JsonPrimitive n) || !n.isNumber()) return null;
    return new SlotChance(List.copyOf(path), n.getAsBigDecimal(), scale);
  }

  boolean known() { return scale != null && !scale.equals("noData") && !scale.equals("weight"); }

  String text() {
    final var value = !known() ? raw : switch (scale) {
      case "fraction" -> raw.movePointRight(2);
      case "gtDivide" -> raw.movePointLeft(2);
      default -> raw;
    };
    return value.stripTrailingZeros().toPlainString();
  }

  BigDecimal encode(String text) {
    if (!known() || !text.matches("[0-9]+([.,][0-9]+)?")) throw new IllegalArgumentException("Enter a percentage from 0 to 100");
    final var percent = new BigDecimal(text.replace(',', '.'));
    if (percent.compareTo(BigDecimal.valueOf(100)) > 0) throw new IllegalArgumentException("Chance exceeds 100%");
    return switch (scale) {
      case "fraction" -> percent.movePointLeft(2);
      case "gtDivide" -> {
        final var scaled = percent.movePointRight(2).stripTrailingZeros();
        if (scaled.scale() > 0) throw new IllegalArgumentException("Use steps of 0.01%");
        yield scaled.setScale(0);
      }
      default -> percent;
    };
  }

  String write(String json, String percent) {
    final var value = encode(percent);
    if (value.compareTo(raw) == 0) return json;
    final var root = JsonParser.parseString(json);
    JsonElement node = root;
    for (var step : owner) node = step.get(node);
    node.getAsJsonObject().addProperty("chance", value);
    return root.toString();
  }
}
