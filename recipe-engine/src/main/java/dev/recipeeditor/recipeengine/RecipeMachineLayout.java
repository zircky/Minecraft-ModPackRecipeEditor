package dev.recipeeditor.recipeengine;

import java.util.*;

/**
 * Machine presentation schema without JavaFX or a dependency on a particular mod API.
 */
public record RecipeMachineLayout(Style style, List<Group> groups, Map<String, String> properties,
                                  Optional<BrewDefinition> brew,
                                  Optional<Geometry> geometry, Map<String, String> icons, Map<String, Integer> colors) {
  public enum Style {LINEAR, BATCH, BREWING}

  public enum Direction {INPUT, OUTPUT, AUXILIARY}

  public enum SlotKind {ITEM, BLOCK, FLUID, CHEMICAL}

  public record Slot(SlotKind kind, String role, String rawJson, int contentIndex, String annotation, String badge,
                     String chanceOverlay, boolean perTick, int recipeIndex) {
    public Slot(final SlotKind kind, final String role, final String rawJson, final int contentIndex,
                final String annotation, final String badge, final String chanceOverlay) {
      this(kind, role, rawJson, contentIndex, annotation, badge, chanceOverlay, false, contentIndex);
    }

    public Slot(final SlotKind kind, final String role, final String rawJson) {
      this(kind, role, rawJson, -1, "", "");
    }

    public Slot(final SlotKind kind, final String role, final String rawJson, final int contentIndex, final String annotation, final String badge) {
      this(kind, role, rawJson, contentIndex, annotation, badge, "");
    }

    public Slot {
      Objects.requireNonNull(kind);
      Objects.requireNonNull(role);
      Objects.requireNonNull(rawJson);
      Objects.requireNonNull(annotation);
      Objects.requireNonNull(badge);
      Objects.requireNonNull(chanceOverlay);
    }
  }

  public record Group(String label, Direction direction, List<Slot> slots) {
    public Group {
      Objects.requireNonNull(label);
      Objects.requireNonNull(direction);
      slots = List.copyOf(slots);
    }
  }

  public record Position(String group, int index, int column, int row) {
    public Position {
      if (group.isBlank() || index < 0 || column < 0 || column >= 48 || row < 0 || row >= 64)
        throw new IllegalArgumentException("Invalid slot position");
    }
  }

  public record Geometry(List<Position> slots, int arrowColumn, int arrowRow, String source) {
    public Geometry {
      slots = List.copyOf(slots);
      if (slots.isEmpty() || slots.size() > 256 || arrowColumn < 0 || arrowColumn >= 48 || arrowRow < 0 || arrowRow >= 64 || source.isBlank())
        throw new IllegalArgumentException("Invalid machine geometry");
      final var coordinates = new HashSet<String>();
      final var keys = new HashSet<String>();
      coordinates.add(arrowColumn + ":" + arrowRow);
      for (final var slot : slots)
        if (!coordinates.add(slot.column() + ":" + slot.row()) || !keys.add(slot.group() + ":" + slot.index()))
          throw new IllegalArgumentException("Duplicate slot address");
    }

    public int width() {
      return Math.max(arrowColumn, slots.stream().mapToInt(Position::column).max().orElse(0)) + 1;
    }

    public int height() {
      return Math.max(arrowRow, slots.stream().mapToInt(Position::row).max().orElse(0)) + 1;
    }
  }

  public RecipeMachineLayout(final Style style, final List<Group> groups, final Map<String, String> properties, final Optional<BrewDefinition> brew) {
    this(style, groups, properties, brew, Optional.empty(), Map.of(), Map.of());
  }

  public RecipeMachineLayout {
    Objects.requireNonNull(style);
    groups = List.copyOf(groups);
    properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
    Objects.requireNonNull(brew);
    Objects.requireNonNull(geometry);
    icons = Map.copyOf(icons);
    colors = Map.copyOf(colors);
  }
}
