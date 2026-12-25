package dev.recipeeditor.ui;

import dev.recipeeditor.integrations.AdditionalRecipeSchema;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeVisualization;
import dev.recipeeditor.integrations.gregtech.GregTechPresentation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.recipeeditor.companionclient.RecipeMergeService;
import dev.recipeeditor.companionclient.VanillaRuntimeDraft;
import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.EntropyRecipeSchema;
import dev.recipeeditor.integrations.ModdedRecipeSchema;
import dev.recipeeditor.integrations.StorageCellDisassemblySchema;
import dev.recipeeditor.integrations.api.IntegrationContext;
import dev.recipeeditor.integrations.gregtech.GregTechIntegration;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeExporter;
import dev.recipeeditor.integrations.gregtech.GregTechRecipeMapper;
import dev.recipeeditor.integrations.gregtech.GregTechRuntimeDraft;
import dev.recipeeditor.integrations.gregtech.GregTech8Profile;
import dev.recipeeditor.recipeengine.*;
import dev.recipeeditor.recipeengine.editor.*;
import dev.recipeeditor.registry.TagIndex;

import java.nio.file.Path;
import java.util.*;

/**
 * Builds immutable display and authoring projections on the editor worker.
 */
final class RuntimeRecipeCatalog {
  private final dev.recipeeditor.integrations.MachineRecipeAdapter machineSchemas = new dev.recipeeditor.integrations.MachineRecipeAdapter();
  private final dev.recipeeditor.integrations.api.ModdedRecipeAdapterRegistry modded = new dev.recipeeditor.integrations.ProjectRecipeAdapters().registry();
  private final GregTechRecipeVisualization gregTech = new GregTechRecipeVisualization();
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RuntimeRecipeCatalog.class);
  private java.lang.ref.WeakReference<RuntimeData.Snapshot> observedRoles = new java.lang.ref.WeakReference<>(null);
  private RecipeViewerRoles cachedRoles = RecipeViewerRoles.EMPTY;

  record Catalog(RecipeIndex visible, RecipeIndex authorable, Map<ResourceLocation, RecipeMergeService.Entry> evidence,
                 Set<ResourceLocation> incompatible, Set<ResourceLocation> externalRuntimeIds,
                 String minecraftVersion, String snapshotId, String gtVersion, Map<String, DynamicRecipeSchemas.Example> dynamicSchemas,
                 RecipeViewerRoles viewerRoles, Map<String, String> modNames) {
  }

  Catalog prepare(final RecipeMergeService.Result merge, final RuntimeData.Snapshot snapshot, final TagIndex tags,
                  final RecipeValidator validator, final IntegrationContext integration) {
    return prepare(merge, snapshot, tags, validator, integration, new RecipeChangeSet(), null, new dev.recipeeditor.exporters.ExportWorkspace());
  }

  Catalog prepare(final RecipeMergeService.Result merge, final RuntimeData.Snapshot snapshot, final TagIndex tags,
                  final RecipeValidator validator, final IntegrationContext integration, final RecipeChangeSet saved,
                  final RecipeIndex previousBases, final dev.recipeeditor.exporters.ExportWorkspace exports) {
    try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor(Thread.ofVirtual().name("recipe-viewer-roles").factory())) {
      final var roles = executor.submit(() -> viewerRoles(snapshot));
      try {
        return prepare(merge, snapshot, tags, validator, integration, saved, previousBases, exports, roles);
      } finally {
        roles.cancel(true);
      }
    }
  }

  private synchronized RecipeViewerRoles viewerRoles(final RuntimeData.Snapshot snapshot) {
    final var old = observedRoles.get();
    if (old != null && old.snapshotId().equals(snapshot.snapshotId()) && old.recipes().equals(snapshot.recipes())
        && old.tags().equals(snapshot.tags())) return cachedRoles;
    final long started = System.nanoTime();
    cachedRoles = RecipeViewerRoles.from(snapshot);
    observedRoles = new java.lang.ref.WeakReference<>(snapshot);
    logger.info("Runtime viewer role inference: worker={} recipes={} elapsedMs={}", Thread.currentThread().getName(),
        snapshot.recipes().size(), millis(System.nanoTime() - started));
    return cachedRoles;
  }

  private Catalog prepare(final RecipeMergeService.Result merge, final RuntimeData.Snapshot snapshot, final TagIndex tags,
                  final RecipeValidator validator, final IntegrationContext integration, final RecipeChangeSet saved,
                  final RecipeIndex previousBases, final dev.recipeeditor.exporters.ExportWorkspace exports,
                  final java.util.concurrent.Future<RecipeViewerRoles> rolesTask) {
    final long started = System.nanoTime();
    long projectionNanos = 0, sourceNanos = 0, conditionNanos = 0;
    final var evidence = new LinkedHashMap<ResourceLocation, RecipeMergeService.Entry>();
    final var visible = new ArrayList<RecipeDefinition>();
    final var bases = new ArrayList<RecipeDefinition>();
    final var incompatible = new HashSet<>(merge.changedOrMissing());
    final var ownedCreates = new HashSet<ResourceLocation>();
    final var instance = Path.of(snapshot.environment().sourceInstance());
    final var presentation = new HashMap<String, GregTechPresentation>();
    final String gtVersion = snapshot.mods().stream().filter(mod -> mod.id().equals("gtceu"))
        .map(RuntimeData.Mod::version).findFirst().orElse("UNKNOWN");
    final boolean gtEditing = new GregTechIntegration().capabilities(integration).enabled("Visual Editing");
    final boolean sameGt = gtVersion.equals(integration.mods().get("gtceu"));
    final boolean forgeCodec = sameGt && "1.20.1".equals(snapshot.environment().minecraftVersion())
        && "FORGE".equals(snapshot.environment().loader()) && "1.20.1".equals(integration.minecraftVersion())
        && integration.loader() == dev.recipeeditor.core.importing.ModLoaderType.FORGE;
    final boolean neoCodec = sameGt && GregTech8Profile.platform(integration)
        && "1.21.1".equals(snapshot.environment().minecraftVersion()) && "NEOFORGE".equals(snapshot.environment().loader());
    final var genericPresentation = new GregTechPresentation(Map.of(), gtVersion);
    final var machineItems = new HashSet<String>();
    snapshot.registries().stream().filter(row -> row.kind() == RuntimeData.Kind.ITEM
        && row.runtimeClass().equals("com.gregtechceu.gtceu.api.item.MetaMachineItem"))
        .forEach(row -> machineItems.add(row.id()));
    snapshot.registries().stream().filter(row -> row.kind() == RuntimeData.Kind.RECIPE_TYPE
        && ("GTCEU".equals(row.metadata().get("gt.registry"))
        || row.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipeType"))).forEach(row -> {
          final var metadata = new HashMap<>(row.metadata());
          if (machineItems.contains(row.id())) metadata.putIfAbsent("gt.presentation.icon", row.id());
          presentation.put(row.id(), new GregTechPresentation(metadata, gtVersion));
        });
    for (final var entry : merge.entries()) {
      dev.recipeeditor.core.io.SafeFiles.checkCancelled();
      if (entry.runtime() == null) {
        if (snapshot.gregTechOnly()) {
          visible.addAll(entry.staticDefinitions());
          bases.addAll(entry.staticDefinitions());
        }
        continue;
      }
      final var observed = entry.runtime();
      if (!RecipeTypeDefinition.isRecipe(observed.type()) || !RecipeTypeDefinition.isRecipe(observed.serializer())) continue;
      evidence.put(entry.id(), entry);
      long stage = System.nanoTime();
      final var state = observed.propertiesWithoutViewer();
      final String moddedPayload = verifiedModdedPayload(observed, integration);
      final var ae2Projection = ModdedRecipeSchema.neoForgeProjection(observed.serializer());
      final var specialized = verified(entry.id(), observed, instance, validator, gtEditing, forgeCodec, neoCodec,
          ae2Projection.isPresent() ? moddedPayload : "");
      final var projected = specialized.or(() -> dynamicProjection(entry, observed, state, instance, validator, neoCodec));
      final String raw = projected.map(RecipeDefinition::rawJson).orElseGet(() ->
          moddedPayload.isEmpty() ? nativeBuilderPayload(observed) : moddedPayload);
      projectionNanos += System.nanoTime() - stage;
      stage = System.nanoTime();
      final var change = saved.changes().get(entry.id());
      if (change != null && change.type() == RecipeChangeType.CREATE && entry.staticDefinitions().isEmpty()
          && !raw.isEmpty() && !state.has("runtimeVariants")
          && exports.verifiesInstalledRevision(instance, entry.id().toString(), "CREATE", raw)) {
        ownedCreates.add(entry.id());
        incompatible.remove(entry.id());
        visible.add(projected.orElseGet(() -> inspect(entry, state)));
        continue;
      }
      final var prior = knownOverride(entry, raw,
          saved, previousBases, exports, instance, validator, forgeCodec && projected.isPresent()
              && observed.adapter().equals("gtceu-runtime-codec"));
      if (!prior.isEmpty()) incompatible.remove(entry.id());
      if (!moddedPayload.isEmpty() && prior.isEmpty() && entry.staticDefinitions().size() == 1
          && !sameModdedPayload(entry.staticDefinitions().getFirst().rawJson(), moddedPayload, observed.serializer()))
        incompatible.add(entry.id());
      final var metadata = presentation.getOrDefault(observed.type(), genericPresentation);
      final boolean singleStatic = entry.staticDefinitions().size() == 1 && !incompatible.contains(entry.id())
          && !state.has("runtimeVariants") && (specialized.isEmpty() && projected.isPresent()
            ? RecipeSourceComparison.difference(entry.staticDefinitions().getFirst().rawJson(), state.get("codecPayload")).isEmpty()
            : compatibleStatic(entry, observed, state));
      sourceNanos += System.nanoTime() - stage;
      if (projected.isPresent()) {
        var verified = projected.get();
        if (singleStatic && prior.isEmpty()) {
          final var original = entry.staticDefinitions().getFirst();
          final long conditionsStarted = System.nanoTime();
          // Keep the unexpanded Create step and explicit zero infusion requirements.
          final String retained = specialized.isEmpty()
              && (CreateRecipeView.SEQUENCE.equals(observed.serializer()) || "apothic_enchanting:infusion".equals(observed.serializer()))
              ? original.rawJson() : RecipeLoadConditions.preserve(original.rawJson(), verified.rawJson());
          conditionNanos += System.nanoTime() - conditionsStarted;
          if (!retained.equals(verified.rawJson())) {
            verified = new RecipeDefinition(verified.id(), verified.type(), verified.inputs(), verified.outputs(),
                verified.layout(), verified.properties(), verified.source(), retained, verified.status(), verified.diagnostics());
          }
        }
        final var definition = verified;
        final var visual = gregTech.project(entry.id(), observed, state, verified.source(), metadata);
        if (singleStatic && prior.isEmpty() && AdditionalRecipeSchema.find(observed.serializer()).isPresent())
          visible.add(entry.staticDefinitions().getFirst());
        else visible.add(visual.map(view -> new RecipeDefinition(definition.id(), definition.type(), definition.inputs(), view.outputs(),
            view.layout(), view.properties(), definition.source(), definition.rawJson(), definition.status(), view.diagnostics())).orElse(definition));
        if (!prior.isEmpty()) {
          bases.addAll(prior);
        } else if (entry.staticDefinitions().isEmpty()) bases.add(projected.get());
        else if (singleStatic) bases.add(entry.staticDefinitions().getFirst());
        else incompatible.add(entry.id());
      } else if (!prior.isEmpty()) {
        bases.addAll(prior);
        visible.add(inspect(entry, state));
      } else if (gregTech.supports(observed)) {
        final var semantic = gregTech.project(entry.id(), observed, state, entry.provenance().activeDefinition().orElseThrow(),
            metadata);
        visible.add(semantic.orElseGet(() -> singleStatic && entry.staticDefinitions().getFirst().layout().machine().isPresent()
            ? entry.staticDefinitions().getFirst() : inspect(entry, state)));
      } else if (singleStatic && entry.staticDefinitions().getFirst().type().displayId().equals(observed.serializer())) {
        final var original = entry.staticDefinitions().getFirst();
        if (dev.recipeeditor.integrations.ModdedRecipeSchema.editable(original, integration).isPresent()
            && (!moddedPayload.isEmpty()
            || com.google.gson.JsonParser.parseString(original.rawJson()).equals(state.get("datapackLayoutCandidate"))))
          bases.add(original);
        visible.add(observedOutput(original, state));
      } else {
        visible.add(inspect(entry, state));
      }
    }
    final var basedIds = bases.stream().map(RecipeDefinition::id).collect(java.util.stream.Collectors.toSet());
    for (final var change : saved.changes().values()) {
      if (change.type() != RecipeChangeType.DELETE || evidence.containsKey(change.id())
          || basedIds.contains(change.id())
          || snapshot.gregTechOnly() && change.originals().stream().noneMatch(r -> r.source().discoveryMethod().endsWith(" | gtceu:machine"))
          || !exports.verifiesInstalledRevision(instance, change.id().toString(), "DELETE", "")) continue;
      savedRuntimeBase(change, instance, validator).ifPresent(base -> {
        bases.add(base);
        incompatible.remove(change.id());
      });
    }
    final var externalIds = new HashSet<>(evidence.keySet());
    externalIds.removeAll(ownedCreates);
    logger.info("Prepared runtime recipe catalog: Minecraft {}, loader {}, GTCEu {}, observed={}, authoring definitions={}, incompatible={}, machine types={}",
        snapshot.environment().minecraftVersion(), snapshot.environment().loader(), gtVersion, evidence.size(), bases.size(),
        incompatible.size(), presentation.size());
    final long indexing = System.nanoTime();
    final var visibleIndex = new RecipeIndex(visible, tags);
    final var baseIndex = new RecipeIndex(bases, tags);
    final long examples = System.nanoTime();
    final var schemas = new DynamicRecipeSchemas().discover(visibleIndex, snapshot);
    final long roles = System.nanoTime();
    final RecipeViewerRoles viewerRoles;
    try {
      viewerRoles = rolesTask.get();
    } catch (InterruptedException cancelled) {
      Thread.currentThread().interrupt();
      throw new java.util.concurrent.CancellationException("Runtime catalog cancelled");
    } catch (java.util.concurrent.ExecutionException failed) {
      throw new java.util.concurrent.CompletionException(failed.getCause());
    }
    final long done = System.nanoTime();
    logger.info("Runtime recipe phases: worker={} recipes={} projectionsMs={} sourceChecksMs={} loadConditionsMs={} visualAndOtherMs={} indexesMs={} examplesMs={} viewerRoleWaitMs={}",
        Thread.currentThread().getName(), evidence.size(), millis(projectionNanos), millis(sourceNanos), millis(conditionNanos),
        millis(indexing - started - projectionNanos - sourceNanos - conditionNanos), millis(examples - indexing),
        millis(roles - examples), millis(done - roles));
    return new Catalog(visibleIndex, baseIndex, Collections.unmodifiableMap(evidence),
        Set.copyOf(incompatible), Set.copyOf(externalIds), snapshot.environment().minecraftVersion(), snapshot.snapshotId(), gtVersion,
        schemas, viewerRoles, snapshot.mods().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
            RuntimeData.Mod::id, RuntimeData.Mod::name, (first, other) -> first)));
  }

  private static long millis(final long nanos) {
    return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(nanos);
  }

  private String verifiedModdedPayload(final RuntimeData.Recipe observed, final IntegrationContext integration) {
    final var additional = AdditionalRecipeSchema.find(observed.serializer());
    final String ae2Class = switch (observed.serializer()) {
      case ModdedRecipeSchema.CHARGER -> "appeng.recipes.handlers.ChargerRecipe";
      case ModdedRecipeSchema.CRAFTING_UNIT_TRANSFORM -> "appeng.recipes.game.CraftingUnitTransformRecipe";
      case ModdedRecipeSchema.INSCRIBER -> "appeng.recipes.handlers.InscriberRecipe";
      case EntropyRecipeSchema.TYPE -> "appeng.recipes.entropy.EntropyRecipe";
      case StorageCellDisassemblySchema.TYPE -> "appeng.recipes.game.StorageCellDisassemblyRecipe";
      default -> additional.map(AdditionalRecipeSchema::runtimeClass).orElse("");
    };
    final boolean neoAe2 = observed.adapter().equals("neoforge-1.21.1-codec")
        && !ae2Class.isEmpty() && observed.runtimeClass().equals(ae2Class)
        && observed.diagnostics().isEmpty() && !observed.hasProperty("runtimeVariants");
    if ((!observed.adapter().equals("verified-modded-forge-1.20.1") && !neoAe2)
        || !observed.type().equals(additional.map(AdditionalRecipeSchema::runtimeType).orElse(observed.serializer()))) return "";
    final var payload = observed.property("codecPayload");
    if (payload == null || !payload.isJsonObject()) return "";
    final String raw = payload.toString();
    return ModdedRecipeSchema.find(observed.serializer(), raw, integration)
        .map(schema -> raw).orElse("");
  }

  private boolean sameModdedPayload(final String original, final String observed, final String type) {
    if (ModdedRecipeSchema.neoForgeProjection(type).isEmpty())
      return new RecipeDiffService().compare(original, observed).isEmpty();
    try {
      final var left = com.google.gson.JsonParser.parseString(original);
      final var right = com.google.gson.JsonParser.parseString(observed);
      if (!(left instanceof JsonObject originalRecipe) || !(right instanceof JsonObject observedRecipe)) return false;
      for (final var recipe : List.of(originalRecipe, observedRecipe)) {
        if (AdditionalRecipeSchema.find(type).isPresent()) {
          recipe.remove("neoforge:conditions");
          if (new com.google.gson.JsonPrimitive("misc").equals(recipe.get("category"))) recipe.remove("category");
        }
        if (recipe.get("result") instanceof JsonObject stack) removeDefaultCount(stack);
        if (recipe.get("output") instanceof JsonObject output && output.get("drops") instanceof com.google.gson.JsonArray drops)
          drops.forEach(drop -> { if (drop instanceof JsonObject stack) removeDefaultCount(stack); });
        if (type.equals(StorageCellDisassemblySchema.TYPE)
            && recipe.get(StorageCellDisassemblySchema.OUTPUTS) instanceof com.google.gson.JsonArray outputs)
          outputs.forEach(item -> { if (item instanceof JsonObject stack) removeDefaultCount(stack); });
      }
      return left.equals(right);
    } catch (com.google.gson.JsonParseException invalid) {
      return false;
    }
  }

  private void removeDefaultCount(final JsonObject stack) {
    if (new com.google.gson.JsonPrimitive(1).equals(stack.get("count"))) stack.remove("count");
  }

  private String nativeBuilderPayload(final RuntimeData.Recipe observed) {
    final String vanilla = switch (observed.serializer()) {
      case "kubejs:shaped" -> "minecraft:crafting_shaped";
      case "kubejs:shapeless" -> "minecraft:crafting_shapeless";
      default -> "";
    };
    final var payload = observed.property("codecPayload");
    if (vanilla.isEmpty() || payload == null || !payload.isJsonObject()) return "";
    final var copy = payload.getAsJsonObject().deepCopy();
    if (!new com.google.gson.JsonPrimitive(observed.serializer()).equals(copy.get("type"))) return "";
    copy.addProperty("type", vanilla);
    return copy.toString();
  }

  private List<RecipeDefinition> knownOverride(final RecipeMergeService.Entry entry, final String observed,
                                               final RecipeChangeSet saved, final RecipeIndex previous,
                                               final dev.recipeeditor.exporters.ExportWorkspace exports, final Path instance,
                                               final RecipeValidator validator, final boolean verifiedGregTech) {
    final var change = saved.changes().get(entry.id());
    if (change == null || change.type() != RecipeChangeType.UPDATE || previous == null || observed.isEmpty()
        || entry.runtime().hasProperty("runtimeVariants")) return List.of();
    final var prior = entry.staticDefinitions().isEmpty() ? previous.findById(entry.id()) : entry.staticDefinitions();
    if (entry.staticDefinitions().isEmpty() && change.originals().stream().anyMatch(ref -> new RuntimeRecipeBase().matches(ref.source()))) {
      final boolean installed = exports.verifiesInstalledRevision(instance, entry.id().toString(), "UPDATE", observed);
      final boolean knownRuntime = installed || verifiedGregTech && exports.verifiesGregTech753Observation(instance, entry.id().toString(), observed);
      final var recovered = knownRuntime ? savedRuntimeBase(change, instance, validator).stream().toList() : List.<RecipeDefinition>of();
      if (!recovered.isEmpty())
        logger.debug("Runtime recipe baseline resolved from verified export: id={}, change={}, support={}, originalFingerprint={}, revision={}",
            entry.id(), change.type(), recovered.getFirst().status(), change.originals().getFirst().contentHash(),
            dev.recipeeditor.exporters.ExportManifest.revision(change));
      return recovered;
    }
    if (prior.isEmpty() || !new HashSet<>(change.originals()).equals(prior.stream().map(OriginalRecipeReference::from)
        .collect(java.util.stream.Collectors.toSet()))) return List.of();
    final boolean same = new RecipeDiffService().compare(change.replacement().getFirst().rawJson(), observed).isEmpty();
    return same || exports.recognizesExportedUpdate(entry.id().toString(), observed) ? prior : List.of();
  }

  private Optional<RecipeDefinition> savedRuntimeBase(final dev.recipeeditor.recipeengine.editor.RecipeChange change,
                                                       final Path instance, final RecipeValidator validator) {
    if (change.originals().size() != 1) return Optional.empty();
    final var reference = change.originals().getFirst();
    final String raw = change.metadata().get("mre.runtime.originalSerializerJson");
    if (raw == null || !new RuntimeRecipeBase().matches(reference.source())
        || !reference.source().archivePath().equals(instance.toAbsolutePath().normalize())) return Optional.empty();
    try {
      final var verified = validator.validate(change.id(), raw, reference.source());
      return verified.valid() && reference.equals(OriginalRecipeReference.from(verified.recipe()))
          ? Optional.of(verified.recipe()) : Optional.empty();
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private boolean compatibleStatic(final RecipeMergeService.Entry entry, final RuntimeData.Recipe observed, final JsonObject state) {
    if (!observed.adapter().equals("gtceu-runtime-codec")
        && !observed.runtimeClass().equals("com.gregtechceu.gtceu.api.recipe.GTRecipe")) return true;
    return codecMatchesStatic(entry, state);
  }

  private boolean codecMatchesStatic(final RecipeMergeService.Entry entry, final JsonObject state) {
    try {
      final var codec = state.get("codecPayload");
      if (codec == null) return false;
      final var original = entry.staticDefinitions().getFirst().rawJson();
      return codec.equals(com.google.gson.JsonParser.parseString(original))
          || RecipeLoadConditions.present(original) && RecipeLoadConditions.matchesObservation(original, codec.toString());
    } catch (com.google.gson.JsonParseException invalid) {
      return false;
    }
  }

  private Optional<RecipeDefinition> dynamicProjection(final RecipeMergeService.Entry entry,
      final RuntimeData.Recipe observed, final JsonObject state, final Path instance, final RecipeValidator validator,
      final boolean neoCodec) {
    final boolean strictCrafting = neoCodec && observed.serializer().equals("gtceu:crafting_shaped_strict")
        && observed.type().equals("minecraft:crafting");
    if (!observed.adapter().equals("neoforge-1.21.1-codec")
        || observed.type().equals("UNKNOWN") || observed.serializer().equals("UNKNOWN")
        || !strictCrafting && (observed.serializer().startsWith("gtceu:") || observed.type().startsWith("gtceu:"))
        || ModdedRecipeSchema.declared(observed.serializer())
        || !observed.diagnostics().isEmpty() || state.has("runtimeVariants")) return Optional.empty();
    final var payload = state.get("codecPayload");
    if (!(payload instanceof JsonObject json)
        || !new com.google.gson.JsonPrimitive(observed.serializer()).equals(json.get("type"))) return Optional.empty();
    if (strictCrafting && (!(json.get("pattern") instanceof com.google.gson.JsonArray)
        || !(json.get("key") instanceof JsonObject) || !(json.get("result") instanceof JsonObject))) return Optional.empty();
    final var source = new RuntimeRecipeBase().source(instance,
        dev.recipeeditor.recipeengine.editor.DynamicRecipeSource.ADAPTER, observed.type(), observed.serializer());
    try {
      final var result = validator.validate(entry.id(), json.toString(), source);
      return result.valid() ? Optional.of(observedOutput(result.recipe(), state)) : Optional.empty();
    } catch (IllegalArgumentException invalid) {
      return Optional.empty();
    }
  }

  private Optional<RecipeDefinition> verified(final ResourceLocation id, final RuntimeData.Recipe observed,
                                               final Path instance, final RecipeValidator validator, final boolean gtEditing,
                                               final boolean forgeCodec, final boolean neoCodec, final String ae2Payload) {
    try {
      final String raw;
      if (!ae2Payload.isEmpty()) {
        raw = ae2Payload;
      } else if (new VanillaRuntimeDraft().supports(observed)) {
        raw = new VanillaRuntimeDraft().copy(observed);
      } else if (observed.adapter().equals("gtceu-7.1.4")
          && observed.serializer().equals("gtceu:machine")
          && gtEditing) {
        raw = new GregTechRuntimeDraft().copy(observed);
        final var model = new GregTechRecipeMapper().map(id, raw, false);
        if (!new GregTechRecipeExporter().unsupported(model).isEmpty()) return Optional.empty();
      } else if (forgeCodec && observed.adapter().equals("gtceu-runtime-codec")
          && observed.serializer().equals("gtceu:machine")) {
        raw = new GregTechRuntimeDraft().copyObserved(observed, gtEditing);
      } else if (neoCodec && new GregTech8Profile().observes(observed)) {
        raw = new GregTech8Profile().copyObserved(observed);
      } else return Optional.empty();
      final String adapter = ae2Payload.isEmpty() || !observed.adapter().equals("neoforge-1.21.1-codec")
          ? observed.adapter() : ModdedRecipeSchema.neoForgeProjection(observed.serializer()).orElseThrow();
      final var source = new RuntimeRecipeBase().source(instance, adapter, observed.type(), observed.serializer());
      final var valid = validator.validate(id, raw, source);
      return valid.valid() && valid.recipe().status() != RecipeParseStatus.UNSUPPORTED ? Optional.of(valid.recipe()) : Optional.empty();
    } catch (RuntimeException invalid) {
      return Optional.empty();
    }
  }

  private RecipeDefinition inspect(final RecipeMergeService.Entry entry, final JsonObject state) {
    final var observed = entry.runtime();
    final var source = entry.provenance().activeDefinition().orElseThrow();
    final var layoutPayload = observed.adapter().equals("verified-modded-forge-1.20.1")
        ? state.get("codecPayload") : state.get("datapackLayoutCandidate");
    if (!observed.serializer().startsWith("gtceu:") && layoutPayload != null) {
      final var serializer = new RecipeTypeDefinition(observed.serializer());
      final var context = new RecipeParseContext(entry.id(), serializer, source, layoutPayload.toString());
      if (serializer.location().filter(modded::supports).isPresent()) {
        try {
          final var recipe = modded.parse(context).recipe();
          if (recipe.layout().machine().isPresent()) return observedOutput(recipe, state);
          final var adapter = modded.find(serializer.location().orElseThrow()).orElseThrow();
          if (adapter.capabilities(recipe).supports(dev.recipeeditor.integrations.api.RecipeTypeCapabilities.Feature.CAN_VIEW))
            return observedOutput(new RecipeDefinition(recipe.id(), recipe.type(), recipe.inputs(), recipe.outputs(),
                new RecipeLayout(recipe.layout().pattern(), recipe.layout().slots(), Optional.of(adapter.layout(recipe))),
                recipe.properties(), recipe.source(), recipe.rawJson(), recipe.status(), recipe.diagnostics()), state);
        } catch (RuntimeException invalid) { /* Retain original observation and diagnostics. */ }
      }
      final var explicit = machineSchemas.explicitLayout(context);
      if (explicit.isPresent()) return observedOutput(explicit.get(), state);
    }
    final var inputs = new ArrayList<IngredientDefinition>();
    final var outputs = new ArrayList<RecipeOutput>();
    final var properties = new ArrayList<RecipeProperty>();
    final boolean special = observed.serializer().startsWith("minecraft:crafting_special_") || observed.serializer().equals("minecraft:crafting_decorated_pot");
    final String type = observed.adapter().equals("vanilla-1.20.1") || special ? observed.serializer() : observed.type();
    if (special) {
      outputs.add(new RecipeOutput.Dynamic("Result is generated from the selected ingredients in Minecraft"));
      properties.add(new RecipeProperty("Recipe behavior", "Special crafting; ingredients and result depend on the crafting context"));
    }
    try {
      if (state.has("ingredients") && state.get("ingredients").isJsonArray())
        state.getAsJsonArray("ingredients").forEach(value -> {
          if (!value.isJsonArray() || !value.getAsJsonArray().isEmpty()) inputs.add(ingredient(value));
        });
      if (state.has("dynamicResult") && state.get("dynamicResult").getAsBoolean())
        outputs.add(new RecipeOutput.Dynamic("Output depends on input stacks"));
      if (state.has("result") && state.get("result").isJsonObject()) {
        final var item = state.getAsJsonObject("result");
        final var id = item.has("id") ? item.get("id") : item.get("item");
        final var count = item.has("count") ? item.get("count").getAsInt() : 1;
        if (id != null && count > 0 && !id.getAsString().equals("minecraft:air"))
          outputs.add(new RecipeOutput.Fixed(ResourceLocation.parse(id.getAsString()), count, false, item.toString()));
      }
      for (final String key : List.of("cookingTime", "experience", "group"))
        if (state.has(key)) properties.add(new RecipeProperty(key, state.get(key).toString()));
    } catch (RuntimeException malformed) {
      properties.add(new RecipeProperty("Runtime projection", "Some properties could not be interpreted; see the normalized payload."));
    }
    return observedOutput(new RecipeDefinition(entry.id(), new RecipeTypeDefinition(type), inputs, outputs, new RecipeLayout(), properties, source,
        state.toString(), RecipeParseStatus.PARTIALLY_PARSED, List.of()), state);
  }

  private RecipeDefinition observedOutput(final RecipeDefinition base, final JsonObject properties) {
    if (!properties.has("observedOutputStack")) return base;
    try {
      final var descriptor = dev.recipeeditor.companionprotocol.ProtocolCodec.GSON.fromJson(properties.get("observedOutputStack"),
          dev.recipeeditor.companionprotocol.ItemStackDescriptor.class);
      final var raw = new JsonObject();
      final boolean modern = descriptor.format() == dev.recipeeditor.companionprotocol.ItemStackDescriptor.PayloadFormat.DATA_COMPONENTS;
      raw.addProperty(modern ? "id" : "item", descriptor.resourceId());
      raw.addProperty("count", descriptor.amount());
      if (descriptor.format() == dev.recipeeditor.companionprotocol.ItemStackDescriptor.PayloadFormat.SNBT)
        raw.addProperty("nbt", descriptor.payload());
      if (modern)
        raw.add("components", com.google.gson.JsonParser.parseString(descriptor.payload()));
      final var output = new RecipeOutput.Fixed(ResourceLocation.parse(descriptor.resourceId()), descriptor.amount(), false, raw.toString());
      final var old = base.layout();
      final var machine = old.machine().map(layout -> {
        final var groups = new ArrayList<>(layout.groups().stream().filter(group -> group.direction() != RecipeMachineLayout.Direction.OUTPUT).toList());
        groups.add(new RecipeMachineLayout.Group("Observed output", RecipeMachineLayout.Direction.OUTPUT,
            List.of(new RecipeMachineLayout.Slot(RecipeMachineLayout.SlotKind.ITEM, "Result", raw.toString()))));
        return new RecipeMachineLayout(layout.style(), groups, layout.properties(), layout.brew());
      });
      return new RecipeDefinition(base.id(), base.type(), base.inputs(), List.of(output), new RecipeLayout(old.pattern(), old.slots(), machine),
          base.properties(), base.source(), base.rawJson(), base.status(), base.diagnostics());
    } catch (RuntimeException invalid) {
      return base;
    }
  }

  private IngredientDefinition ingredient(final JsonElement value) {
    if (value.isJsonArray())
      return new IngredientDefinition.Alternatives(value.getAsJsonArray().asList().stream().map(this::ingredient).toList());
    if (value.isJsonObject()) {
      final var object = value.getAsJsonObject();
      if (object.has("ingredient") && object.has("count") && object.get("count").getAsLong() > 0)
        return new IngredientDefinition.Sized(ingredient(object.get("ingredient")), object.get("count").getAsLong(), value.toString());
      if (object.has("value") && object.has("amount") && object.get("amount").getAsLong() > 0) {
        final var fluid = object.get("value");
        if (fluid.isJsonObject()) {
          final var ref = fluid.getAsJsonObject();
          if (ref.has("fluid") || ref.has("tag"))
            return new IngredientDefinition.Fluid(ResourceLocation.parse(ref.get(ref.has("fluid") ? "fluid" : "tag").getAsString()),
                ref.has("tag"), object.get("amount").getAsLong(), value.toString());
        }
      }
      if (object.has("item"))
        return new IngredientDefinition.Item(ResourceLocation.parse(object.get("item").getAsString()));
      if (object.has("tag"))
        return new IngredientDefinition.Tag(ResourceLocation.parse(object.get("tag").getAsString()));
    }
    return new IngredientDefinition.Unknown(value.toString());
  }
}
