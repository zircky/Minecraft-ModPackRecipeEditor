package dev.recipeeditor.companionclient;

import com.google.gson.JsonObject;
import dev.recipeeditor.companionprotocol.RuntimeData.*;
import dev.recipeeditor.companionserver.ReadOnlyCompanionServer;
import dev.recipeeditor.companionserver.SnapshotProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GregTechRegistryRefreshTest {
  @TempDir
  Path root;

  @Test
  void refreshesOnlyGregTechOverProtocolAndPersistsOneGeneration() throws Exception {
    final var vanilla = new RuntimeFixtures().snapshot(root, "old-session", 1);
    final var old = type("gtceu:removed");
    final var oldRecipe = new Recipe("gtceu:removed/example", old.id(), old.id(), "fixture.Recipe", "gtceu-runtime-codec",
        Support.PARTIALLY_SUPPORTED, new JsonObject(), "fixture", List.of());
    final var base = new Snapshot(2, "old", true, vanilla.environment(), List.of(vanilla.registries().getFirst(), old),
        vanilla.tags(), List.of(vanilla.recipes().getFirst(), oldRecipe), vanilla.mods(), List.of());
    final var added = type("addon:empty");
    final var machine = new Registry(Kind.GTCEU_MACHINE, "addon:machine", "Machine", "fixture.Machine", Map.of(),
        Map.of("gt.recipeTypes", List.of(added.id())));
    final var payload = com.google.gson.JsonParser.parseString("""
        {"visualPayload":{"inputs":{"gtceu:item":[{"content":{"item":"fixture:chip"},"chance":0}]},
        "outputs":{"gtceu:fluid":[{"content":{"amount":144,"value":{"fluid":"fixture:product"}}}]},
        "tickInputs":{"gtceu:eu":[{"content":{"voltage":32,"amperage":2}}]},"duration":80,
        "recipeConditions":[{"type":"fixture:research"}]},"gtExtraction":{"status":"PARTIAL"}}
        """).getAsJsonObject();
    final var captured = new Recipe("addon:captured", added.id(), "gtceu:machine", "fixture.Recipe", "gtceu-runtime-codec",
        Support.PARTIALLY_SUPPORTED, payload, "fixture", List.of());
    final var provider = new SnapshotProvider() {
      @Override
      public long generation() {
        return 2;
      }

      @Override
      public boolean ready() {
        return true;
      }

      @Override
      public boolean supportsGregTechRefresh() {
        return true;
      }

      @Override
      public CompletableFuture<Snapshot> capture(final String session, final BooleanSupplier cancelled,
                                                 final Consumer<String> progress) {
        return CompletableFuture.failedFuture(new AssertionError("Full capture was requested"));
      }

      @Override
      public CompletableFuture<Snapshot> captureGregTech(final String session, final BooleanSupplier cancelled,
                                                         final Consumer<String> progress) {
        final var environment = new RuntimeFixtures().snapshot(root, session, 2).environment();
        return CompletableFuture.completedFuture(new Snapshot(2, "new", true, environment, List.of(added, machine),
            List.of(), List.of(captured), List.of(new Mod("gtceu", "8.0.0", "GTCEu")), List.of()));
      }
    };
    final Snapshot refreshed;
    final Snapshot standalone;
    try (final var server = new ReadOnlyCompanionServer(provider); final var client = new CompanionConnectionService()) {
      server.start();
      client.connect(server.credentials()).get(5, TimeUnit.SECONDS);
      refreshed = client.refreshGregTech(base, ignored -> {
      }).get(5, TimeUnit.SECONDS);
      standalone = client.refreshGregTech(null, ignored -> {
      }).get(5, TimeUnit.SECONDS);
    }
    assertEquals(Set.of(added, machine, vanilla.registries().getFirst()), Set.copyOf(refreshed.registries()));
    assertEquals(List.of(captured, vanilla.recipes().getFirst()), refreshed.recipes());
    assertTrue(standalone.gregTechOnly());
    assertEquals(List.of(captured), standalone.recipes());
    assertEquals("8.0.0", standalone.mods().getFirst().version());
    assertEquals(vanilla.tags(), refreshed.tags());
    assertEquals(base.previewScopeId(), refreshed.previewScopeId());
    final var key = new ModpackFingerprint("1".repeat(64));
    final var store = new SqliteSnapshotStore(root.resolve("cache"));
    store.save(key, base);
    store.save(key, refreshed);
    assertEquals(refreshed, new SqliteSnapshotStore(root.resolve("cache")).loadLatest(key).orElseThrow());
  }

  private Registry type(final String id) {
    return new Registry(Kind.RECIPE_TYPE, id, id, "fixture.Type", Map.of("gt.registry", "GTCEU"), Map.of());
  }
}
