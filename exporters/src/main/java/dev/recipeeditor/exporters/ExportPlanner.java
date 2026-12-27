package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.io.SafeFiles;
import dev.recipeeditor.recipeengine.editor.OriginalRecipeReference;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import dev.recipeeditor.recipeengine.editor.RecipeChangeType;
import dev.recipeeditor.recipeengine.editor.RecipeMigrationLink;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.time.Instant;
import java.util.*;

/**
 * Planning and generation are pure with respect to the filesystem: only bounded reads are performed.
 */
public final class ExportPlanner {
  private final List<RecipeExporter> exporters;
  private final ExportValidator validator;
  private final ExportFormatResolver formats;
  private final ExportTargetResolver targetResolver = new ExportTargetResolver();
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(ExportPlanner.class);

  public ExportPlanner(final List<RecipeExporter> exporters, final ExportValidator validator) {
    this.exporters = List.copyOf(exporters);
    this.validator = validator;
    this.formats = new ExportFormatResolver(exporters);
    if (exporters.stream().map(RecipeExporter::format).distinct().count() != exporters.size())
      throw new IllegalArgumentException("Duplicate exporter format");
  }

  public ExportPlan plan(final ExportRequest request) {
    final var context = request.context();
    logger.debug("Export request: globalFormat={}, profileDefault={}", request.globalFormat(), context.profile().preferredFormat());
    logger.debug("Export plan input: {} saved changes, {} selected, {} copies", context.savedChanges().changes().size(),
        request.selectedIds().size(), request.unchangedCopies().size());
    if (request.selectedIds().isEmpty() && request.unchangedCopies().isEmpty())
      return new ExportPlan(request, List.of(), Map.of(), Map.of(), Set.of(), List.of());
    final var diagnostics = new ArrayList<ExportDiagnostic>();
    final var planned = new ArrayList<PlannedRecipe>();
    final var files = new TreeMap<String, String>();
    final var changes = new TreeMap<ResourceLocation, RecipeChange>();
    for (final var id : request.selectedIds()) {
      final var change = context.savedChanges().changes().get(id);
      if (change == null)
        diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Selected ID has no saved change: " + id, context));
      else changes.put(id, change);
    }
    final var copies = new HashSet<ResourceLocation>();
    final var sourceArchives = validator.sourceArchives(context);
    for (final var copy : request.unchangedCopies()) {
      if (changes.containsKey(copy.id()) || context.savedChanges().changes().containsKey(copy.id()) || !context.originals().findById(copy.id()).contains(copy) || !copies.add(copy.id())) {
        diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Copy must be an explicit unchanged original with no saved change", context));
        continue;
      }
      try {
        validator.verifySource(OriginalRecipeReference.from(copy), context, sourceArchives);
      } catch (java.io.IOException failure) {
        diagnostics.add(error(ExportDiagnostic.Code.EXPORT_SOURCE_CONFLICT, failure.getMessage(), context));
      }
      changes.put(copy.id(), new RecipeChange(copy.id(), RecipeChangeType.CREATE, List.of(), List.of(copy), Instant.EPOCH, Map.of("mode", "unchanged-copy")));
    }
    if (!context.modpack().minecraftVersion().value().equals(context.profile().minecraftVersion()) || !context.modpack().loader().type().name().equals(context.profile().loader()))
      diagnostics.add(error(ExportDiagnostic.Code.EXPORT_VERSION_MISMATCH, "Profile version/loader does not match imported instance", context));
    if (changes.values().stream().anyMatch(change -> !RecipeMigrationLink.valid(change, changes))) {
      diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Select both changes in the machine replacement together", context));
      return new ExportPlan(request, planned, Map.of(), Map.of(), Set.of(), diagnostics);
    }
    Set<ResourceLocation> exported = null;
    for (final var change : changes.values()) {
      final String linked = change.metadata().get("mre.research.recipe");
      if (linked == null) continue;
      final var research = ResourceLocation.parse(linked);
      if (changes.containsKey(research)) continue;
      if (exported == null) exported = acknowledged(request);
      if (!exported.contains(research))
        diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Also select the linked research recipe " + research, context));
    }
    for (final var change : changes.values()) {
      SafeFiles.checkCancelled();
      if (!context.blockedIds().contains(change.id()))
        diagnostics.addAll(validator.check(change, context, copies.contains(change.id()), sourceArchives));
      final var resolution = formats.resolve(change, request);
      final var requested = resolution.requested();
      final var resolved = resolution.resolved();
      logger.debug("Export format resolved: recipe={}, requested={}, resolved={}, mechanism={}",
          change.id(), requested, resolved, resolution.mechanism());
      List<String> targets = List.of();
      if (resolved.isPresent()) {
        final var choice = resolved.orElseThrow();
        if (choice == ExportFormat.KUBEJS_JSON || resolution.mechanism().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name())) {
          var compatibility = KubeJsCompatibility.assess(context);
          if (compatibility.status() == KubeJsCompatibility.Status.COMPATIBILITY_NOT_VERIFIED)
            diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING,
                ExportDiagnostic.Code.KUBEJS_COMPATIBILITY_NOT_VERIFIED, compatibility.reason(),
                List.of(change.id()), choice, "Verify KubeJS data loading in game or choose Datapack JSON."));
        }
        try {
          targets = List.of(targetResolver.resolve(context.profile(), change, choice,
              resolution.mechanism().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name()), request.globalFormat() == ExportFormat.AUTO));
          logger.debug("Export target resolved: {} → {} ({})", change.id(), targets.getFirst(), resolution.mechanism());
        } catch (IllegalArgumentException invalid) {
          final var code = invalid instanceof ExportTargetResolver.InvalidTarget failure
              ? switch (failure.state()) {
            case INVALID_FILENAME, FORMAT_MISMATCH -> ExportDiagnostic.Code.INVALID_FILE_NAME;
            case RECIPE_ID_CONFLICT -> ExportDiagnostic.Code.RECIPE_ID_CONFLICT;
            default -> ExportDiagnostic.Code.INVALID_TARGET_FOLDER;
          }
              : ExportDiagnostic.Code.INVALID_TARGET_FOLDER;
          diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.ERROR, code, invalid.getMessage(),
              List.of(change.id()), choice, "Correct the target folder or filename"));
        }
      } else {
        diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.ERROR, resolutionError(resolution),
            resolution.capability().reason(), List.of(change.id()), requested,
            resolution.alternatives().isEmpty() ? "Review the recipe properties, original definition and installed dependencies"
                : "Select one of the supported formats: " + resolution.alternatives()));
      }
      planned.add(new PlannedRecipe(change, requested, resolved, resolution.capability(), resolution.alternatives(),
          new ExportSourceMapping().resolve(change, context.originals(), context.projectFile(), context.blockedIds().contains(change.id())),
          resolution.mechanism(), targets));
      if (requested == ExportFormat.AUTO && resolved.isPresent() && resolution.alternatives().size() > 1)
        diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.INFO, ExportDiagnostic.Code.EXPORT_AMBIGUOUS_CHOICE,
            "AUTO selected " + resolution.mechanism(), List.of(change.id()), resolved.orElseThrow(),
            "Choose another supported format in Export Plan if needed"));
    }
    if (request.scriptMode() == ScriptWriteMode.PROFILE_DEFAULT && request.effectiveScriptMode() == ScriptWriteMode.REPLACE_FILE)
      retainSharedScripts(request, planned, diagnostics, sourceArchives);
    if (planned.size() > 10000 || planned.stream().flatMap(row -> row.change().replacement().stream()).mapToLong(r -> r.rawJson().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum() > 16L * 1024 * 1024) {
      diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Export input batch exceeds 10000 recipes / 16 MiB JSON; use a smaller profile selection", context));
      return new ExportPlan(request, planned, Map.of(), Map.of(), Set.of(), diagnostics);
    }
    if (planned.stream().filter(row -> row.change().metadata().containsKey(RecipeMigrationLink.PEER))
        .anyMatch(row -> !row.capability().supported()
            || !row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_JAVASCRIPT.name()))) {
      diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE,
          "Both changes in a machine replacement require the verified KubeJS JavaScript exporter", context));
      return new ExportPlan(request, planned, Map.of(), Map.of(), Set.of(), diagnostics);
    }
    final var artifacts = new ExportArtifacts(exporters);
    artifacts.generate(planned, context, files, diagnostics);
    final long bytes = files.values().stream().mapToLong(value -> value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum();
    if (files.size() > 10000 || bytes > 48L * 1024 * 1024 || files.values().stream().anyMatch(value -> value.length() > 16 * 1024 * 1024))
      diagnostics.add(error(ExportDiagnostic.Code.EXPORT_INVALID_RECIPE, "Generated file/count/byte limit exceeded", context));
    final var expected = new HashMap<String, String>();
    final var obsolete = new TreeSet<String>();
    try {
      final var target = ExportPaths.root(context.profile().targetDirectory());
      logger.debug("Export target directory resolved: {}", target);
      final var game = context.modpack().gameDirectory().toRealPath();
      final var imported = context.modpack().selectedDirectory().toRealPath();
      try {
        diagnostics.addAll(new RecipeLoadOrder().check(context, game, target, planned));
      } catch (java.io.IOException unreadable) {
        logger.debug("Could not inspect competing JSON recipe definitions", unreadable);
        diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.RECIPE_LOAD_ORDER,
            "Some installed packs could not be checked for competing recipe definitions.", List.of(),
            context.profile().preferredFormat(), "Review the world's enabled packs before installing the export"));
      }
      for (final var row : planned) {
        if (row.targetFiles().isEmpty()) continue;
        final String relative = row.targetFiles().getFirst();
        final var destination = target.resolve(relative);
        final boolean direct = destination.startsWith(imported) || destination.startsWith(game);
        if (row.format() == ExportFormat.DATAPACK && direct && !worldDatapack(game, destination))
          diagnostics.add(error(ExportDiagnostic.Code.INVALID_TARGET_FOLDER,
              "For direct datapack installation choose an existing world’s saves/<world>/datapacks location, or use a staging directory.", context));
        if (relative.endsWith(".js") && !(direct ? destination.startsWith(game.resolve("kubejs/server_scripts")) :
            relative.startsWith("kubejs/server_scripts/")))
          diagnostics.add(error(ExportDiagnostic.Code.INVALID_TARGET_FOLDER, "Choose a folder inside kubejs/server_scripts.", context));
        if (direct && row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name())
            && !destination.startsWith(game.resolve("kubejs/data")))
          diagnostics.add(error(ExportDiagnostic.Code.INVALID_TARGET_FOLDER, "Choose the Minecraft game directory for direct KubeJS data export.", context));
      }
      final var previous = context.previousManifest(target);
      final var owned = previous.map(ExportManifest::fileHashes).orElse(Map.of());
      owned.keySet().forEach(path -> ExportPaths.managed(context.profile().id(), path));
      final var inspectedScripts = updateScripts(request, planned, files, diagnostics, target, previous.orElse(null));
      artifacts.preservePackMetadata(target, owned, files);
      final var activeFormats = planned.stream().filter(row -> !row.targetFiles().isEmpty()).map(ExportArtifacts::concreteFormat)
          .collect(java.util.stream.Collectors.toSet());
      if (previous.isPresent() && previous.orElseThrow().revisions().isEmpty())
        owned.keySet().stream().filter(path -> !path.endsWith(".js") && activeFormats.contains(ExportArtifacts.pathFormat(path))).forEach(obsolete::add);
      obsolete.removeAll(files.keySet());
      if (obsolete.removeIf(path -> ExportPaths.legacyGeneratedPath(context.profile().id(), path)))
        diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.EXPORT_FILE_CONFLICT,
            "Previous files with generated names will remain at their original paths.", List.of(), context.profile().preferredFormat(),
            "Review the old and new file locations before installing the new files"));
      final var touched = new TreeSet<>(files.keySet());
      touched.addAll(obsolete);
      artifacts.verifyTree(touched);
      for (final var path : touched) {
        SafeFiles.checkCancelled();
        final var file = ExportPaths.inside(target, path);
        logger.debug("Export target path security validated: {}", file);
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
          final String current = ExportPaths.hash(file);
          expected.put(path, current);
          if (inspectedScripts.containsKey(path)) {
            if (!current.equals(inspectedScripts.get(path)))
              diagnostics.add(fileConflict("Script changed during planning", path, context));
            continue;
          }
          final boolean kubeScript = path.startsWith("kubejs/server_scripts/") && path.endsWith(".js");
          if (kubeScript && request.effectiveScriptMode() == ScriptWriteMode.REFUSE) {
            diagnostics.add(fileConflict("Target script already exists. Choose Update or append recipes or another target file", path, context));
            continue;
          }
          if (kubeScript && request.scriptMode() == ScriptWriteMode.REPLACE_FILE && request.adoptExistingScript()) {
            diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.FILE_ALREADY_EXISTS,
                "The entire script will be replaced after backup", List.of(), ExportFormat.KUBEJS_JAVASCRIPT,
                "Compare the whole file before allowing replacement", path));
            continue;
          }
          if (kubeScript && previous.isPresent() && previous.orElseThrow().partialScripts().contains(path)) {
            diagnostics.add(fileConflict("This user script has only recipe-level ownership. Choose Update or append recipes", path, context));
            continue;
          }
          if (!Objects.equals(owned.get(path), current)) {
            if (owned.containsKey(path) && files.containsKey(path) && context.profile().overwritePolicy() == OverwritePolicy.BACKUP_AND_OVERWRITE) {
              diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.FILE_ALREADY_EXISTS,
                  "The exported file was modified outside Minecraft Recipe Editor. A backup will be retained before replacing it.",
                  List.of(), context.profile().preferredFormat(), "Compare the existing file before confirming replacement", path));
            } else
              diagnostics.add(fileConflict(owned.containsKey(path) ? "The exported file was modified outside Minecraft Recipe Editor" : "Unowned file", path, context));
          } else if (context.profile().overwritePolicy() == OverwritePolicy.REFUSE && (!files.containsKey(path) || !ExportText.hash(files.get(path)).equals(current)))
            diagnostics.add(fileConflict("Profile refuses replacement/removal", path, context));
        } else {
          if (!Files.isWritable(targetResolver.existingParent(file)))
            throw new java.io.IOException("Target parent is read-only: " + file);
          expected.put(path, "");
          if (obsolete.contains(path)) obsolete.remove(path);
        }
      }
      if (!touched.isEmpty()) ExportPaths.requireSourceConsent(context, target, touched);
    } catch (java.util.concurrent.CancellationException cancelled) {
      throw cancelled;
    } catch (ExportPaths.SourceConsentRequired consent) {
      diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.ERROR, ExportDiagnostic.Code.SOURCE_DIRECTORY_CONSENT_REQUIRED,
          consent.getMessage(), List.of(), context.profile().preferredFormat(),
          "Choose a staging folder outside the modpack or confirm writing into the imported modpack"));
    } catch (Exception failure) {
      diagnostics.add(error(ExportDiagnostic.Code.INVALID_TARGET_FOLDER,
          "Cannot validate the export destination: " + failure.getMessage(), context));
    }
    if (context.preparesKubeJsDependency() && planned.stream().anyMatch(row ->
        row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_JAVASCRIPT.name())
            || row.exportMode().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name())))
      diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING,
          ExportDiagnostic.Code.EXPORT_MISSING_DEPENDENCY, "GENERATED — DEPENDENCY REQUIRED. Install KubeJS " + context.kubeJsVersion()
          + " in the destination instance before loading scripts.", List.of(), ExportFormat.KUBEJS, "Test in an isolated instance with that dependency"));
    diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.EXPORT_RUNTIME_UNVERIFIED, "Dry Run/file generation does not validate loading in Minecraft. Other scripts and datapack priorities may change the result.", List.of(), context.profile().preferredFormat(), "Review and run an isolated runtime integration test before installing into a real instance"));
    final long problems = diagnostics.stream().filter(diagnostic -> diagnostic.level() == ExportDiagnostic.Level.ERROR).count();
    if (problems == 0)
      logger.info("Export plan validated: {} recipes, {} files, root {}", planned.size(), files.size(), context.profile().targetDirectory());
    else logger.warn("Export plan blocked: {} errors for {} recipes: {}", problems, planned.size(),
        diagnostics.stream().filter(d -> d.level() == ExportDiagnostic.Level.ERROR).limit(5)
            .map(d -> d.code() + " " + d.recipeIds() + " " + d.message()).toList());
    return new ExportPlan(request, planned, files, expected, obsolete, diagnostics);
  }

  private Map<String, String> updateScripts(final ExportRequest request, final List<PlannedRecipe> rows, final Map<String, String> files,
                                            final List<ExportDiagnostic> diagnostics, final java.nio.file.Path root, final ExportManifest manifest) {
    final var mode = request.effectiveScriptMode();
    final var knownGregTechTypes = request.context().gregTechSchemas().entrySet().stream()
        .filter(entry -> entry.getValue().equals("OBSERVED")).map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
    final var inspected = new HashMap<String, String>();
    final var groups = rows.stream().filter(row -> !row.targetFiles().isEmpty() && ExportArtifacts.concreteFormat(row) == ExportFormat.KUBEJS_JAVASCRIPT)
        .collect(java.util.stream.Collectors.groupingBy(row -> row.targetFiles().getFirst()));
    for (final var group : new TreeMap<>(groups).entrySet()) {
      final String path = group.getKey();
      if (!files.containsKey(path)) continue;
      try {
        final var target = ExportPaths.inside(root, path);
        if (manifest != null) for (final var row : group.getValue()) {
          final var prior = manifest.revisions().entrySet().stream().filter(entry -> entry.getKey().endsWith(".js")
              && !entry.getKey().equals(path) && entry.getValue().containsKey(row.change().id().toString())).findFirst();
          if (prior.isPresent() && Files.exists(ExportPaths.inside(root, prior.orElseThrow().getKey()), LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException(row.change().id() + " already has a managed definition in " + prior.orElseThrow().getKey());
        }
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
          final var indexed = new ScriptRecipeIndex(files.get(path), knownGregTechTypes);
          if (!indexed.problems.isEmpty())
            throw new IllegalArgumentException("Generated JavaScript could not be indexed");
          scriptActions(diagnostics, path, group.getValue().stream().collect(java.util.stream.Collectors.toMap(
              row -> row.change().id(), row -> "Create file")), 0);
          continue;
        }
        if (mode != ScriptWriteMode.UPSERT_RECIPE && mode != ScriptWriteMode.APPEND_ONLY) continue;
        final var content = readScript(target);
        final String hash = ExportText.hash(content);
        final boolean owned = manifest != null && manifest.fileHashes().containsKey(path);
        if (owned && !Objects.equals(manifest.fileHashes().get(path), hash)
            && new LegacyGregTechScript().verifiedPayloads(content, manifest.fileHashes().get(path),
                manifest.revisions().getOrDefault(path, Map.of())).isEmpty())
          throw new IllegalArgumentException("The exported file was modified outside Minecraft Recipe Editor");
        if (!owned && !request.adoptExistingScript()) {
          final var indexed = new ScriptRecipeIndex(content, knownGregTechTypes);
          throw new IllegalArgumentException("Adopt existing script to edit it. Recognized registrations: "
              + indexed.operations.stream().filter(op -> !op.removal()).count() + "; unresolved operations: " + indexed.problems.size());
        }
        final var members = manifest == null ? Set.<String>of() : manifest.revisions().getOrDefault(path, Map.of()).keySet();
        final var edit = new ScriptUpsert(knownGregTechTypes).apply(content, files.get(path), group.getValue(), mode == ScriptWriteMode.APPEND_ONLY, members);
        logger.debug("Export existing recipe operations updated: target={}, actions={}", path, edit.actions());
        if (edit.text().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 16 * 1024 * 1024)
          throw new IllegalArgumentException("Edited script exceeds the export byte limit");
        files.put(path, edit.text());
        inspected.put(path, hash);
        scriptActions(diagnostics, path, edit.actions(), edit.recognized());
        if (!owned)
          diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.WARNING, ExportDiagnostic.Code.FILE_ALREADY_EXISTS,
              "Adopt selected recipe operations in an existing script (" + edit.recognized() + " existing registrations)",
              List.of(), ExportFormat.KUBEJS_JAVASCRIPT, "Compare before and after before confirming this export", path));
      } catch (java.io.IOException | RuntimeException problem) {
        if (problem instanceof java.util.concurrent.CancellationException cancelled) throw cancelled;
        diagnostics.add(fileConflict(problem.getMessage(), path, request.context()));
        files.remove(path);
      }
    }
    return Map.copyOf(inspected);
  }

  private String readScript(final java.nio.file.Path path) throws java.io.IOException {
    if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
      throw new java.io.IOException("Script is not a regular file");
    try (final var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
      return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(SafeFiles.read(stream, 2 * 1024 * 1024))).toString();
    }
  }

  private void scriptActions(final List<ExportDiagnostic> diagnostics, final String path,
                             final Map<ResourceLocation, String> actions, final int recognized) {
    logger.debug("Script indexed: path={}, recognized={}, actions={}", path, recognized, actions);
    actions.forEach((id, action) -> diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.INFO,
        ExportDiagnostic.Code.KUBEJS_SCRIPT_ACTION, action, List.of(id), ExportFormat.KUBEJS_JAVASCRIPT,
        "Recognized definitions before export: " + recognized, path)));
  }

  private void retainSharedScripts(final ExportRequest request, final List<PlannedRecipe> rows,
                                   final List<ExportDiagnostic> diagnostics, final java.util.function.Supplier<Set<java.nio.file.Path>> archives) {
    final var context = request.context();
    final var manifest = context.previousManifest(context.profile().targetDirectory().toAbsolutePath().normalize()).orElse(null);
    if (manifest == null) return;
    final var groups = rows.stream().filter(row -> !row.targetFiles().isEmpty() && ExportArtifacts.concreteFormat(row) == ExportFormat.KUBEJS_JAVASCRIPT)
        .collect(java.util.stream.Collectors.groupingBy(row -> row.targetFiles().getFirst()));
    final var selected = rows.stream().map(row -> row.change().id()).collect(java.util.stream.Collectors.toSet());
    final var capabilities = new ExportCapabilityResolver(exporters);
    for (final var group : new TreeMap<>(groups).entrySet()) {
      final String path = group.getKey();
      if (!manifest.fileHashes().containsKey(path)) continue;
      final var present = group.getValue().stream().map(row -> row.change().id().toString()).collect(java.util.stream.Collectors.toSet());
      final var previous = manifest.revisions().get(path);
      if (previous == null) {
        if (manifest.fileHashes().keySet().stream().filter(file -> file.endsWith(".js")).count() != 1
            || manifest.formats().stream().anyMatch(format -> format != ExportFormat.KUBEJS && format != ExportFormat.KUBEJS_JAVASCRIPT)
            || manifest.recipeIds().isEmpty() || !present.containsAll(manifest.recipeIds()))
          diagnostics.add(fileConflict("Legacy script membership cannot be verified. Select a new target or use the original complete export selection", path, context));
        continue;
      }
      for (final String member : new TreeSet<>(previous.keySet())) {
        if (present.contains(member)) continue;
        final var id = ResourceLocation.parse(member);
        final var change = context.savedChanges().changes().get(id);
        final var requested = request.requestedFormat(id);
        if (change == null || selected.contains(id) || context.blockedIds().contains(id)
            || requested != ExportFormat.AUTO && requested != ExportFormat.KUBEJS && requested != ExportFormat.KUBEJS_JAVASCRIPT) {
          diagnostics.add(fileConflict("Cannot safely retain previously exported recipe " + id + " in shared script", path, context));
          continue;
        }
        final var resolved = requested == ExportFormat.KUBEJS ? ExportFormat.KUBEJS : ExportFormat.KUBEJS_JAVASCRIPT;
        final var capability = capabilities.resolve(change, context, ExportFormat.KUBEJS_JAVASCRIPT);
        diagnostics.addAll(validator.check(change, context, false, archives));
        if (!capability.supported()) {
          diagnostics.add(fileConflict("Cannot retain " + id + ": " + capability.reason(), path, context));
          continue;
        }
        rows.add(new PlannedRecipe(change, requested, Optional.of(resolved), capability, List.of(ExportFormat.KUBEJS_JAVASCRIPT),
            new ExportSourceMapping().resolve(change, context.originals(), context.projectFile(), false),
            KubeJsRecipePlan.Mechanism.KUBEJS_JAVASCRIPT.name(), List.of(path)));
      }
    }
  }

  private ExportDiagnostic error(final ExportDiagnostic.Code code, final String message, final ExportContext context) {
    return new ExportDiagnostic(ExportDiagnostic.Level.ERROR, code, message, List.of(), context.profile().preferredFormat(), "Resolve diagnostics and rebuild the preview");
  }

  private boolean worldDatapack(final java.nio.file.Path game, final java.nio.file.Path destination) {
    final var relative = game.relativize(destination);
    return relative.getNameCount() >= 5 && relative.getName(0).toString().equals("saves")
        && relative.getName(2).toString().equals("datapacks")
        && Files.isRegularFile(game.resolve(relative.subpath(0, 2)).resolve("level.dat"), LinkOption.NOFOLLOW_LINKS);
  }

  private ExportDiagnostic fileConflict(final String reason, final String path, final ExportContext context) {
    return new ExportDiagnostic(ExportDiagnostic.Level.ERROR, ExportDiagnostic.Code.FILE_ALREADY_EXISTS,
        reason + ": " + path, List.of(), context.profile().preferredFormat(), "Choose a new target or review ownership and overwrite policy", path);
  }

  ExportTargetResolver.Inspection inspectTarget(final ExportRequest request, final RecipeChange change) {
    final var resolution = formats.resolve(change, request);
    if (resolution.resolved().isEmpty())
      return new ExportTargetResolver.Inspection(ExportTargetResolver.State.FORMAT_UNRESOLVED, null, resolution.capability().reason());
    return targetResolver.inspect(request.context().profile(), change, resolution.resolved().orElseThrow(),
        resolution.mechanism().equals(KubeJsRecipePlan.Mechanism.KUBEJS_DATA.name()), request.globalFormat() == ExportFormat.AUTO);
  }

  Set<dev.recipeeditor.core.ResourceLocation> acknowledged(final ExportRequest request) {
    final var context = request.context();
    final var result = new HashSet<ResourceLocation>();
    try {
      final var root = context.profile().targetDirectory().toRealPath();
      final var previous = context.previousManifest(root).orElse(null);
      if (previous == null) return Set.of();
      for (final var file : previous.revisions().entrySet()) {
        final String path = file.getKey();
        final var matching = new ArrayList<ResourceLocation>();
        file.getValue().forEach((id, revision) -> {
          final var recipeId = ResourceLocation.parse(id);
          final var change = context.savedChanges().changes().get(recipeId);
          if (change != null && !context.blockedIds().contains(recipeId) && revision.equals(ExportManifest.revision(change)))
            matching.add(recipeId);
        });
        if (matching.isEmpty()) continue;
        if (matchesExportFile(root, path, previous.fileHashes().get(path))) result.addAll(matching);
        else if (path.endsWith(".js")) {
          final var legacy = verifiedLegacy(root, previous, path);
          matching.stream().filter(id -> legacy.containsKey(id.toString())).forEach(result::add);
        }
      }
    } catch (java.io.IOException | IllegalArgumentException failure) {
      logger.debug("Export remains pending: {}", failure.getMessage());
    }
    final var matched = Set.copyOf(result);
    result.removeIf(id -> {
      final String peer = context.savedChanges().changes().get(id).metadata()
          .get(dev.recipeeditor.recipeengine.editor.RecipeMigrationLink.PEER);
      return peer != null && !matched.contains(dev.recipeeditor.core.ResourceLocation.parse(peer));
    });
    logger.debug("Export pending changes resolved: profile={}, acknowledged={}", context.profile().id(), result.size());
    return Set.copyOf(result);
  }

  private Map<String, String> verifiedLegacy(final java.nio.file.Path root, final ExportManifest manifest, final String path) {
    try {
      return new LegacyGregTechScript().verifiedPayloads(ExportPaths.inside(root, path), manifest, path);
    } catch (java.io.IOException | IllegalArgumentException failure) {
      return Map.of();
    }
  }

  private boolean matchesExportFile(final java.nio.file.Path root, final String path, final String hash) {
    if (hash == null) return false;
    try {
      return hash.equals(ExportPaths.hash(ExportPaths.inside(root, path)));
    } catch (java.io.IOException | IllegalArgumentException failure) {
      logger.debug("Export remains pending: target={}, reason={}", path, failure.getMessage());
      return false;
    }
  }

  private ExportDiagnostic.Code resolutionError(final ExportFormatResolver.Resolution result) {
    final String reason = result.capability().reason();
    if (reason.contains("required mod is not installed")) return ExportDiagnostic.Code.KUBEJS_NOT_INSTALLED;
    if (reason.contains("Unsupported KubeJS version")) return ExportDiagnostic.Code.KUBEJS_VERSION_UNSUPPORTED;
    if (reason.contains("KubeJS compatibility not verified"))
      return ExportDiagnostic.Code.KUBEJS_COMPATIBILITY_NOT_VERIFIED;
    if (reason.contains("No verified KubeJS exporter") || reason.contains("No verified GTCEu") || reason.contains("schema not confirmed"))
      return ExportDiagnostic.Code.KUBEJS_INTEGRATION_UNAVAILABLE;
    if (reason.contains("Unverified property") || reason.contains("not export-verified")
        || reason.contains("GTCEu native export:"))
      return ExportDiagnostic.Code.UNSUPPORTED_RECIPE_PROPERTY;
    if (reason.contains("quarantined") || reason.contains("Original recipe definitions are missing"))
      return ExportDiagnostic.Code.EXPORT_SOURCE_CONFLICT;
    return result.requested() == ExportFormat.AUTO ? ExportDiagnostic.Code.EXPORT_FORMAT_UNRESOLVED :
        ExportDiagnostic.Code.EXPORT_UNSUPPORTED_RECIPE_TYPE;
  }
}
