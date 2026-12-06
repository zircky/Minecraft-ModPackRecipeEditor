package dev.recipeeditor.neoforge;

import dev.recipeeditor.companionprotocol.ItemPreviewRequest;
import dev.recipeeditor.companionprotocol.ItemPreviewResponse;
import dev.recipeeditor.companionserver.ItemPreviewProvider;
import net.neoforged.fml.loading.FMLEnvironment;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Dedicated-server-safe holder for client capabilities that become available after setup.
 */
final class ClientRuntimeBridge implements ItemPreviewProvider {
  private static final ClientRuntimeBridge INSTANCE = new ClientRuntimeBridge();
  private volatile ItemPreviewProvider previews;
  private volatile Supplier<CompletableFuture<Map<String, Map<String, String>>>> names =
      () -> CompletableFuture.completedFuture(Map.of());
  private volatile Supplier<List<String>> viewerSources = List::of;
  private volatile java.util.function.BiFunction<RecipeViewerCapture.Query, BooleanSupplier,
      CompletableFuture<RecipeViewerCapture.Result>> viewers =
      (query, cancelled) -> CompletableFuture.completedFuture(RecipeViewerCapture.Result.EMPTY);

  static ItemPreviewProvider previews() {
    return INSTANCE;
  }

  static CompletableFuture<Map<String, Map<String, String>>> names() {
    return INSTANCE.names.get();
  }

  static void install(final ItemPreviewProvider previews,
                      final Supplier<CompletableFuture<Map<String, Map<String, String>>>> names) {
    INSTANCE.names = names;
    INSTANCE.previews = previews;
  }

  static void installViewers() {
    INSTANCE.viewers = RecipeViewerCapture::capture;
    INSTANCE.viewerSources = RecipeViewerCapture::available;
  }

  static List<String> viewerSources() {
    return INSTANCE.viewerSources.get();
  }

  static CompletableFuture<RecipeViewerCapture.Result> viewerSlots(final RecipeViewerCapture.Query query,
                                                                    final BooleanSupplier cancelled) {
    return INSTANCE.viewers.apply(query, cancelled);
  }

  @Override
  public boolean available() {
    return previews != null && previews.available();
  }

  @Override
  public boolean localizedNames() {
    return previews != null && previews.localizedNames();
  }

  @Override
  public boolean componentVariants() {
    return previews != null && previews.componentVariants();
  }

  @Override
  public String rendererState() {
    if (!FMLEnvironment.dist.isClient()) return "DEDICATED_SERVER";
    return previews == null ? "CLIENT_MODULE_PENDING" : previews.rendererState();
  }

  @Override
  public String clientLanguage() {
    return previews == null ? "" : previews.clientLanguage();
  }

  @Override
  public String context() {
    return previews == null ? "" : previews.context();
  }

  @Override
  public CompletableFuture<List<ItemPreviewResponse>> capture(final List<ItemPreviewRequest> items,
                                                              final BooleanSupplier cancelled) {
    if (previews == null) return CompletableFuture.failedFuture(new IllegalStateException(rendererState()));
    return previews.capture(items, cancelled);
  }
}
