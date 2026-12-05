package dev.recipeeditor.integrations.gregtech;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Geometry;
import dev.recipeeditor.recipeengine.RecipeMachineLayout.Position;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.NumberFormat;
import java.util.*;

/**
 * Presentation metadata and exact arithmetic for captured GTCEu recipe properties.
 */
public final class GregTechPresentation {
  private record Tier(String name, long voltage, Integer rgb) {
  }

  private record Coil(String name, int temperature, String item) {
  }

  private record Energy(BigInteger totalPerTick, BigInteger voltage, BigInteger amperage) {
  }

  private final Optional<Geometry> geometry;
  private final String icon;
  private final List<Tier> tiers;
  private final List<Coil> coils;
  private final int defaultChanceScale;
  private final Map<String, String> metadata;

  public GregTechPresentation(final Map<String, String> metadata) {
    this(metadata, "UNKNOWN");
  }

  public GregTechPresentation(final Map<String, String> metadata, final String observedVersion) {
    this.metadata = Map.copyOf(metadata);
    geometry = decode(metadata.get("gt.presentation.layout"), Geometry.class).or(() -> capacityLayout(metadata));
    icon = metadata.getOrDefault("gt.presentation.icon", "");
    tiers = list(metadata.get("gt.presentation.tiers"), new TypeToken<List<Tier>>() {
    });
    coils = list(metadata.get("gt.presentation.coils"), new TypeToken<List<Coil>>() {
    });
    final String scale = metadata.getOrDefault("gt.chanceScale", "");
    final int reportedScale = scale.matches("[1-9][0-9]{0,8}") ? Integer.parseInt(scale) : 0;
    defaultChanceScale = reportedScale > 0 ? reportedScale : chanceScale(metadata.getOrDefault("gt.machineVersion", observedVersion));
  }

  public Optional<Geometry> geometry() {
    return geometry;
  }

  public Optional<Geometry> geometry(final String recipeType) {
    if (!recipeType.equals("gtceu:assembly_line") || !"OBSERVED".equals(metadata.get("gt.capabilityStatus"))) return geometry;
    try {
      final int items = Integer.parseInt(metadata.getOrDefault("gt.limit.inputs.item", "0"));
      final int fluids = Integer.parseInt(metadata.getOrDefault("gt.limit.inputs.fluid", "0"));
      if (items < 0 || items > 128 || fluids < 0 || fluids > 128) return geometry;
      final int itemColumns = Math.min(items, 4);
      final int fluidRows = Math.max(4, (items + 3) / 4);
      final int arrow = itemColumns + (fluids + fluidRows - 1) / fluidRows;
      final var slots = new ArrayList<Position>();
      for (int i = 0; i < items; i++) slots.add(new Position("Item inputs", i, i % 4, i / 4));
      for (int i = 0; i < fluids; i++) slots.add(new Position("Fluid inputs", i, itemColumns + i / fluidRows, i % fluidRows));
      slots.addAll(capacitySlots(metadata, "outputs", arrow + 1));
      return Optional.of(new Geometry(slots, arrow, 0, "Assembly Line"));
    } catch (IllegalArgumentException invalid) {
      return geometry;
    }
  }

  int defaultChanceScale() {
    return defaultChanceScale;
  }

  public static int chanceScale(final String version) {
    // The installed builds' Content codecs use ChanceLogic.getMaxChancedValue() for omitted maxChance.
    return switch (version) {
      case "7.1.4", "7.5.3", "8.0.0-SNAPSHOT+20261104-224207-e24b238", "8.0.0-SNAPSHOT+57bb1ec" -> 10_000;
      default -> 0;
    };
  }

