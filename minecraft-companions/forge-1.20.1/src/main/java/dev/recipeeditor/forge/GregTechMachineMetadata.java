package dev.recipeeditor.forge;

import dev.recipeeditor.companionprotocol.RuntimeData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.*;

/** Reads optional public GTCEu and KubeJS APIs on the game server thread. */
final class GregTechMachineMetadata {
    record Registry(Map<ResourceLocation, RuntimeData.Registry> types, List<RuntimeData.Registry> machines,
                    boolean machineRegistryAvailable) {}

    Registry collect() {
        final var mod = ModList.get().getModContainerById("gtceu");
        if (mod.isEmpty()) return new Registry(Map.of(), List.of(), false);
        try {
            final var gt = Class.forName("com.gregtechceu.gtceu.api.registry.GTRegistries");
            final var typeRegistry = entries(gt, "RECIPE_TYPES");
            final var identity = new IdentityHashMap<Object, ResourceLocation>();
            typeRegistry.forEach(entry -> identity.put(entry.getValue(), (ResourceLocation) entry.getKey()));
            final var modInfo = mod.orElseThrow().getModInfo();
            final var build = new TreeMap<String, String>();
            build.put("gt.machineVersion", modInfo.getVersion().toString());
            try {
                final var path = modInfo.getOwningFile().getFile().getFilePath();
                final var digest = MessageDigest.getInstance("SHA-256");
                try (final var in = new DigestInputStream(Files.newInputStream(path), digest)) {
                    in.transferTo(java.io.OutputStream.nullOutputStream());
                }
                build.put("gt.jarSha256", HexFormat.of().formatHex(digest.digest()));
            } catch (java.io.IOException | java.security.NoSuchAlgorithmException unavailable) {
                build.put("gt.buildStatus", "JAR_CHECKSUM_UNAVAILABLE");
            }
            final var schemas = schemas();
            final var machines = machines(gt, identity);
            final var presentation = new GregTechPresentationMetadata();
            build.putAll(presentation.shared());
            build.put("gt.machineRegistryStatus", machines.isPresent() ? "OBSERVED" : "UNAVAILABLE");
            final var types = new TreeMap<ResourceLocation, RuntimeData.Registry>();
            for (final var entry : typeRegistry) {
                final var id = (ResourceLocation) entry.getKey();
                final var type = entry.getValue();
                final var fields = new TreeMap<>(build);
                fields.put("gt.registry", "GTCEU");
                fields.put("namespace", id.getNamespace());
                limits(type, fields);
                presentation.describe(type, fields);
                final String label = typeName(type, id, fields);
                readSchema(schemas, id, fields);
                final var serializer = ForgeRegistries.RECIPE_SERIALIZERS.getValue(id);
                if (serializer != null && ForgeRegistries.RECIPE_SERIALIZERS.containsKey(id)
                        && serializer.getClass().getName().equals("com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer"))
                    fields.putIfAbsent("gt.serializer", id.toString());
                types.put(id, new RuntimeData.Registry(RuntimeData.Kind.RECIPE_TYPE, id.toString(), label,
                        type.getClass().getName(), fields, Map.of()));
            }
            return new Registry(types, machines.orElse(List.of()), machines.isPresent());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return new Registry(Map.of(), List.of(), false);
        }
    }

    @SuppressWarnings("unchecked")
    private Set<Map.Entry<?, ?>> entries(final Class<?> gt, final String field) throws ReflectiveOperationException {
        final Object registry = gt.getField(field).get(null);
        return (Set<Map.Entry<?, ?>>) registry.getClass().getMethod("entries").invoke(registry);
    }

    private Optional<List<RuntimeData.Registry>> machines(final Class<?> gt, final Map<Object, ResourceLocation> identity) {
        final var result = new ArrayList<RuntimeData.Registry>();
        try {
            for (final var entry : entries(gt, "MACHINES")) {
                final var id = (ResourceLocation) entry.getKey();
                final var machine = entry.getValue();
                final var fields = new TreeMap<String, String>();
                final var links = new TreeSet<String>();
                String label = id.toString();
                try {
                    final var key = (String) machine.getClass().getMethod("getDescriptionId").invoke(machine);
                    if (key != null && !key.isBlank()) {
                        fields.put("translationKey", key);
                        label = Component.translatable(key).getString();
                    }
                    final var recipeTypes = (Object[]) machine.getClass().getMethod("getRecipeTypes").invoke(machine);
                    boolean unresolved = false;
                    for (final Object type : recipeTypes) {
                        final var typeId = identity.get(type);
                        if (typeId == null) unresolved = true;
                        else links.add(typeId.toString());
                    }
                    fields.put("gt.machineLinks", unresolved ? "PARTIAL" : "OBSERVED");
                } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                    fields.put("gt.machineLinks", "UNKNOWN");
                }
                result.add(new RuntimeData.Registry(RuntimeData.Kind.GTCEU_MACHINE, id.toString(), label,
                        machine.getClass().getName(), fields, Map.of("gt.recipeTypes", List.copyOf(links))));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // Registry API is optional. The type catalog remains usable independently.
            return Optional.empty();
        }
        return Optional.of(List.copyOf(result));
    }

