package dev.recipeeditor.ui;

import dev.recipeeditor.registry.DiscoveryConfidence;
import dev.recipeeditor.registry.RegistryEntry;
import dev.recipeeditor.registry.ResourceVisual;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.application.Platform;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Loads only mounted resource cells, sharing the application's bounded texture worker/cache.
 */
final class ResourcePreview extends StackPane {
  ResourcePreview(final ResourceVisual visual, final Path root, final TextureResourceService textures,
                  final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed) {
    setMinSize(size, size);
    setPrefSize(size, size);
    setMaxSize(size, size);
    final var placeholder = new Label("?");
    getChildren().add(placeholder);
    Tooltip.install(this, new Tooltip(visual.status() + "\n" + visual.explanation()));
    sceneProperty().addListener((observable, oldScene, newScene) -> {
      if (newScene != null) load(visual, root, textures, size, current, completed);
    });
  }

  static Image stillFrame(String encoded) {
    if (encoded == null || encoded.length() != 1368) return null;
    try {
      var bytes = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(encoded));
      if (bytes.remaining() != 1024) return null;
      var image = new javafx.scene.image.WritableImage(16, 16);
      for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
        int abgr = bytes.getInt();
        image.getPixelWriter().setArgb(x, y, (abgr & 0xff00ff00) | ((abgr & 255) << 16) | ((abgr >>> 16) & 255));
      }
      return image;
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }

  private java.util.concurrent.CompletableFuture<?> inventoryTask;
  private java.util.concurrent.CompletableFuture<?> decodeTask;
  private javafx.beans.InvalidationListener inventoryListener;
  private final javafx.beans.property.ReadOnlyStringWrapper displayStatus = new javafx.beans.property.ReadOnlyStringWrapper("NOT_COLLECTED");

  javafx.beans.property.ReadOnlyStringProperty displayStatus() {
    return displayStatus.getReadOnlyProperty();
  }
  private final javafx.beans.property.ReadOnlyObjectWrapper<dev.recipeeditor.companionprotocol.ItemPreviewResponse.LocalizedName> localizedName = new javafx.beans.property.ReadOnlyObjectWrapper<>();

  javafx.beans.property.ReadOnlyObjectProperty<dev.recipeeditor.companionprotocol.ItemPreviewResponse.LocalizedName> localizedName() {
    return localizedName.getReadOnlyProperty();
  }

  void localize(final Label label, final String language, final String suffix) {
    final String fallback = label.getText();
    localizedName.addListener((observable, old, name) -> label.setText(name != null && name.language().equals(language) ? name.displayName() + suffix : fallback));
  }

  ResourcePreview(final RegistryEntry entry, final dev.recipeeditor.recipeengine.DiscoveryResult discovery, final TextureResourceService textures,
                  final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed) {
    this(entry, discovery, textures, size, current, completed, "");
  }

  ResourcePreview(final RegistryEntry entry, final dev.recipeeditor.recipeengine.DiscoveryResult discovery, final TextureResourceService textures,
                  final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed, final String nbt) {
    this(entry, discovery, textures, size, current, completed, nbt, true);
  }

  ResourcePreview(final RegistryEntry entry, final dev.recipeeditor.recipeengine.DiscoveryResult discovery, final TextureResourceService textures,
                  final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed, final String nbt, final boolean allowClient) {
    this(entry, discovery, textures, size, current, completed, nbt, "", allowClient);
  }

  ResourcePreview(final RegistryEntry entry, final dev.recipeeditor.recipeengine.DiscoveryResult discovery, final TextureResourceService textures,
                  final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed,
                  final String nbt, final String components, final boolean allowClient) {
    getProperties().put("inventory.registry.status", entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME ? "REGISTRY_CONFIRMED" : "STATIC_CANDIDATE");
    if (entry.kind() == dev.recipeeditor.registry.ResourceKind.FLUID && entry.metadata().containsKey("stillABGR16")) {
      var frame = stillFrame(entry.metadata().get("stillABGR16"));
      if (frame != null) {
        var view = new ImageView(frame);
        view.setFitWidth(size);
        view.setFitHeight(size);
        view.setSmooth(false);
        getChildren().add(view);
        displayStatus.set("READY");
        return;
      }
    }
    if (entry.kind() == dev.recipeeditor.registry.ResourceKind.CHEMICAL) {
      if (!entry.visual().layers().isEmpty()) {
        getChildren().add(new ResourcePreview(entry.visual(), discovery.selectedRoot(), textures, size, current, completed));
        return;
      }
      // A stable accent distinguishes identities. It is not the chemical's runtime tint.
      var color = javafx.scene.paint.Color.hsb(Math.floorMod(entry.id().hashCode(), 360), .55, .85);
      String tint = entry.metadata().getOrDefault("tintColor", entry.metadata().get("color"));
      if (tint != null && tint.matches("#?([0-9a-fA-F]{6}|[0-9a-fA-F]{8})"))
        color = javafx.scene.paint.Color.web("#" + tint.substring(tint.length() - 6));
      setBackground(new javafx.scene.layout.Background(new javafx.scene.layout.BackgroundFill(
          color.deriveColor(0, 1, .43, 1), new javafx.scene.layout.CornerRadii(8), javafx.geometry.Insets.EMPTY)));
      final var flask = new javafx.scene.shape.SVGPath();
      flask.setContent("M8 2 H16 M10 2 V9 L3 20 Q2 22 5 22 H19 Q22 22 21 20 L14 9 V2 M7 14 H17");
      flask.setStroke(javafx.scene.paint.Color.WHITE);
      flask.setFill(null);
      flask.setStrokeWidth(1.7);
      setPrefSize(size, size);
      setMinSize(size, size);
      setMaxSize(size, size);
      final var category = new ResourceBrowserViewModel(discovery.registry(), discovery.recipes().tagIndex()).chemicalType(entry);
      final var badge = new Label(category.substring(0, 1));
      StackPane.setAlignment(badge, javafx.geometry.Pos.BOTTOM_RIGHT);
      getChildren().addAll(flask, badge);
      Tooltip.install(this, new Tooltip(entry.id() + "\n" + category));
      return;
    }
    final var placeholder = new Label("?");
    final var imageView = view(null, size);
    final var tooltip = new Tooltip();
    Tooltip.install(this, tooltip);
    getStyleClass().add("inventory-preview");
    setMinSize(size, size);
    setPrefSize(size, size);
    setMaxSize(size, size);
    getChildren().add(placeholder);
    final var provider = dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared();
    final Runnable refresh = () -> {
      if (getScene() == null || !current.getAsBoolean()) return;
      if (inventoryTask != null) inventoryTask.cancel(false);
      if (decodeTask != null) decodeTask.cancel(false);
      if (!"PREVIEW_AVAILABLE".equals(getProperties().get("inventory.preview.status"))) {
        getProperties().remove("inventory.preview");
        getProperties().put("inventory.preview.status", "PREVIEW_REQUESTED");
        displayStatus.set("LOADING");
      }
      final var task = provider.previewStack(entry, discovery.registry(), discovery.selectedRoot(), size, nbt, components, allowClient);
      inventoryTask = task;
      task.whenComplete((image, error) -> Platform.runLater(() -> {
        if (inventoryTask != task || getScene() == null || !current.getAsBoolean() || task.isCancelled()) return;
        final byte[] png = image == null ? new byte[0] : image.png();
        final String diagnostic = image == null ? "Inventory preview timed out or was cancelled" : image.source() + ": " + image.diagnostic();
        final var decoding = provider.decodePreview(png, size, entry);
        decodeTask = decoding;
        decoding.whenComplete((decoded, problem) -> Platform.runLater(() -> {
          if (inventoryTask != task || decodeTask != decoding || getScene() == null || !current.getAsBoolean() || decoding.isCancelled())
            return;
          final boolean valid = decoded != null && !decoded.isError();
          getProperties().put("inventory.preview", image);
          localizedName.set(image == null ? null : image.localizedName());
          getProperties().put("inventory.preview.status", valid ? "PREVIEW_AVAILABLE" : "PREVIEW_FAILED");
          imageView.setImage(valid ? decoded : null);
          getChildren().setAll(valid ? imageView : placeholder);
          final String state = !valid ? "PREVIEW_FAILED" : switch (image.source()) {
            case "BASE_ITEM_FALLBACK", "STATIC_UNTINTED_MODEL" -> image.source();
            default -> "READY";
          };
          displayStatus.set(state + " · " + diagnostic);
          tooltip.setText(displayStatus.get());
          completed.accept(new TextureResourceService.Preview(png, valid ? ResourceVisual.Status.READY : ResourceVisual.Status.RENDERING_UNSUPPORTED, diagnostic));
        }));
      }));
    };
    inventoryListener = observable -> refresh.run();
    final var weak = new javafx.beans.WeakInvalidationListener(inventoryListener);
    sceneProperty().addListener((observable, oldScene, newScene) -> {
      if (oldScene != null) provider.revisionProperty().removeListener(weak);
      if (newScene != null) {
        provider.revisionProperty().addListener(weak);
        refresh.run();
      } else {
        if (inventoryTask != null) inventoryTask.cancel(false);
        if (decodeTask != null) decodeTask.cancel(false);
      }
    });
  }

  void missingPreviewText(final String name) {
    if (getChildren().getFirst() instanceof Label placeholder) {
      placeholder.setText(name);
      placeholder.setMaxWidth(getPrefWidth() - 4);
      placeholder.setStyle("-fx-font-size: 10px;");
    }
  }

  private void load(final ResourceVisual visual, final Path root, final TextureResourceService textures,
                    final int size, final BooleanSupplier current, final Consumer<TextureResourceService.Preview> completed) {
    textures.previewAsync(visual, root).thenAccept(preview -> {
      final byte[] bytes = preview.png();
      final var image = bytes.length == 0 ? null : new Image(new ByteArrayInputStream(bytes), size, size, true, false);
      Platform.runLater(() -> {
        if (!current.getAsBoolean()) return;
        Tooltip.install(this, new Tooltip(preview.status() + "\n" + preview.explanation()));
        if (image != null && !image.isError()) getChildren().setAll(view(image, size));
        completed.accept(preview);
      });
    });
  }

  private ImageView view(final Image image, final int size) {
    final var node = new ImageView(image);
    node.setFitWidth(size);
    node.setFitHeight(size);
    node.setPreserveRatio(true);
    node.setSmooth(false);
    return node;
  }
}
