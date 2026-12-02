package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.material.*;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.Consumer;

/**
 * Optional public material metadata APIs with independently inspected GTCEu layouts.
 */
public final class GregTechMaterialCollector {
  private final Map<String, List<RuntimeData.MaterialForm>> forms = new HashMap<>();
  private final Map<String, Map<String, Object>> previewForms = new HashMap<>();
  private Class<?> materialClass, keyClass;
  private Method materialId, entryLookup, entryMaterial, entryPrefix, prefixId;
  private Field prefixName;
  private boolean modernRegistry;

  public List<Runnable> jobs(final Consumer<RuntimeData.Material> output, final List<String> diagnostics) {
    if (!ModList.get().isLoaded("gtceu")) {
      diagnostics.add("Materials: GTCEu is not installed");
      return List.of();
    }
    final String version = ModList.get().getModContainerById("gtceu").orElseThrow().getModInfo().getVersion().toString();
    modernRegistry = version.equals("8.0.0-SNAPSHOT+e24b238");
    if (!modernRegistry && !version.equals("7.5.3")) {
      diagnostics.add("Materials: unsupported GTCEu ABI " + version);
      return List.of();
    }
    try {
      initialize();
      final var registry = materials();
      final var jobs = new ArrayList<Runnable>();
      ForgeRegistries.ITEMS.forEach(item -> jobs.add(() -> link(item, RuntimeData.Kind.ITEM, ForgeRegistries.ITEMS.getKey(item).toString(), diagnostics)));
      ForgeRegistries.BLOCKS.forEach(block -> jobs.add(() -> link(block, RuntimeData.Kind.BLOCK, ForgeRegistries.BLOCKS.getKey(block).toString(), diagnostics)));
      for (final Object material : registry)
        jobs.add(() -> {
          try {
            output.accept(collect(material));
          } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            diagnostic(diagnostics, "Material conversion failed: " + failure.getClass().getSimpleName());
          }
        });
      diagnostics.add("Materials: GTCEu " + version + " public registry API; all forms checked against actual Forge registrations");
      return jobs;
    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
      diagnostics.add("Materials: required GT public API unavailable: " + failure.getClass().getSimpleName());
      return List.of();
    }
  }

  private Iterable<?> materials() throws ReflectiveOperationException {
    if (modernRegistry)
      return (Iterable<?>) Class.forName("com.gregtechceu.gtceu.api.registry.GTRegistries").getField("MATERIALS").get(null);
    final var manager = Class.forName("com.gregtechceu.gtceu.api.GTCEuAPI").getField("materialManager").get(null);
    return (Iterable<?>) Class.forName("com.gregtechceu.gtceu.api.data.chemical.material.IMaterialRegistryManager")
        .getMethod("getRegisteredMaterials").invoke(manager);
  }

  private void initialize() throws ReflectiveOperationException {
    materialClass = Class.forName("com.gregtechceu.gtceu.api.data.chemical.material.Material");
    keyClass = Class.forName("com.gregtechceu.gtceu.api.fluids.store.FluidStorageKey");
    materialId = materialClass.getMethod(modernRegistry ? "getID" : "getResourceLocation");
    final var entry = Class.forName("com.gregtechceu.gtceu.api.data.chemical.material.stack.MaterialEntry");
    entryLookup = Class.forName("com.gregtechceu.gtceu.api.data.chemical.ChemicalHelper").getMethod("getMaterialEntry", ItemLike.class);
    entryMaterial = entry.getMethod("material");
    entryPrefix = entry.getMethod("tagPrefix");
    final var prefix = Class.forName("com.gregtechceu.gtceu.api.data.tag.TagPrefix");
    if (modernRegistry) prefixId = prefix.getMethod("id");
    else prefixName = prefix.getField("name");
  }

  private void link(final ItemLike item, final RuntimeData.Kind kind, final String resource, final List<String> diagnostics) {
    if (resource.equals("minecraft:air")) return;
    try {
      final Object entry = entryLookup.invoke(null, item);
      if (entry == null) return;
      final Object material = entryMaterial.invoke(entry), prefix = entryPrefix.invoke(entry);
      if (material == null || prefix == null) return;
      final String id = materialId.invoke(material).toString();
      forms.computeIfAbsent(id, k -> new ArrayList<>()).add(new RuntimeData.MaterialForm(
          (modernRegistry ? prefixId.invoke(prefix) : prefixName.get(prefix)).toString(), kind, resource));
      if (modernRegistry && kind == RuntimeData.Kind.ITEM) {
        final Class<?> prefixClass = prefix.getClass();
        final Object iconType = prefixClass.getMethod("getMaterialIconType", materialClass).invoke(prefix, material);
        if (iconType != null) {
          final var details = new TreeMap<String, Object>();
          details.put("iconType", iconType.getClass().getMethod("name").invoke(iconType).toString());
          final var ores = (Map<?, ?>) prefixClass.getField("ORES").get(null);
          final Object ore = ores.get(prefix);
          if (ore != null)
            details.put("oreBaseModel", ore.getClass().getMethod("baseModelLocation").invoke(ore).toString());
          previewForms.computeIfAbsent(id, k -> new TreeMap<>()).put(resource, details);
        }
      }
    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
      diagnostic(diagnostics, "Material item link unavailable: " + resource);
    }
  }

  private RuntimeData.Material collect(final Object material) throws ReflectiveOperationException {
    final String id = materialId.invoke(material).toString();
    final var properties = new TreeMap<String, String>();
    final Class<?> propertyKey = Class.forName("com.gregtechceu.gtceu.api.data.chemical.material.properties.PropertyKey");
    for (final var field : propertyKey.getFields())
      if (Modifier.isStatic(field.getModifiers()) && field.getType() == propertyKey) {
        final Object property = materialClass.getMethod("getProperty", propertyKey).invoke(material, field.get(null));
        if (property != null) {
          final String propertyName = propertyKey.getMethod("getKey").invoke(field.get(null)).toString();
          properties.put(propertyName, property.getClass().getSimpleName());
          for (final var getter : property.getClass().getMethods()) {
            final var type = getter.getReturnType();
            if (getter.getParameterCount() != 0 || Modifier.isStatic(getter.getModifiers()) || !getter.getDeclaringClass().getPackageName().equals("com.gregtechceu.gtceu.api.data.chemical.material.properties"))
              continue;
            if (!(getter.getName().startsWith("get") || getter.getName().startsWith("is"))) continue;
            if (type.isPrimitive() || type == String.class || type.isEnum())
              properties.put(propertyName + "." + getter.getName(), Objects.toString(getter.invoke(property), "UNKNOWN"));
          }
        }
      }
    // GT8's public MaterialFlags.toString emits each actual flag followed by a newline, including addon flags.
    final var flags = Objects.toString(materialClass.getMethod("getFlags").invoke(material)).lines().map(String::strip).filter(value -> !value.isEmpty()).toList();
    final var actualForms = new ArrayList<>(forms.getOrDefault(id, List.of()));
    if ((boolean) materialClass.getMethod("hasFluid").invoke(material))
      for (final Object key : (Collection<?>) keyClass.getMethod("allKeys").invoke(null)) {
        final Object value = materialClass.getMethod("getFluid", keyClass).invoke(material, key);
        if (value instanceof Fluid fluid) {
          final String prefix = "fluid/" + keyClass.getMethod("getResourceLocation").invoke(key);
          addFluid(actualForms, prefix, fluid);
          if (fluid instanceof FlowingFluid flowing) addFluid(actualForms, prefix + "/flowing", flowing.getFlowing());
        }
      }
    final var component = (Component) materialClass.getMethod("getLocalizedName").invoke(material);
    final String key = materialClass.getMethod("getUnlocalizedName").invoke(material).toString();
    final var metadata = new TreeMap<String, String>();
    metadata.put("adapter", modernRegistry ? "gtceu-materials-8-e24b238" : "gtceu-materials-7.5.3");
    metadata.put("propertiesDescription", Objects.toString(materialClass.getMethod("getProperties").invoke(material)));
    metadata.put("flagsDescription", Objects.toString(materialClass.getMethod("getFlags").invoke(material)));
    metadata.put("formula", Objects.toString(materialClass.getMethod("getChemicalFormula").invoke(material), ""));
    metadata.put("components", Objects.toString(materialClass.getMethod("getMaterialComponents").invoke(material)));
    metadata.put("nameComponent", Component.Serializer.toJson(component));
    if (modernRegistry) captureModernVisuals(material, id, metadata);
    return new RuntimeData.Material(id, component.getString(), key, Map.of(), properties, flags, actualForms.stream().distinct().toList(), metadata);
  }

  private void captureModernVisuals(final Object material, final String id, final Map<String, String> metadata) throws ReflectiveOperationException {
    final var colors = new ArrayList<String>();
    final var color = materialClass.getMethod("getLayerARGB", int.class);
    for (int layer = 0; layer < 10; layer++)
      colors.add(String.format(Locale.ROOT, "%08x", (Integer) color.invoke(material, layer)));
    metadata.put("preview.layerArgb", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(colors));
    final var iconSets = new ArrayList<String>();
    Object iconSet = materialClass.getMethod("getMaterialIconSet").invoke(material);
    final var seen = new HashSet<Object>();
    while (iconSet != null && seen.add(iconSet) && iconSets.size() < 32) {
      iconSets.add(iconSet.getClass().getField("id").get(iconSet).toString());
      iconSet = iconSet.getClass().getField("parentIconset").get(iconSet);
    }
    metadata.put("preview.iconSets", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(iconSets));
    metadata.put("preview.forms", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(previewForms.getOrDefault(id, Map.of())));
    metadata.put("preview.rules", "gtceu-e24b238-layer-argb-v1");
  }

  private void addFluid(final List<RuntimeData.MaterialForm> values, final String prefix, final Fluid fluid) {
    final var id = ForgeRegistries.FLUIDS.getKey(fluid);
    if (id != null && !id.toString().equals("minecraft:empty") && ForgeRegistries.FLUIDS.getValue(id) == fluid)
      values.add(new RuntimeData.MaterialForm(prefix, RuntimeData.Kind.FLUID, id.toString()));
  }

  private void diagnostic(final List<String> diagnostics, final String message) {
    if (diagnostics.size() < 256) diagnostics.add(message);
  }
}
