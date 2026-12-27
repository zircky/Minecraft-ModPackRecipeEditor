package dev.recipeeditor.companionserver;

import dev.recipeeditor.companionprotocol.RuntimeData;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.Consumer;

/** Single-use collector. Only loader bridges depend on Minecraft classes. */
public abstract class MaterialCollector {
  private final Map<String, List<RuntimeData.MaterialForm>> forms = new HashMap<>();
  private final Map<String, Map<String, Object>> previewForms = new HashMap<>();
  private Class<?> materialClass, keyClass;
  private Method materialId, entryLookup, entryMaterial, entryPrefix, prefixId;
  private Field prefixName, legacyMaterial, legacyPrefix;
  private boolean namespacedPrefix;

  private int count, failures;
  private final Set<String> failed = new LinkedHashSet<>();

  Class<?> resolve(String name) throws ClassNotFoundException {
    return Class.forName(name, false, getClass().getClassLoader());
  }

  protected abstract void registrations(Consumer<Object> items, Consumer<Object> blocks);
  protected abstract String resource(Object value, RuntimeData.Kind kind);
  protected abstract String display(Object component, Map<String, String> metadata);
  protected abstract Object parent(Object value);
  protected abstract void addFluid(List<RuntimeData.MaterialForm> forms, String prefix, Object fluid);

