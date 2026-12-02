package dev.recipeeditor.forge;

import dev.recipeeditor.companionserver.ItemPreviewProvider;
import dev.recipeeditor.companionprotocol.*;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * No client class reference in this dedicated-server-safe bridge.
 */
public final class RuntimeItemPreviews {
  private static volatile ItemPreviewProvider delegate;
  private static volatile boolean failed;

  private RuntimeItemPreviews() {
  }

  public static void install(final ItemPreviewProvider provider) {
    delegate = Objects.requireNonNull(provider);
  }

  public static void failed() {
    failed = true;
  }

  public static ItemPreviewProvider bridge() {
    return new ItemPreviewProvider() {
      public boolean available() {
        final var provider = delegate;
        return provider != null && provider.available();
      }

      public String rendererState() {
        if (!net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) return "DEDICATED_SERVER";
        if (failed) return "INITIALIZATION_FAILED";
        final var provider = delegate;
        return provider == null ? "CLIENT_MODULE_PENDING" : provider.rendererState();
      }

      public boolean localizedNames() {
        final var provider = delegate;
        return provider != null && provider.localizedNames();
      }

      public String clientLanguage() {
        final var provider = delegate;
        return provider == null ? "" : provider.clientLanguage();
      }

      public String context() {
        final var provider = delegate;
        return provider == null ? "" : provider.context();
      }

      public CompletableFuture<List<ItemPreviewResponse>> capture(final List<ItemPreviewRequest> items, final BooleanSupplier cancelled) {
        final var provider = delegate;
        return provider == null ? CompletableFuture.failedFuture(new IllegalStateException(rendererState())) : provider.capture(items, cancelled);
      }
    };
  }
}
