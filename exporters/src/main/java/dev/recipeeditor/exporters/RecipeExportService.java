package dev.recipeeditor.exporters;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

public final class RecipeExportService implements AutoCloseable {
  public CompletableFuture<java.util.Set<dev.recipeeditor.core.ResourceLocation>> acknowledged(final ExportRequest request) {
    return CompletableFuture.supplyAsync(() -> planner.acknowledged(request), worker);
  }
  private final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(RecipeExportService.class);
  private final ExecutorService worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("recipe-export-", 0).factory());
  private final ExportPlanner planner;
  private final ExportFileWriter writer;
  private final ExportMetadataStore metadata;

  public RecipeExportService(final ExportPlanner planner) {
    this(planner, new ExportFileWriter(), new ExportMetadataStore());
  }

  public RecipeExportService(final ExportPlanner planner, final ExportFileWriter writer, final ExportMetadataStore metadata) {
    this.planner = planner;
    this.writer = writer;
    this.metadata = metadata;
  }

  public CompletableFuture<ExportWorkspace> workspace(final Path project) {
    return CompletableFuture.supplyAsync(() -> {
      try {
        return metadata.load(project);
      } catch (java.io.IOException e) {
        throw new CompletionException(e);
      }
    }, worker);
  }

  public CompletableFuture<ExportWorkspace> setDismissed(final Path project,
      final List<dev.recipeeditor.recipeengine.editor.RecipeChange> changes, final boolean dismiss) {
    final var selected = List.copyOf(changes);
    return CompletableFuture.supplyAsync(() -> {
      try {
        metadata.setDismissed(project, selected, dismiss);
        return metadata.load(project);
      } catch (java.io.IOException e) {
        throw new CompletionException(e);
      }
    }, worker);
  }

  public CompletableFuture<Void> saveProfile(final Path project, final ExportProfile profile) {
    return CompletableFuture.runAsync(() -> {
      try {
        metadata.saveProfile(project, profile);
      } catch (java.io.IOException e) {
        throw new CompletionException(e);
      }
    }, worker);
  }

  public CompletableFuture<Void> selectProfile(final Path project, final String id) {
    logger.debug("Export profile selected: {}", id);
    return CompletableFuture.runAsync(() -> {
      try {
        metadata.selectProfile(project, id);
      } catch (java.io.IOException e) {
        throw new CompletionException(e);
      }
    }, worker);
  }

  public CompletableFuture<Void> deleteProfile(final Path project, final String id) {
    return CompletableFuture.runAsync(() -> {
      try {
        metadata.deleteProfile(project, id);
      } catch (java.io.IOException e) {
        throw new CompletionException(e);
      }
    }, worker);
  }

  public CompletableFuture<ExportTargetResolver.Inspection> inspectTarget(final ExportProfile profile,
                                                                          final dev.recipeeditor.recipeengine.editor.RecipeChange change, final ExportFormat format, final boolean dataJson) {
    return CompletableFuture.supplyAsync(() -> {
      final var inspected = new ExportTargetResolver().inspect(profile, change, format, dataJson);
      logger.debug("Export target resolved: {} {} {}", change.id(), inspected.state(), inspected.path());
      return inspected;
    }, worker);
  }

  public CompletableFuture<ExportTargetResolver.Inspection> inspectTarget(final ExportRequest request,
                                                                          final dev.recipeeditor.recipeengine.editor.RecipeChange change) {
    return CompletableFuture.supplyAsync(() -> planner.inspectTarget(request, change), worker);
  }

  public CompletableFuture<List<String>> targetFolders(final ExportProfile profile, final ExportFormat format,
                                                       final boolean dataJson, final Path gameDirectory) {
    return CompletableFuture.supplyAsync(() -> new ExportTargetResolver().suggestions(profile, format, dataJson, gameDirectory), worker);
  }

  public CompletableFuture<ExportPlan> dryRun(final ExportRequest request) {
    return CompletableFuture.supplyAsync(() -> planner.plan(request), worker);
  }

  public CompletableFuture<List<String>> scriptFiles(final Path root, final String folder) {
    return CompletableFuture.supplyAsync(() -> {
      final String relative = folder.isBlank() ? "kubejs/server_scripts/recipes" : folder.replace('\\', '/');
      if (!relative.equals("kubejs/server_scripts") && !relative.startsWith("kubejs/server_scripts/")) return List.of();
      try {
        final var base = ExportPaths.root(root);
        final var directory = ExportPaths.inside(base, relative);
        if (!java.nio.file.Files.isDirectory(directory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (final var entries = java.nio.file.Files.newDirectoryStream(directory, "*.js")) {
          final var names = new ArrayList<String>();
          int visited = 0;
          for (final var entry : entries) {
            if (++visited > 512) break;
            if (!java.nio.file.Files.isRegularFile(entry, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
            try {
              ExportPaths.inside(base, relative + "/" + entry.getFileName());
              names.add(entry.getFileName().toString());
            } catch (java.io.IOException | IllegalArgumentException ignored) {
            }
          }
          return names.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }
      } catch (java.io.IOException | IllegalArgumentException unavailable) {
        return List.of();
      }
    }, worker);
  }

  public CompletableFuture<String> existingText(final ExportPlan plan, final String path) {
    if (!plan.files().containsKey(path) || plan.expectedHashes().getOrDefault(path, "").isEmpty())
      return CompletableFuture.failedFuture(new IllegalArgumentException("No existing target in this plan"));
    return CompletableFuture.supplyAsync(() -> {
      try {
        final var file = ExportPaths.inside(ExportPaths.root(plan.request().context().profile().targetDirectory()), path);
        if (!java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS))
          throw new java.io.IOException("Target is no longer a regular file");
        try (final var stream = java.nio.file.Files.newInputStream(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
          final var bytes = dev.recipeeditor.core.io.SafeFiles.read(stream, 16 * 1024 * 1024);
          if (!ExportText.hash(bytes).equals(plan.expectedHashes().get(path)))
            throw new java.io.IOException("Target changed since this preview. Rebuild the plan.");
          return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
      } catch (java.io.IOException error) {
        throw new CompletionException(error);
      }
    }, worker);
  }

  public ExportOperation export(final ExportPlan preview, final Consumer<ExportProgress> progress) {
    final var control = new ExportControl();
    final var future = CompletableFuture.supplyAsync(() -> {
      final long started = System.nanoTime();
      logger.info("Export started: {} changes, {} files, strategies {}", preview.recipes().size(), preview.files().size(),
          preview.recipes().stream().flatMap(row -> row.resolvedFormat().stream()).collect(java.util.stream.Collectors.toSet()));
      final var diagnostics = new ArrayList<ExportDiagnostic>();
      try {
        control.check();
        progress.accept(new ExportProgress("Revalidating preview and sources", 0.05, false));
        final var checked = planner.plan(preview.request());
        if (!checked.valid() || !checked.recipes().equals(preview.recipes()) || !checked.files().equals(preview.files()) || !checked.expectedHashes().equals(preview.expectedHashes()) || !checked.obsoleteFiles().equals(preview.obsoleteFiles()))
          throw new java.io.IOException("Preview is stale or invalid; rebuild it before export");
        final var context = checked.request().context();
        final var root = context.profile().targetDirectory().toRealPath();
        final var hashes = new TreeMap<String, String>();
        context.previousManifest(root).ifPresent(previous -> hashes.putAll(previous.fileHashes()));
        checked.obsoleteFiles().forEach(hashes::remove);
        hashes.keySet().removeIf(path -> ExportPaths.legacyGeneratedPath(context.profile().id(), path) && !checked.files().containsKey(path));
        checked.files().forEach((path, text) -> hashes.put(path, ExportText.hash(text)));
        if (hashes.size() > 10000)
          throw new java.io.IOException("Export manifest exceeds 10000 files; use a separate export profile");
        final boolean needsDependency = checked.diagnostics().stream().anyMatch(d -> d.code() == ExportDiagnostic.Code.EXPORT_MISSING_DEPENDENCY);
        final var revisions = new TreeMap<String, Map<String, String>>();
        context.previousManifest(root).ifPresent(previous -> previous.revisions()
            .forEach((path, members) -> revisions.put(path, new TreeMap<>(members))));
        revisions.keySet().retainAll(hashes.keySet());
        final var incremental = checked.diagnostics().stream().filter(d -> d.code() == ExportDiagnostic.Code.KUBEJS_SCRIPT_ACTION
            && !d.message().equals("Create file")).map(ExportDiagnostic::target).collect(java.util.stream.Collectors.toSet());
        checked.files().keySet().stream().filter(path -> !incremental.contains(path)).forEach(revisions::remove);
        for (final var row : checked.recipes())
          for (final var path : row.targetFiles())
            revisions.computeIfAbsent(path, ignored -> new TreeMap<>()).put(row.change().id().toString(), ExportManifest.revision(row.change()));
        final var partial = new HashSet<String>();
        final var previous = context.previousManifest(root);
        previous.ifPresent(prior -> partial.addAll(prior.partialScripts()));
        partial.retainAll(hashes.keySet());
        checked.files().keySet().stream().filter(path -> !incremental.contains(path)).forEach(partial::remove);
        incremental.stream().filter(path -> previous.isEmpty() || !previous.orElseThrow().fileHashes().containsKey(path)).forEach(partial::add);
        final var runtimeRevisions = runtimeRevisions(checked, root, revisions, previous.orElse(null));
        final var snapshotBase = new TreeMap<String, String>();
        previous.ifPresent(prior -> snapshotBase.putAll(prior.snapshotBaseHashes()));
        snapshotBase.keySet().retainAll(hashes.keySet());
        checked.files().keySet().stream().filter(path -> root.equals(context.modpack().gameDirectory().toAbsolutePath().normalize())
            && path.startsWith("kubejs/server_scripts/") && path.endsWith(".js")).forEach(path ->
                snapshotBase.putIfAbsent(path, checked.expectedHashes().get(path)));
        final var manifest = new ExportManifest(context.profile().id(), root, hashes.keySet().stream().map(ExportArtifacts::pathFormat).collect(java.util.stream.Collectors.toSet()), context.modpack().minecraftVersion().value(), java.time.Instant.now(), hashes, checked.recipes().stream().map(r -> r.change().id().toString()).toList(), needsDependency ? "GENERATED_DEPENDENCY_REQUIRED" : "GENERATED_RUNTIME_UNVERIFIED", revisions, partial, runtimeRevisions, snapshotBase);
        writer.write(checked, control, progress, () -> {
          try {
            metadata.commit(context.projectFile(), context.profile(), manifest);
          } catch (java.io.IOException failure) {
            logger.error("Export metadata persistence failed: project={}, target={}", context.projectFile(), root, failure);
            throw failure;
          }
        });
        logger.debug("Exported revisions recorded: profile={}, recipes={}, target={}",
            context.profile().id(), checked.recipes().size(), root);
        logger.info("Export finished: {} files in {} ms", checked.files().size(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        diagnostics.add(new ExportDiagnostic(ExportDiagnostic.Level.INFO, ExportDiagnostic.Code.EXPORT_SUCCESS,
            needsDependency ? "GENERATED — DEPENDENCY REQUIRED" : "Generated files and saved export manifest; loading in Minecraft has not been tested",
            List.of(), context.profile().preferredFormat(), "Validate in an isolated Minecraft instance"));
        return new ExportResult(ExportResult.Status.SUCCESS, diagnostics, List.of(manifest));
      } catch (Exception failure) {
        final boolean cancelled = failure instanceof CancellationException;
        if (cancelled) logger.info("Export cancelled");
        else logger.error("Export execution failed", failure);
        diagnostics.add(new ExportDiagnostic(cancelled ? ExportDiagnostic.Level.INFO : ExportDiagnostic.Level.ERROR, cancelled ? ExportDiagnostic.Code.EXPORT_CANCELLED : ExportDiagnostic.Code.EXPORT_WRITE_FAILED, failure.getMessage(), List.of(), preview.request().context().profile().preferredFormat(), "Review diagnostics; recovery data is retained if rollback could not finish"));
        return new ExportResult(cancelled ? ExportResult.Status.CANCELLED : failure instanceof ExportFileWriter.RecoveryRequiredException ? ExportResult.Status.RECOVERY_REQUIRED : ExportResult.Status.FAILED, diagnostics, List.of());
      }
    }, worker);
    return new ExportOperation() {
      public CompletableFuture<ExportResult> result() {
        return future;
      }

      public boolean cancel() {
        return control.cancel();
      }

      public boolean applying() {
        return control.applying();
      }
    };
  }

  private Map<String, Map<String, List<String>>> runtimeRevisions(final ExportPlan checked, final Path root,
      final Map<String, Map<String, String>> revisions, final ExportManifest previous) throws java.io.IOException {
    final var context = checked.request().context();
    final var result = new TreeMap<String, Map<String, List<String>>>();
    if (!new GregTechNativeJavaScript().applies(context)) return result;
    final var legacy = new LegacyGregTechScript();
    if (previous != null) for (final var file : revisions.entrySet()) {
      final String path = file.getKey();
      if (!path.startsWith("kubejs/server_scripts/") || !path.endsWith(".js")) continue;
      final var members = new TreeMap<String, List<String>>();
      previous.runtimeRevisions().getOrDefault(path, Map.of()).forEach((id, entries) -> {
        if (file.getValue().containsKey(id)) members.put(id, new ArrayList<>(entries));
      });
      if (checked.expectedHashes().containsKey(path) && !checked.expectedHashes().get(path).isEmpty()) {
        final var source = ExportPaths.inside(root, path);
        legacy.verifiedPayloads(source, previous, path).forEach((id, payload) -> {
          if (file.getValue().containsKey(id) && !members.containsKey(id))
            members.put(id, new ArrayList<>(List.of(legacy.runtimeRevision753(payload))));
        });
      }
      if (!members.isEmpty()) result.put(path, members);
    }
    final var adapter = new Gtceu714Adapter();
    for (final var row : checked.recipes()) {
      final var change = row.change();
      if (change.replacement().isEmpty() || !adapter.recognizes(change, context)) continue;
      final String digest = ExportManifest.runtimeRevision(change.replacement().getFirst().rawJson());
      for (final String path : row.targetFiles()) {
        if (!path.startsWith("kubejs/server_scripts/") || !path.endsWith(".js")) continue;
        final var values = result.computeIfAbsent(path, ignored -> new TreeMap<>())
            .computeIfAbsent(change.id().toString(), ignored -> new ArrayList<>());
        if (values.contains(digest)) continue;
        if (values.size() == 64) values.remove(1);
        values.add(digest);
      }
    }
    return result;
  }

  @Override
  public void close() {
    worker.shutdown();
  }
}