  private Optional<Geometry> capacityLayout(final Map<String, String> metadata) {
    if (!"OBSERVED".equals(metadata.get("gt.capabilityStatus"))) return Optional.empty();
    try {
      final var inputs = capacitySlots(metadata, "inputs", 0);
      final int width = inputs.stream().mapToInt(Position::column).max().orElse(-1) + 1;
      final var slots = new ArrayList<>(inputs);
      slots.addAll(capacitySlots(metadata, "outputs", width + 1));
      final int height = slots.stream().mapToInt(Position::row).max().orElse(0);
      return slots.isEmpty() ? Optional.empty() : Optional.of(new Geometry(slots, width, height / 2, "Captured recipe-type capacity"));
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private List<Position> capacitySlots(final Map<String, String> metadata, final String role, final int offset) {
    final var slots = new ArrayList<Position>();
    int row = 0;
    for (final String capability : List.of("item", "fluid")) {
      final int count = Integer.parseInt(metadata.getOrDefault("gt.limit." + role + "." + capability, "0"));
      if (count < 0 || count > 128) throw new IllegalArgumentException("Unusable slot capacity");
      final String group = (capability.equals("item") ? "Item " : "Fluid ") + role;
      for (int slot = 0; slot < count; slot++) slots.add(new Position(group, slot, offset + slot % 3, row + slot / 3));
      row += (count + 2) / 3;
    }
    return slots;
  }

  public void describe(final Map<String, String> fields, final Map<String, String> icons, final Map<String, Integer> colors,
                final JsonObject payload, final JsonObject observed) {
    if (!icon.isBlank()) icons.put("Machine", icon);
    final var duration = integer(observed.has("duration") ? observed.get("duration") : payload.get("duration")).filter(x -> x.signum() > 0);
    duration.ifPresent(ticks -> fields.put("Duration", new BigDecimal(ticks).divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString() + " s"));
    final var input = energy("tickInputs", payload, observed);
    final var output = energy("tickOutputs", payload, observed);
    input.ifPresent(e -> describeEnergy(fields, colors, e, "Energy usage", duration.filter(ticks -> output.isEmpty() && !dynamic(payload, observed))));
    output.ifPresent(e -> describeEnergy(fields, colors, e, "Energy generation", Optional.empty()));
    final var data = object(observed.get("data")).or(() -> object(payload.get("data")));
    data.flatMap(value -> integer(value.get("ebf_temp"))).filter(x -> x.signum() > 0).ifPresent(temperature -> {
      fields.put("Temperature", group(temperature) + " K");
      coils.stream().filter(coil -> temperature.compareTo(BigInteger.valueOf(coil.temperature())) <= 0)
          .min(Comparator.comparingInt(Coil::temperature)).ifPresent(coil -> {
            fields.put("Minimum coil", coil.name());
            if (!coil.item().isBlank()) icons.put("Minimum coil", coil.item());
          });
    });
    for (final String key : List.of("recipeConditions", "conditions")) {
      final var rows = observed.has(key) ? observed.get(key) : payload.get(key);
      if (rows == null || !rows.isJsonArray()) continue;
      for (final var row : rows.getAsJsonArray())
        object(row).ifPresent(condition -> {
          if (!condition.has("type") || !condition.get("type").isJsonPrimitive()) return;
          final String type = condition.get("type").getAsString();
          final String label = switch (type.replaceFirst("^gtceu:", "")) {
            case "cleanroom" -> "Cleanroom";
            case "dimension" -> "Dimension requirement";
            case "research" -> "Research requirement";
            case "biome" -> "Biome requirement";
            default -> "Recipe condition";
          };
          fields.merge(label, type, (first, next) -> first + ", " + next);
        });
      break;
    }
    if (observed.has("researchData") || payload.has("researchData"))
      fields.put("Research", "Required · see Raw JSON for data");
  }

  private void describeEnergy(final Map<String, String> fields, final Map<String, Integer> colors, final Energy energy, final String label,
                              final Optional<BigInteger> ticks) {
    fields.put(label, group(energy.totalPerTick()) + " EU/t");
    final var tier = tiers.stream().filter(value -> energy.voltage().compareTo(BigInteger.valueOf(value.voltage())) <= 0).findFirst();
    tier.ifPresent(value -> {
      fields.put(label, fields.get(label) + " · " + value.name());
      if (value.rgb() != null && value.rgb() >= 0 && value.rgb() <= 0xffffff) colors.put(label, value.rgb());
    });
    if (energy.amperage().compareTo(BigInteger.ONE) > 0) fields.putIfAbsent("Amperage", group(energy.amperage()) + " A");
    ticks.ifPresent(value -> fields.put("Total energy", group(energy.totalPerTick().multiply(value)) + " EU"));
  }

  private Optional<Energy> energy(final String role, final JsonObject payload, final JsonObject observed) {
    final var group = object(observed.get(role)).flatMap(this::eu).or(() -> object(payload.get(role)).flatMap(this::eu));
    if (group.isEmpty() || group.get().size() != 1) return Optional.empty();
    final var row = object(group.get().get(0)).orElseGet(JsonObject::new);
    final var value = row.get("content");
    final var stack = object(value);
    final var voltage = stack.isEmpty() ? integer(value) : integer(stack.get().get("voltage"));
    final var amperage = stack.filter(entry -> entry.has("amperage")).map(entry -> integer(entry.get("amperage"))).orElse(Optional.of(BigInteger.ONE));
    if (voltage.isEmpty() || amperage.isEmpty() || voltage.get().signum() < 1 || amperage.get().signum() < 1)
      return Optional.empty();
    return Optional.of(new Energy(voltage.get().multiply(amperage.get()), voltage.get(), amperage.get()));
  }

  private boolean dynamic(final JsonObject payload, final JsonObject observed) {
    if (payload.has("kubejs:actions") || observed.has("kubejs:actions")) return true;
    final var rows = object(observed.get("tickInputs")).flatMap(this::eu).or(() -> object(payload.get("tickInputs")).flatMap(this::eu));
    return rows.filter(value -> value.size() == 1).flatMap(value -> object(value.get(0))).filter(row -> {
      final var chance = integer(row.get("chance"));
      return chance.isPresent() && !chance.equals(integer(row.get("maxChance")));
    }).isPresent();
  }

  private Optional<JsonArray> eu(final JsonObject group) {
    final var value = group.has("gtceu:eu") ? group.get("gtceu:eu") : group.get("eu");
    return value != null && value.isJsonArray() ? Optional.of(value.getAsJsonArray()) : Optional.empty();
  }

  private Optional<JsonObject> object(final JsonElement value) {
    return value != null && value.isJsonObject() ? Optional.of(value.getAsJsonObject()) : Optional.empty();
  }

  private Optional<BigInteger> integer(final JsonElement value) {
    return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() && value.getAsString().matches("-?[0-9]{1,30}")
        ? Optional.of(value.getAsBigInteger()) : Optional.empty();
  }

  private String group(final BigInteger value) {
    return NumberFormat.getIntegerInstance(Locale.US).format(value);
  }

  private <T> Optional<T> decode(final String raw, final Class<T> type) {
    try {
      return Optional.ofNullable(ProtocolCodec.GSON.fromJson(raw, type));
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private <T> List<T> list(final String raw, final TypeToken<List<T>> type) {
    try {
      final var values = ProtocolCodec.GSON.fromJson(raw, type);
      return values == null ? List.of() : List.copyOf(values);
    } catch (RuntimeException invalid) {
      return List.of();
    }
  }
}
