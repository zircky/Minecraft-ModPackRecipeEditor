package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.ResourceVisual;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.animation.PauseTransition;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.List;
import java.util.function.BiConsumer;

final class IngredientPreviewCarousel extends StackPane {
  private final List<RecipeIngredientPreviewResolver.Candidate> choices;
  private final DiscoveryResult discovery;
  private final TextureResourceService textures;
  private final int size;
  private final BiConsumer<RecipeIngredientPreviewResolver.Candidate, ResourcePreview> onDisplay;
  private final PauseTransition rotation = new PauseTransition(Duration.millis(1250));
  private final java.util.BitSet unavailable = new java.util.BitSet();
  private final javafx.beans.InvalidationListener revision = observable -> {
    unavailable.clear();
    schedule();
  };
  private final javafx.beans.WeakInvalidationListener weakRevision = new javafx.beans.WeakInvalidationListener(revision);
  private ResourcePreview displayed;
  private ResourcePreview pending;
  private int next;
  private int displayedIndex = -1;
  private int request;

  IngredientPreviewCarousel(final List<RecipeIngredientPreviewResolver.Candidate> choices, final DiscoveryResult discovery,
      final TextureResourceService textures, final int size,
      final BiConsumer<RecipeIngredientPreviewResolver.Candidate, ResourcePreview> onDisplay) {
    this.choices = choices;
    this.discovery = discovery;
    this.textures = textures;
    this.size = size;
    this.onDisplay = onDisplay;
    rotation.setOnFinished(event -> nextPreview());
    sceneProperty().addListener((property, oldScene, scene) -> {
      final var revisions = dev.recipeeditor.ui.rendering.InventoryPreviewProvider.shared().revisionProperty();
      if (oldScene != null) revisions.removeListener(weakRevision);
      if (scene != null) {
        unavailable.clear();
        if (choices.size() > 1) revisions.addListener(weakRevision);
        schedule();
      } else {
        rotation.stop();
        if (pending != null) getChildren().remove(pending);
        pending = null;
      }
    });
    nextPreview();
  }

  void missingPreviewText(final String name) {
    if (displayed != null) displayed.missingPreviewText(name);
  }

  void advance() {
    if (getScene() == null || pending != null) return;
    unavailable.clear();
    rotation.stop();
    nextPreview();
  }

  private void nextPreview() {
    int index = -1;
    for (int scanned = 0; scanned < choices.size(); scanned++) {
      final int candidate = next;
      next = (next + 1) % choices.size();
      if (candidate != displayedIndex && !unavailable.get(candidate)) {
        index = candidate;
        break;
      }
    }
    if (index < 0) return;
    final int chosen = index;
    final var choice = choices.get(chosen);
    final boolean initial = displayed == null;
    final int attempt = ++request;
    final var view = new ResourcePreview(choice.entry(), discovery, textures, size, () -> getScene() != null,
        result -> {
          if (initial || pending == null || attempt != request) return;
          final var candidate = pending;
          pending = null;
          if (result.status() == ResourceVisual.Status.READY) {
            displayed = candidate;
            displayedIndex = chosen;
            candidate.setOpacity(1);
            getChildren().setAll(candidate);
            onDisplay.accept(choice, candidate);
          } else {
            unavailable.set(chosen);
            getChildren().remove(candidate);
          }
          schedule();
        }, choice.nbt(), choice.components(), true);
    if (initial) {
      displayed = view;
      displayedIndex = chosen;
      getChildren().add(view);
      onDisplay.accept(choice, view);
    } else {
      pending = view;
      view.setOpacity(0);
      view.setMouseTransparent(true);
      getChildren().add(view);
    }
  }

  private void schedule() {
    if (choices.size() > 1 && pending == null && getScene() != null) rotation.playFromStart();
  }
}