    private String typeName(final Object type, final ResourceLocation id, final Map<String, String> fields) {
        try {
            final var category = type.getClass().getMethod("getCategory").invoke(type);
            if (category != null) {
                final String key = (String) category.getClass().getMethod("getLanguageKey").invoke(category);
                if (key != null && !key.isBlank()) {
                    fields.put("translationKey", key);
                    final String display = Component.translatable(key).getString();
                    if (!display.equals(key)) return display;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // The registry ID is still known.
        }
        return id.toString();
    }

    private void limits(final Object type, final Map<String, String> fields) {
        try {
            final var capability = Class.forName("com.gregtechceu.gtceu.api.capability.recipe.RecipeCapability");
            final Field identifier = capabilityId(capability);
            final var limits = new TreeMap<String, String>();
            for (final var direction : Map.of("inputs", "maxInputs", "outputs", "maxOutputs").entrySet()) {
                final var values = (Map<?, ?>) type.getClass().getField(direction.getValue()).get(type);
                for (final var entry : values.entrySet()) {
                    final var key = identifier.get(entry.getKey());
                    final String name = key instanceof ResourceLocation id && id.getNamespace().equals("gtceu")
                            ? id.getPath() : Objects.toString(key, "");
                    final int count = ((Number) entry.getValue()).intValue();
                    if (!name.isEmpty() && count >= 0)
                        limits.put("gt.limit." + direction.getKey() + "." + name, Integer.toString(count));
                }
            }
            fields.putAll(limits);
            fields.put("gt.capabilityStatus", "OBSERVED");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            fields.put("gt.capabilityStatus", "UNKNOWN");
        }
    }

    private Field capabilityId(final Class<?> capability) throws NoSuchFieldException {
        for (final String name : List.of("id", "registryName", "name")) {
            try { return capability.getField(name); }
            catch (NoSuchFieldException unavailable) { /* Try the next public ABI. */ }
        }
        throw new NoSuchFieldException("RecipeCapability identifier");
    }

    private Map<?, ?> schemas() {
        if (!ModList.get().isLoaded("kubejs")) return null;
        try {
            final var namespace = Class.forName("dev.latvian.mods.kubejs.recipe.schema.RecipeNamespace");
            return (Map<?, ?>) namespace.getMethod("getAll").invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private void readSchema(final Map<?, ?> namespaces, final ResourceLocation id, final Map<String, String> fields) {
        fields.put("gt.schemaStatus", "UNAVAILABLE");
        if (namespaces == null || namespaces.isEmpty()) return;
        try {
            final var namespace = namespaces.get(id.getNamespace());
            final var type = namespace instanceof Map<?, ?> entries ? entries.get(id.getPath()) : null;
            if (type == null) {
                fields.put("gt.schemaStatus", "ABSENT");
                return;
            }
            final var schema = type.getClass().getField("schema").get(type);
            final var keys = (Object[]) schema.getClass().getField("keys").get(schema);
            final var metadata = new TreeMap<String, String>();
            for (final Object key : keys) {
                final var keyClass = key.getClass();
                final String name = (String) keyClass.getField("name").get(key);
                final boolean optional = (boolean) keyClass.getMethod("optional").invoke(key);
                final var component = keyClass.getField("component").get(key);
                metadata.put("gt.schemaKey." + name, (optional ? "OPTIONAL " : "REQUIRED ") + component.getClass().getName());
            }
            final var serializer = type.getClass().getMethod("getSerializer").invoke(type);
            if (serializer instanceof RecipeSerializer<?> value) {
                final var key = ForgeRegistries.RECIPE_SERIALIZERS.getKey(value);
                if (key != null) metadata.put("gt.serializer", key.toString());
            }
            metadata.put("gt.schemaStatus", "OBSERVED");
            fields.putAll(metadata);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // Do not infer a schema from a registered recipe type.
        }
    }
}
