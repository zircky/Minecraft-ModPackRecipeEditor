package dev.recipeeditor.exporters;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.io.SafeFiles;
import dev.recipeeditor.registry.ResourceJsonReader;

import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/**
 * Profiles and successful manifests live beside the saved project, not inside the source modpack.
 */
public final class ExportMetadataStore {
  private final ObjectMapper mapper = new ObjectMapper();

  public Path path(final Path project) {
    return project.toAbsolutePath().resolveSibling(project.getFileName() + ".exports.json");
  }

  public ExportWorkspace load(final Path project) throws IOException {
    final var file = path(project);
    if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return new ExportWorkspace();
    if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 16L * 1024 * 1024)
      throw new IOException("Invalid export metadata file");
    try (final var input = Files.newInputStream(file)) {
      final var root = new ResourceJsonReader().read(new String(SafeFiles.read(input, 16 * 1024 * 1024), java.nio.charset.StandardCharsets.UTF_8));
      if (root.path("version").asInt(-1) != 1) throw new IOException("Unsupported export metadata version");
      final var payload = root.path("workspace");
      if (!root.path("sha256").asText().equals(ExportText.hash(payload.toString())))
        throw new IOException("Export metadata integrity failure");
      if (!payload.path("profiles").isArray() || !payload.path("manifests").isArray() || payload.path("profiles").size() > 128 || payload.path("manifests").size() > 128)
        throw new IOException("Export metadata limits exceeded");
      final var profiles = new ArrayList<ExportProfile>();
      final var manifests = new ArrayList<ExportManifest>();
      for (final var node : payload.path("profiles"))
        profiles.add(new ExportProfile(node.path("id").asText(), node.path("name").asText(), Path.of(node.path("target").asText()), ExportFormat.valueOf(node.path("format").asText()), OverwritePolicy.valueOf(node.path("overwrite").asText()), node.path("backups").asBoolean(), node.path("minecraft").asText(), node.path("loader").asText(), KubeJsExportMode.valueOf(node.path("kubeJsMode").asText("JAVASCRIPT")), readTargets(node.path("targets"))));
      for (final var node : payload.path("manifests")) {
        final var hashes = new TreeMap<String, String>();
        node.path("hashes").fields().forEachRemaining(e -> {
          ExportPaths.managed(node.path("profile").asText(), e.getKey());
          if (!e.getValue().asText().matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid manifest hash");
          hashes.put(e.getKey(), e.getValue().asText());
        });
        final var formats = new HashSet<ExportFormat>();
        node.path("formats").forEach(value -> formats.add(ExportFormat.valueOf(value.asText())));
        final var ids = new ArrayList<String>();
        node.path("recipeIds").forEach(value -> {
          dev.recipeeditor.core.ResourceLocation.parse(value.asText());
          ids.add(value.asText());
        });
        if (hashes.size() > 10000 || ids.size() > 10000) throw new IOException("Manifest limits exceeded");
        final var revisions = new TreeMap<String, Map<String, String>>();
        node.path("revisions").fields().forEachRemaining(entry -> {
          if (!hashes.containsKey(entry.getKey()))
            throw new IllegalArgumentException("Revision for an unowned export path");
          final var members = new TreeMap<String, String>();
          entry.getValue().fields().forEachRemaining(member -> {
            ResourceLocation.parse(member.getKey());
            if (!member.getValue().asText().matches("[a-f0-9]{64}"))
              throw new IllegalArgumentException("Invalid export revision");
            members.put(member.getKey(), member.getValue().asText());
          });
          if (members.size() > 10000) throw new IllegalArgumentException("Export membership limit exceeded");
          revisions.put(entry.getKey(), members);
        });
        final var partial = new HashSet<String>();
        node.path("partialScripts").forEach(value -> {
          final String path = value.asText();
          if (!path.endsWith(".js") || !hashes.containsKey(path))
            throw new IllegalArgumentException("Invalid partially managed script");
          partial.add(path);
        });
        final var runtime = new TreeMap<String, Map<String, List<String>>>();
        node.path("runtimeRevisions").fields().forEachRemaining(entry -> {
          final var members = new TreeMap<String, List<String>>();
          entry.getValue().fields().forEachRemaining(member -> {
            if (!revisions.getOrDefault(entry.getKey(), Map.of()).containsKey(member.getKey())
                || !member.getValue().isArray() || member.getValue().size() > 64)
              throw new IllegalArgumentException("Invalid runtime revision ownership");
            final var values = new ArrayList<String>();
            member.getValue().forEach(value -> {
              if (!value.asText().matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid runtime revision");
              values.add(value.asText());
            });
            members.put(member.getKey(), values);
          });
          runtime.put(entry.getKey(), members);
        });
        final var snapshotBase = new TreeMap<String, String>();
        node.path("snapshotBaseHashes").fields().forEachRemaining(entry -> {
          final String path = entry.getKey();
          final String hash = entry.getValue().asText();
          if (!hashes.containsKey(path) || !path.startsWith("kubejs/server_scripts/") || !path.endsWith(".js")
              || !hash.isEmpty() && !hash.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid snapshot base script");
          snapshotBase.put(path, hash);
        });
        manifests.add(new ExportManifest(node.path("profile").asText(), Path.of(node.path("target").asText()), formats, node.path("minecraft").asText(), Instant.parse(node.path("timestamp").asText()), hashes, ids, node.path("status").asText(), revisions, partial, runtime, snapshotBase));
      }
      final var dismissed = new TreeMap<String, String>();
      payload.path("dismissedRevisions").fields().forEachRemaining(entry -> {
        ResourceLocation.parse(entry.getKey());
        if (!entry.getValue().asText().matches("[a-f0-9]{64}"))
          throw new IllegalArgumentException("Invalid dismissed revision");
        dismissed.put(entry.getKey(), entry.getValue().asText());
      });
      return new ExportWorkspace(profiles, manifests, payload.path("selectedProfile").asText(""), dismissed);
    } catch (RuntimeException error) {
      throw new IOException("Invalid export metadata: " + error.getMessage(), error);
    }
  }

  public void saveProfile(final Path project, final ExportProfile profile) throws IOException {
    update(project, old -> updated(old, profile, null));
  }

  public void commit(final Path project, final ExportProfile profile, final ExportManifest manifest) throws IOException {
    update(project, old -> updated(old, profile, manifest));
  }

  public void selectProfile(final Path project, final String id) throws IOException {
    update(project, old -> {
      if (old.profiles().stream().noneMatch(profile -> profile.id().equals(id))) return old;
      return new ExportWorkspace(old.profiles(), old.manifests(), id, old.dismissedRevisions());
    });
  }

  public void deleteProfile(final Path project, final String id) throws IOException {
    update(project, old -> new ExportWorkspace(old.profiles().stream().filter(profile -> !profile.id().equals(id)).toList(),
        old.manifests(), id.equals(old.selectedProfileId()) ? "" : old.selectedProfileId(), old.dismissedRevisions()));
  }

  public void setDismissed(final Path project, final List<dev.recipeeditor.recipeengine.editor.RecipeChange> changes,
                           final boolean dismiss) throws IOException {
    update(project, old -> {
      final var revisions = new TreeMap<>(old.dismissedRevisions());
      for (final var change : changes) {
        final String id = change.id().toString();
        final String revision = ExportManifest.revision(change);
        if (dismiss) revisions.put(id, revision);
        else revisions.remove(id, revision);
      }
      return new ExportWorkspace(old.profiles(), old.manifests(), old.selectedProfileId(), revisions);
    });
  }

  private void update(final Path project, final java.util.function.UnaryOperator<ExportWorkspace> edit) throws IOException {
    final var file = path(project);
    final var parent = file.getParent().toRealPath();
    if (!parent.equals(file.getParent().toAbsolutePath().normalize()))
      throw new IOException("Unexpected export metadata parent redirection");
    final var lock = ExportPaths.inside(parent, file.getFileName() + ".lock");
    try (final var channel = java.nio.channels.FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS); final var held = channel.tryLock()) {
      if (held == null) throw new IOException("Another export holds the project metadata lock");
      final var old = load(project);
      final var next = edit.apply(old);
      if (!next.equals(old)) save(project, next);
    }
  }

  private ExportWorkspace updated(final ExportWorkspace old, final ExportProfile profile, final ExportManifest manifest) {
    final var profiles = new ArrayList<>(old.profiles().stream().filter(p -> !p.id().equals(profile.id())).toList());
    profiles.add(profile);
    final var manifests = new ArrayList<>(old.manifests());
    if (manifest != null) {
      manifests.removeIf(m -> m.profileId().equals(manifest.profileId()) && m.targetDirectory().equals(manifest.targetDirectory()));
      manifests.add(manifest);
    }
    final var dismissed = new TreeMap<>(old.dismissedRevisions());
    if (manifest != null) manifest.revisions().values().forEach(rows -> rows.forEach(dismissed::remove));
    return new ExportWorkspace(profiles, manifests, profile.id(), dismissed);
  }

  private void save(final Path project, final ExportWorkspace workspace) throws IOException {
    if (workspace.profiles().size() > 128 || workspace.manifests().size() > 128)
      throw new IOException("Export workspace limit reached");
    final var file = path(project);
    final var parent = file.getParent().toRealPath();
    if (Files.isSymbolicLink(file)) throw new IOException("Metadata symlink rejected");
    final var payload = mapper.createObjectNode();
    payload.put("selectedProfile", workspace.selectedProfileId());
    final var profiles = payload.putArray("profiles");
    for (final var profile : workspace.profiles()) {
      final var n = profiles.addObject();
      n.put("id", profile.id());
      n.put("name", profile.name());
      n.put("target", profile.targetDirectory().toString());
      n.put("format", profile.preferredFormat().name());
      n.put("overwrite", profile.overwritePolicy().name());
      n.put("backups", profile.backups());
      n.put("minecraft", profile.minecraftVersion());
      n.put("loader", profile.loader());
      n.put("kubeJsMode", profile.kubeJsMode().name());
      writeTargets(n.putObject("targets"), profile.targets());
    }
    final var manifests = payload.putArray("manifests");
    final var dismissed = payload.putObject("dismissedRevisions");
    new TreeMap<>(workspace.dismissedRevisions()).forEach(dismissed::put);
    for (final var manifest : workspace.manifests()) {
      final var n = manifests.addObject();
      n.put("profile", manifest.profileId());
      n.put("target", manifest.targetDirectory().toString());
      n.put("minecraft", manifest.minecraftVersion());
      n.put("timestamp", manifest.timestamp().toString());
      n.put("status", manifest.status());
      final var formats = n.putArray("formats");
      manifest.formats().stream().sorted().forEach(f -> formats.add(f.name()));
      final var hashes = n.putObject("hashes");
      new TreeMap<>(manifest.fileHashes()).forEach(hashes::put);
      final var ids = n.putArray("recipeIds");
      manifest.recipeIds().forEach(ids::add);
    }
    for (int i = 0; i < workspace.manifests().size(); i++) {
      final var partial = ((ObjectNode) manifests.get(i)).putArray("partialScripts");
      workspace.manifests().get(i).partialScripts().stream().sorted().forEach(partial::add);
      final var revisions = ((ObjectNode) manifests.get(i)).putObject("revisions");
      new TreeMap<>(workspace.manifests().get(i).revisions()).forEach((path, members) -> {
        final var paths = revisions.putObject(path);
        new TreeMap<>(members).forEach(paths::put);
      });
      final var runtime = ((ObjectNode) manifests.get(i)).putObject("runtimeRevisions");
      new TreeMap<>(workspace.manifests().get(i).runtimeRevisions()).forEach((path, members) -> {
        final var receiptFile = runtime.putObject(path);
        new TreeMap<>(members).forEach((id, values) -> {
          final var hashes = receiptFile.putArray(id);
          values.forEach(hashes::add);
        });
      });
      final var base = ((ObjectNode) manifests.get(i)).putObject("snapshotBaseHashes");
      new TreeMap<>(workspace.manifests().get(i).snapshotBaseHashes()).forEach(base::put);
    }
    final var root = mapper.createObjectNode();
    root.put("version", 1);
    root.put("sha256", ExportText.hash(payload.toString()));
    root.set("workspace", payload);
    final byte[] bytes = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
    if (bytes.length > 16L * 1024 * 1024) throw new IOException("Export metadata exceeds byte limit");
    final var temp = Files.createTempFile(parent, ".export-metadata-", ".tmp");
    try {
      Files.write(temp, bytes);
      try (final var channel = java.nio.channels.FileChannel.open(temp, StandardOpenOption.WRITE)) {
        channel.force(true);
      }
      try {
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException unsupported) {
        final var backup = file.resolveSibling(file.getFileName() + ".bak");
        if (Files.isSymbolicLink(backup)) throw new IOException("Metadata backup symlink rejected");
        if (Files.exists(file)) Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
        try {
          Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
          if (Files.exists(backup)) Files.copy(backup, file, StandardCopyOption.REPLACE_EXISTING);
          throw failed;
        }
      }
    } finally {
      try {
        Files.deleteIfExists(temp);
      } catch (IOException cleanup) {
        org.slf4j.LoggerFactory.getLogger(ExportMetadataStore.class).warn("Metadata temporary cleanup failed: {}", temp, cleanup);
      }
    }
  }

  private ExportTargetSettings readTargets(final JsonNode node) {
    final var overrides = new HashMap<ResourceLocation, ExportTargetOverride>();
    node.path("overrides").fields().forEachRemaining(entry -> {
      final var value = entry.getValue();
      overrides.put(ResourceLocation.parse(entry.getKey()), new ExportTargetOverride(
          ExportFormat.valueOf(value.path("format").asText()), readTarget(value)));
    });
    return new ExportTargetSettings(readTarget(node.path("kubeJs")), readTarget(node.path("dataJson")),
        readTarget(node.path("datapack")), readTarget(node.path("craftTweaker")), node.path("namespace").asText(""), overrides);
  }

  private ExportTarget readTarget(final JsonNode node) {
    return new ExportTarget(node.path("folder").asText(""), node.path("fileName").asText(""));
  }

  private void writeTargets(final ObjectNode node, final ExportTargetSettings settings) {
    writeTarget(node.putObject("kubeJs"), settings.kubeJs());
    writeTarget(node.putObject("dataJson"), settings.dataJson());
    writeTarget(node.putObject("datapack"), settings.datapack());
    writeTarget(node.putObject("craftTweaker"), settings.craftTweaker());
    node.put("namespace", settings.namespace());
    final var overrides = node.putObject("overrides");
    new TreeMap<>(settings.overrides()).forEach((id, override) -> {
      final var value = overrides.putObject(id.toString());
      value.put("format", override.format().name());
      writeTarget(value, override.target());
    });
  }

  private void writeTarget(final ObjectNode node, final ExportTarget target) {
    node.put("folder", target.folder());
    node.put("fileName", target.fileName());
  }
}
