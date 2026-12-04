package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.ProtocolCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Collects the optional GTCEu ABI from registered recipe types on the server thread. */
final class GregTechRecipeTypeMetadata {
  private static final String API = "com.gregtechceu.gtceu.api.";
  private final Map<String, String> shared;

  GregTechRecipeTypeMetadata() {
    final var fields = new HashMap<String, String>();
    ModList.get().getModContainerById("gtceu").ifPresent(mod -> {
      fields.put("gt.machineVersion", mod.getModInfo().getVersion().toString());
      captureTiers(fields);
      captureChanceScale(fields);
      captureCoils(fields);
    });
    shared = Map.copyOf(fields);
  }

  boolean recognizes(final Object type) {
    return !shared.isEmpty() && type.getClass().getName().equals(API + "recipe.GTRecipeType");
  }

  Map<String, String> describe(final Object type) {
    final var fields = new HashMap<>(shared);
    fields.put("gt.registry", "GTCEU");
    try {
      final var counts = new HashMap<String, String>();
      limits(type, "maxInputs", "inputs", counts);
      limits(type, "maxOutputs", "outputs", counts);
      fields.putAll(counts);
      fields.put("gt.capabilityStatus", "OBSERVED");
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      fields.put("gt.capabilityStatus", "UNKNOWN");
    }
    try {
      if (type.getClass().getMethod("getIconSupplier").invoke(type) instanceof Supplier<?> icon
          && icon.get() instanceof ItemStack stack && !stack.isEmpty())
        fields.put("gt.presentation.icon", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // Some types have no portable item icon.
    }
    try {
      if (type.getClass().getMethod("getTranslationKey").invoke(type) instanceof String key && !key.isBlank())
        fields.put("translationKey", key);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // The registry ID remains available as a display fallback.
    }
    return fields;
  }

  String displayName(final String id, final Map<String, String> fields) {
    final String key = fields.get("translationKey");
    if (key == null) return id;
    final String label = Component.translatable(key).getString();
    return label.equals(key) ? id : label;
  }

  private void limits(final Object type, final String field, final String direction, final Map<String, String> values)
      throws ReflectiveOperationException {
    final var limits = (Map<?, ?>) type.getClass().getField(field).get(type);
    for (final var entry : limits.entrySet()) {
      final var id = (ResourceLocation) entry.getKey().getClass().getMethod("getId").invoke(entry.getKey());
      final String name = id.getNamespace().equals("gtceu") ? id.getPath() : id.toString();
      values.put("gt.limit." + direction + "." + name, entry.getValue().toString());
    }
  }

  private void captureChanceScale(final Map<String, String> fields) {
    try {
      final var type = Class.forName(API + "recipe.chance.logic.ChanceLogic");
      final int scale = (int) type.getMethod("getMaxChancedValue").invoke(null);
      if (scale > 0) fields.put("gt.chanceScale", Integer.toString(scale));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // Without a captured scale, use only explicitly stored ratios.
    }
  }

  private void captureTiers(final Map<String, String> fields) {
    try {
      final var type = Class.forName(API + "GTValues");
      final var names = (String[]) type.getField("VN").get(null);
      final var voltage = (long[]) type.getField("V").get(null);
      final var colors = (String[]) type.getField("VCF").get(null);
      final var tiers = new ArrayList<Tier>();
      for (int i = 0; i < Math.min(names.length, voltage.length); i++) {
        final var color = i < colors.length ? color(colors[i]) : null;
        tiers.add(new Tier(names[i], voltage[i], color));
      }
      fields.put("gt.presentation.tiers", ProtocolCodec.GSON.toJson(tiers));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // A numeric voltage does not establish a tier without the mod's thresholds.
    }
  }

  private Integer color(final String value) {
    for (int i = value.length() - 1; i >= 1; i--) {
      if (value.charAt(i - 1) != '\u00a7') continue;
      final var format = ChatFormatting.getByCode(value.charAt(i));
      if (format != null && format.isColor()) return format.getColor();
    }
    return null;
  }

  private void captureCoils(final Map<String, String> fields) {
    try {
      final var api = Class.forName(API + "GTCEuAPI");
      final var type = Class.forName(API + "block.ICoilType");
      final var temperature = type.getMethod("getCoilTemperature");
      final var coils = new ArrayList<Coil>();
      final var registry = (Map<?, ?>) api.getField("HEATING_COILS").get(null);
      for (final var entry : registry.entrySet()) {
        if (entry.getValue() instanceof Supplier<?> supplier && supplier.get() instanceof Block block) {
          final var id = BuiltInRegistries.BLOCK.getKey(block);
          coils.add(new Coil(block.getName().getString(), (int) temperature.invoke(entry.getKey()), id.toString()));
        }
      }
      coils.sort(java.util.Comparator.comparingInt(Coil::temperature).thenComparing(Coil::item));
      if (!coils.isEmpty()) fields.put("gt.presentation.coils", ProtocolCodec.GSON.toJson(coils));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      // Coil requirements remain unknown if the installed mod does not expose its registry.
    }
  }

  private record Coil(String name, int temperature, String item) {}

  private record Tier(String name, long voltage, Integer rgb) {
  }
}
