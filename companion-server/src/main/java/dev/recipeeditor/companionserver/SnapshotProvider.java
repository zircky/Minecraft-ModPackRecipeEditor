package dev.recipeeditor.companionserver;

import dev.recipeeditor.companionprotocol.RuntimeData;
import dev.recipeeditor.companionprotocol.RecipeViewSlots;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public interface SnapshotProvider {
  default java.util.Map<String, String> connectionMetadata() {
    return java.util.Map.of();
  }

  default java.util.List<String> datasetCapabilities() {
    return java.util.List.of("materials-v1", "resource-visuals-v1");
  }

  CompletableFuture<RuntimeData.Snapshot> capture(String sessionId, BooleanSupplier cancelled, Consumer<String> progress);

  record RecipeViews(java.util.List<RecipeViewSlots> rows, java.util.List<String> diagnostics,
                     java.util.List<String> omissions) {
    public RecipeViews(final java.util.List<RecipeViewSlots> rows, final java.util.List<String> diagnostics) {
      this(rows, diagnostics, java.util.List.of());
    }
  }

  default CompletableFuture<RecipeViews> captureRecipeViews(final RuntimeData.Snapshot snapshot,
      final BooleanSupplier cancelled, final Consumer<String> progress) {
    return CompletableFuture.failedFuture(new UnsupportedOperationException("Recipe viewer collection unavailable"));
  }

  default boolean supportsGregTechRefresh() {
    return false;
  }

  default CompletableFuture<RuntimeData.Snapshot> captureGregTech(String sessionId, BooleanSupplier cancelled,
                                                                  Consumer<String> progress) {
    return CompletableFuture.failedFuture(new UnsupportedOperationException("Scoped GTCEu refresh unavailable"));
  }

  default CompletableFuture<String> validateRecipe(final long generation, final String id, final com.google.gson.JsonObject recipe) {
    return CompletableFuture.failedFuture(new UnsupportedOperationException("Recipe validation unavailable"));
  }

  long generation();

  boolean ready();
}
