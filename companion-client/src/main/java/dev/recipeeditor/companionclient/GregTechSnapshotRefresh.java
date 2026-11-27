package dev.recipeeditor.companionclient;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionprotocol.RuntimeData.*;
import java.util.*;
import java.util.function.Predicate;

final class GregTechSnapshotRefresh {
    Snapshot standalone(final String id, final Environment environment, final List<GregTechRow> rows,
            final List<String> diagnostics, final List<Mod> mods) {
        if(mods.stream().noneMatch(mod->mod.id().equals("gtceu")))
            throw new IllegalArgumentException("Missing running GTCEu mod metadata");
        final var base=new Snapshot(2,id,true,environment,List.of(),List.of(),List.of(),mods,List.of(RuntimeData.GTCEU_ONLY));
        return merge(base,id,environment,rows,diagnostics);
    }
    Snapshot merge(final Snapshot base, final String snapshotId, final Environment environment,
            final List<GregTechRow> rows, final List<String> diagnostics) {
        final var previous = base.environment();
        if (!base.complete() || !previous.sourceInstance().equals(environment.sourceInstance())
                || !previous.minecraftVersion().equals(environment.minecraftVersion())
                || !previous.loader().equals(environment.loader()) || !previous.loaderVersion().equals(environment.loaderVersion()))
            throw new IllegalArgumentException("Scoped refresh requires a base snapshot from the same installation");

        final var registries = new ArrayList<Registry>();
        final var recipes = new ArrayList<Recipe>();
        final var typeIds = new HashSet<String>();
        for (final var row : rows) {
            final var registry = row.registry();
            if (registry == null) recipes.add(row.recipe());
            else if (registry.kind()==Kind.GTCEU_MACHINE) registries.add(registry);
            else if (registry.kind()==Kind.RECIPE_TYPE && "GTCEU".equals(registry.metadata().get("gt.registry"))) {
                registries.add(registry);
                typeIds.add(registry.id());
            } else throw new IllegalArgumentException("Unexpected registry in GTCEu refresh: "+registry.id());
        }
        if (typeIds.isEmpty()) throw new IllegalArgumentException("Scoped refresh did not capture a GTCEu registry");
        final var currentTypeIds = Set.copyOf(typeIds);
        final Predicate<Registry> gtRegistry = row -> row.kind()==Kind.GTCEU_MACHINE || row.kind()==Kind.RECIPE_TYPE
                && (typeIds.contains(row.id()) || row.metadata().containsKey("gt.machineVersion")
                    || "GTCEU".equals(row.metadata().get("gt.registry"))
                    || row.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipeType"));
        base.registries().stream().filter(gtRegistry).filter(row->row.kind()==Kind.RECIPE_TYPE).map(Registry::id).forEach(typeIds::add);
        base.registries().stream().filter(gtRegistry.negate()).forEach(registries::add);
        base.recipes().stream().filter(row -> !typeIds.contains(row.type()) && !row.adapter().startsWith("gtceu-")
                && !row.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipe")
                && !row.serializer().equals("gtceu:machine")).forEach(recipes::add);
        final var notes = new LinkedHashSet<>(base.diagnostics());
        notes.addAll(diagnostics);
        notes.removeIf(note->note.startsWith(RuntimeData.PREVIEW_SCOPE));
        notes.add(RuntimeData.PREVIEW_SCOPE + base.previewScopeId());
        final var previousTypes = new TreeMap<String,Registry>();
        base.registries().stream().filter(row->"GTCEU".equals(row.metadata().get("gt.registry")))
                .forEach(row->previousTypes.put(row.id(),row));
        if (!previousTypes.isEmpty()) {
            final var added = new TreeSet<>(currentTypeIds);
            added.removeAll(previousTypes.keySet());
            final var removed = new TreeSet<>(previousTypes.keySet());
            removed.removeAll(currentTypeIds);
            final var limits = changed(registries,previousTypes,"gt.limit.","gt.capabilityStatus");
            final var schemas = changed(registries,previousTypes,"gt.schemaKey.","gt.schemaStatus");
            notes.add("GTCEu registry differences · added: "+added+" · removed: "+removed
                    +" · changed limits: "+limits+" · changed schemas: "+schemas);
        }
        if(!base.gregTechOnly())notes.add("GTCEu registries and recipes refreshed. Other records retained from " + previous.collectedAt());
        return new Snapshot(base.schemaVersion(),snapshotId,true,environment,registries,base.tags(),recipes,
                base.mods(),List.copyOf(notes),base.materials());
    }

    private List<String> changed(final List<Registry> registries,final Map<String,Registry> previous,
            final String prefix,final String status) {
        return registries.stream().filter(row->row.kind()==Kind.RECIPE_TYPE && previous.containsKey(row.id()))
                .filter(row->!metadata(row,prefix,status).equals(metadata(previous.get(row.id()),prefix,status)))
                .map(Registry::id).sorted().toList();
    }

    private List<Map.Entry<String,String>> metadata(final Registry row,final String prefix,final String status) {
        return row.metadata().entrySet().stream().filter(entry->entry.getKey().startsWith(prefix)||entry.getKey().equals(status))
                .sorted(Map.Entry.comparingByKey()).toList();
    }
}
