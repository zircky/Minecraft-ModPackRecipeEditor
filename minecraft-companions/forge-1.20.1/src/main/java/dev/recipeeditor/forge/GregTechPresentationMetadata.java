package dev.recipeeditor.forge;

import com.google.gson.*;
import dev.recipeeditor.companionprotocol.ProtocolCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;
import java.util.function.Supplier;

/**
 * Serializes observations from the installed GTCEu ABI. No widgets cross the protocol.
 */
final class GregTechPresentationMetadata {
  private static final String API = "com.gregtechceu.gtceu.api.";

  private record Cell(String group, int index, int column, int row) {
  }

  private record Grid(List<Cell> slots, int arrowColumn, int arrowRow, String source) {
  }

  private record Tier(String name, long voltage, Integer rgb) {
  }

  private record Coil(String name, int temperature, String item) {
  }

  Map<String, String> shared() {
    final var values = new HashMap<String, String>();
    try {
      final var type = Class.forName(API + "machine.multiblock.CleanroomType");
      final var names = new TreeMap<String, String>();
      for (final var entry : (Iterable<?>) type.getMethod("getAllTypes").invoke(null)) {
        final var id = (String) type.getMethod("getName").invoke(entry);
        final var key = (String) type.getMethod("getTranslationKey").invoke(entry);
        names.put(id, net.minecraft.network.chat.Component.translatable(key).getString());
      }
      values.put("gt.presentation.cleanrooms", ProtocolCodec.GSON.toJson(names));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { /* Optional cleanroom registry. */ }
    try {
      final var type = Class.forName(API + "GTValues");
      final var names = (String[]) type.getField("VN").get(null);
      final var volts = (long[]) type.getField("V").get(null);
      final var colors = (String[]) type.getField("VCF").get(null);
      final var tiers = new ArrayList<Tier>();
      for (int index = 0; index < Math.min(names.length, volts.length); index++)
        tiers.add(new Tier(names[index], volts[index], index < colors.length ? color(colors[index]) : null));
      values.put("gt.presentation.tiers", ProtocolCodec.GSON.toJson(tiers));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { /* Unsupported ABI. */ }
    try {
      final var type = Class.forName(API + "block.ICoilType");
      final var entries = (Map<?, ?>) Class.forName(API + "GTCEuAPI").getField("HEATING_COILS").get(null);
      final var temperatures = new TreeSet<Integer>();
      final var temperature = type.getMethod("getCoilTemperature");
      for (final var key : entries.keySet()) temperatures.add((int) temperature.invoke(key));
      final var minimum = type.getMethod("getMinRequiredType", int.class);
      final var coils = new ArrayList<Coil>();
      for (final int kelvin : temperatures) {
        final var coil = minimum.invoke(null, kelvin);
        if (coil == null) continue;
        final var value = entries.get(coil);
        if (value instanceof Supplier<?> supplier && supplier.get() instanceof Block block) {
          final var id = ForgeRegistries.BLOCKS.getKey(block);
          coils.add(new Coil(block.getName().getString(), (int) temperature.invoke(coil), id == null ? "" : id.toString()));
        }
      }
      values.put("gt.presentation.coils", ProtocolCodec.GSON.toJson(coils));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) { /* Optional coil registry. */ }
    return values;
  }

  private Integer color(final String value) {
    Integer result = null;
    for (int index = 1; index < value.length(); index++)
      if (value.charAt(index - 1) == '§') {
        final var format = ChatFormatting.getByCode(value.charAt(index));
        if (format != null && format.isColor()) result = format.getColor();
      }
    return result;
  }

  void describe(final Object type, final Map<String, String> metadata) {
    try {
      final Grid grid;
      final String source;
      try {
        final var ui = type.getClass().getMethod("getUiLayout").invoke(type);
        grid = grid(type, ui, true);
        source = "GTCEu recipe viewer capability grids";
      } catch (NoSuchMethodException legacy) {
        // The old viewer places renderable capabilities in consecutive 3-wide rows.
        final var ui = type.getClass().getMethod("getRecipeUI").invoke(type);
        if (Boolean.TRUE.equals(ui.getClass().getMethod("hasCustomUI").invoke(ui))) return;
        final var legacyGrid = grid(type, ui, false);
        if (legacyGrid != null) metadata.put("gt.presentation.layout", ProtocolCodec.GSON.toJson(legacyGrid));
        return;
      }
      if (grid != null)
        metadata.put("gt.presentation.layout", ProtocolCodec.GSON.toJson(new Grid(grid.slots, grid.arrowColumn, grid.arrowRow, source)));
    } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
      metadata.put("gt.presentation.layoutStatus", "UNAVAILABLE");
    } finally {
      try {
        final var supplier = type.getClass().getMethod("getIconSupplier").invoke(type);
        if (supplier instanceof Supplier<?> value && value.get() instanceof ItemStack stack && !stack.isEmpty()) {
          final var id = ForgeRegistries.ITEMS.getKey(stack.getItem());
          if (id != null) metadata.put("gt.presentation.icon", id.toString());
        }
      } catch (ReflectiveOperationException | RuntimeException |
               LinkageError ignored) { /* Type may have no item icon. */ }
    }
  }

  private Grid grid(final Object type, final Object ui, final boolean modern) throws ReflectiveOperationException {
    if (ui == null) return null;
    final var cap = Class.forName(API + "capability.recipe.RecipeCapability");
    final var field = cap.getField(modern ? "id" : "name");
    final var input = side(type, ui, modern, cap, field, "inputs", "maxInputs", "IN");
    final var output = side(type, ui, modern, cap, field, "outputs", "maxOutputs", "OUT");
    if (input.isEmpty() && output.isEmpty()) return null;
    final int arrow = width(input);
    final int inputHeight = height(input), outputHeight = height(output), height = Math.max(inputHeight, outputHeight);
    final var cells = new ArrayList<Cell>();
    input.forEach(slot -> cells.add(new Cell(slot.group, slot.index, slot.column, slot.row + (height - inputHeight) / 2)));
    output.forEach(slot -> cells.add(new Cell(slot.group, slot.index, slot.column + arrow + 1, slot.row + (height - outputHeight) / 2)));
    return new Grid(cells, arrow, (height - 1) / 2, "GTCEu default recipe widget groups");
  }

  private List<Cell> side(final Object type, final Object ui, final boolean modern, final Class<?> capability,
                          final java.lang.reflect.Field identifier, final String role, final String field, final String direction) throws ReflectiveOperationException {
    final var slots = new ArrayList<Cell>();
    final var capacities = (Map<?, ?>) type.getClass().getField(field).get(type);
    final var ioType = Class.forName(API + "capability.recipe.IO");
    final var io = ioType.getField(direction).get(null);
    int row = 0;
    for (final var entry : capacities.entrySet()) {
      final var cap = entry.getKey();
      final String id = identifier.get(cap).toString().replaceFirst("^gtceu:", "");
      if (!id.equals("item") && !id.equals("fluid")) continue;
      final int count = ((Number) entry.getValue()).intValue();
      if (count <= 0 || count > 256) continue;
      final String group = (id.equals("item") ? "Item " : "Fluid ") + role;
      if (modern) {
        final var info = ui.getClass().getMethod("capabilityInfo", capability).invoke(ui, cap);
        final var rows = (String[]) info.getClass().getMethod("getRecipeViewerGrid", ioType).invoke(info, io);
        int index = 0;
        for (int y = 0; y < rows.length; y++)
          for (int x = 0; x < rows[y].length() && index < count; x++)
            if (!Character.isWhitespace(rows[y].charAt(x))) slots.add(new Cell(group, index++, x, row + y));
        row += rows.length;
      } else {
        if (!capability.getField("doRenderSlot").getBoolean(cap)) continue;
        for (int index = 0; index < count; index++) slots.add(new Cell(group, index, index % 3, row + index / 3));
        row += (count + 2) / 3;
      }
    }
    return slots;
  }

  private int width(final List<Cell> cells) {
    return cells.stream().mapToInt(Cell::column).max().orElse(-1) + 1;
  }

  private int height(final List<Cell> cells) {
    return cells.stream().mapToInt(Cell::row).max().orElse(-1) + 1;
  }
}