  protected List<Runnable> schedule(String version, boolean neo, Class<?> itemLike, Class<?> location,
                                    Consumer<RuntimeData.Material> output, List<String> diagnostics) {
    var jobs = new ArrayList<Runnable>();
    try {
      var api = MaterialApi.discover(this::resolve, location);
      diagnostics.add("Material probes: " + String.join(", ", api.probes()));
      materialClass = api.material();
      materialId = api.id();
      optional("material links", () -> {
        initialize(itemLike, location, diagnostics);
        registrations(item -> jobs.add(() -> link(item, RuntimeData.Kind.ITEM)),
            block -> jobs.add(() -> link(block, RuntimeData.Kind.BLOCK)));
        diagnostics.add("Material probes: OK ChemicalHelper." + entryLookup.getName() + ", "
            + (namespacedPrefix ? "TagPrefix.id" : "TagPrefix.name"));
      });
      optional("FluidStorageKey", () -> keyClass = resolve(MaterialApi.API + "fluids.store.FluidStorageKey"));
      var ids = new HashSet<String>();
      for (Object material : api.registry()) {
        jobs.add(() -> optional("material conversion", () -> {
          var row = collect(material);
          if (count >= 20_000 || !ids.add(row.id())) throw new IllegalStateException("duplicate or excess material " + row.id());
          output.accept(row);
          count++;
        }));
      }
    } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
      jobs.clear();
      fail("registry/identifier", e);
    }
    jobs.add(() -> diagnostics.add(MaterialApi.status(version, neo, count, failures)
        + (failed.isEmpty() ? "" : ": " + String.join("; ", failed))));
    return jobs;
  }

  private interface Probe { void run() throws ReflectiveOperationException; }

  private void optional(String probe, Probe action) {
    try {
      action.run();
    } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
      fail(probe, failure);
    }
  }

  private void fail(String probe, Throwable failure) {
    failures++;
    if (failed.size() < 5) failed.add(probe + ": " + MaterialApi.reason(failure));
  }

  private void initialize(Class<?> itemLike, Class<?> location, List<String> diagnostics) throws ReflectiveOperationException {
    var prefix = resolve(MaterialApi.API + "data.tag.TagPrefix");
    var helper = resolve(MaterialApi.API + "data.chemical.ChemicalHelper");
    try {
      var entry = resolve(MaterialApi.API + "data.chemical.material.stack.MaterialEntry");
      entryLookup = helper.getMethod("getMaterialEntry", itemLike);
      entryMaterial = entry.getMethod("material");
      entryPrefix = entry.getMethod("tagPrefix");
      if (!Modifier.isStatic(entryLookup.getModifiers()) || !entry.isAssignableFrom(entryLookup.getReturnType())
          || !materialClass.isAssignableFrom(entryMaterial.getReturnType()) || !prefix.isAssignableFrom(entryPrefix.getReturnType()))
        throw new NoSuchMethodException("ChemicalHelper.getMaterialEntry or MaterialEntry.material/tagPrefix return type");
    } catch (ReflectiveOperationException | LinkageError unavailable) {
      diagnostics.add("Material probes: MaterialEntry failed: " + MaterialApi.reason(unavailable));
      var entry = resolve(MaterialApi.API + "data.chemical.material.stack.UnificationEntry");
      entryLookup = helper.getMethod("getUnificationEntry", itemLike);
      legacyMaterial = entry.getField("material");
      legacyPrefix = entry.getField("tagPrefix");
      if (!Modifier.isStatic(entryLookup.getModifiers()) || !entry.isAssignableFrom(entryLookup.getReturnType())
          || !materialClass.isAssignableFrom(legacyMaterial.getType()) || !prefix.isAssignableFrom(legacyPrefix.getType()))
        throw new NoSuchFieldException("ChemicalHelper.getUnificationEntry or UnificationEntry.material/tagPrefix type");
    }
    try {
      prefixId = prefix.getMethod("id");
      namespacedPrefix = location.isAssignableFrom(prefixId.getReturnType());
    } catch (NoSuchMethodException legacy) {
      namespacedPrefix = false;
    }
    if (!namespacedPrefix) {
      prefixName = prefix.getField("name");
      if (prefixName.getType() != String.class) throw new NoSuchFieldException("TagPrefix.name: expected String");
    }
  }

  private void link(Object item, RuntimeData.Kind kind) {
    try {
      String resource = resource(item, kind);
      if (resource.equals("minecraft:air")) return;
      final Object entry = entryLookup.invoke(null, item);
      if (entry == null) return;
      final Object material = legacyMaterial == null ? entryMaterial.invoke(entry) : legacyMaterial.get(entry);
      final Object prefix = legacyPrefix == null ? entryPrefix.invoke(entry) : legacyPrefix.get(entry);
      if (material == null || prefix == null) return;
      final String id = materialId.invoke(material).toString();
      forms.computeIfAbsent(id, k -> new ArrayList<>()).add(new RuntimeData.MaterialForm(
          (namespacedPrefix ? prefixId.invoke(prefix) : prefixName.get(prefix)).toString(), kind, resource));
      if (namespacedPrefix && kind == RuntimeData.Kind.ITEM) {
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
      fail("material links/preview", failure);
    }
  }

  private RuntimeData.Material collect(final Object material) throws ReflectiveOperationException {
    final String id = materialId.invoke(material).toString();
    final var properties = new TreeMap<String, String>();
    optional("properties", () -> collectProperties(material, properties));
    var metadata = new TreeMap<String, String>();
    for (String[] getter : List.of(new String[]{"propertiesDescription", "getProperties"},
        new String[]{"flagsDescription", "getFlags"}, new String[]{"formula", "getChemicalFormula"},
        new String[]{"components", "getMaterialComponents"}, new String[]{"translation", "getUnlocalizedName"}))
      optional(getter[1], () -> metadata.put(getter[0], Objects.toString(materialClass.getMethod(getter[1]).invoke(material), "")));
    optional("getLocalizedName", () -> metadata.put("display", display(materialClass.getMethod("getLocalizedName").invoke(material), metadata)));
    var flags = metadata.getOrDefault("flagsDescription", "").lines().map(String::strip).filter(value -> !value.isEmpty()).toList();
    var actualForms = new ArrayList<>(forms.getOrDefault(id, List.of()));
    if (keyClass != null) optional("fluid forms", () -> collectFluids(material, actualForms));
    metadata.put("adapter", "gtceu-materials-probed-v1");
    if (namespacedPrefix) optional("icon sets", () -> captureModernVisuals(material, id, metadata));
    String name = metadata.remove("display");
    String key = metadata.remove("translation");
    return new RuntimeData.Material(id, name == null || name.isBlank() ? id : name, Objects.toString(key, ""),
        Map.of(), properties, flags, actualForms.stream().distinct().toList(), metadata);
  }

  private void collectProperties(Object material, Map<String, String> properties) throws ReflectiveOperationException {
    final Class<?> propertyKey = resolve("com.gregtechceu.gtceu.api.data.chemical.material.properties.PropertyKey");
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
  }

  private void collectFluids(Object material, List<RuntimeData.MaterialForm> actualForms) throws ReflectiveOperationException {
    if ((boolean) materialClass.getMethod("hasFluid").invoke(material))
      for (final Object key : (Collection<?>) keyClass.getMethod("allKeys").invoke(null)) {
        final Object value = materialClass.getMethod("getFluid", keyClass).invoke(material, key);
        if (value != null)
          addFluid(actualForms, "fluid/" + keyClass.getMethod("getResourceLocation").invoke(key), value);
      }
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
      iconSet = parent(iconSet.getClass().getField("parentIconset").get(iconSet));
    }
    metadata.put("preview.iconSets", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(iconSets));
    metadata.put("preview.forms", dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.toJson(previewForms.getOrDefault(id, Map.of())));
    metadata.put("preview.rules", "gtceu-layer-argb-v1");
  }

}
