package dev.recipeeditor.ui;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.RegistryEntry;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Shared read-only/editable slot, 36px by default; texture I/O stays in TextureResourceService.
 */
public final class RecipeSlotView extends ToggleButton {
  private final RecipeSlotState baseState;
  private final javafx.beans.property.SimpleStringProperty previewDetails = new javafx.beans.property.SimpleStringProperty();

  public RecipeSlotView(final RecipeSlotContent content, final DiscoveryResult discovery, final TextureResourceService textures) {
    this(content, discovery, textures, 36);
  }

  public RecipeSlotView(final RecipeSlotContent content, final DiscoveryResult discovery, final TextureResourceService textures, final double size) {
    this(content, discovery, textures, size, Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us");
  }

  public RecipeSlotView(final RecipeSlotContent content, final DiscoveryResult discovery, final TextureResourceService textures, final double size, final String language) {
    this(content, discovery, textures, size, language, ResourceKind.ITEM);
  }

  RecipeSlotView(final RecipeSlotContent content, final DiscoveryResult discovery, final TextureResourceService textures, final double size,
                 final String language, final ResourceKind tagKind) {
    setUserData(content);
    if (size < 24 || size > 144) throw new IllegalArgumentException("Slot size must be 24..144");
    getStyleClass().add("minecraft-recipe-slot");
    setMinSize(size, size);
    setPrefSize(size, size);
    setMaxSize(size, size);
    setMnemonicParsing(false);
    final var graphic = new StackPane();
    graphic.setMinSize(size - 8, size - 8);
    RecipeSlotContent sample = content;
    if (content.kind() == RecipeSlotContent.Kind.ALTERNATIVES && !content.alternatives().isEmpty())
      sample = content.alternatives().getFirst();
    final var kind = sample.kind() == RecipeSlotContent.Kind.FLUID ? ResourceKind.FLUID : sample.kind() == RecipeSlotContent.Kind.BLOCK ? ResourceKind.BLOCK : ResourceKind.ITEM;
    final var entries = sample.id() == null || sample.kind() == RecipeSlotContent.Kind.CHEMICAL ? List.<RegistryEntry>of() : discovery.registry().find(sample.id()).stream().filter(entry -> entry.kind() == kind).toList();
    final Optional<RegistryEntry> entry;
    if (sample.kind() == RecipeSlotContent.Kind.TAG) {
      final var members = discovery.recipes().tagIndex().members(tagKind, sample.id());
      final var tagId = sample.id();
      entry = members.stream().sorted(Comparator.comparingInt((dev.recipeeditor.core.ResourceLocation id) -> {
            if (id.equals(tagId)) return 0;
            if (id.namespace().equals("minecraft")) return id.path().equals(tagId.path()) ? 1 : 2;
            return 3;
          }).thenComparing(id -> id))
          .flatMap(id -> discovery.registry().find(id).stream()).filter(value -> value.kind() == tagKind).findFirst();
    } else entry = entries.stream().findFirst();
    baseState = content.state() == RecipeSlotState.FILLED && entry.isEmpty() && content.kind() != RecipeSlotContent.Kind.TAG && content.kind() != RecipeSlotContent.Kind.ALTERNATIVES ? RecipeSlotState.UNKNOWN : content.state();
    String name = content.kind().name();
    ResourcePreview image = null;
    if (entry.isPresent()) {
      name = content.kind() == RecipeSlotContent.Kind.TAG ? "Tag #" + content.id() : new ResourceBrowserViewModel(discovery.registry()).displayName(entry.get(), language);
      image = new ResourcePreview(entry.get(), discovery, textures, (int) size - 8, () -> getScene() != null,
          preview -> {
          }, sample.nbt(), sample.components(), true);
      graphic.getChildren().add(image);
    } else if (content.kind() != RecipeSlotContent.Kind.EMPTY)
      graphic.getChildren().add(new Label(content.kind() == RecipeSlotContent.Kind.TAG ? "#" : content.kind() == RecipeSlotContent.Kind.CHEMICAL ? "C" : "?"));
    if (content.amount() > 1) {
      final var quantity = new Label(Long.toString(content.amount()));
      quantity.getStyleClass().add("slot-quantity");
      StackPane.setAlignment(quantity, Pos.BOTTOM_RIGHT);
      graphic.getChildren().add(quantity);
    }
    if (content.kind() == RecipeSlotContent.Kind.ALTERNATIVES) {
      final var badge = new Label("◇");
      StackPane.setAlignment(badge, Pos.TOP_LEFT);
      graphic.getChildren().add(badge);
    }
    if (content.kind() == RecipeSlotContent.Kind.TAG && entry.isPresent()) {
      final var badge = new Label("#");
      StackPane.setAlignment(badge, Pos.TOP_LEFT);
      graphic.getChildren().add(badge);
    }
    setGraphic(graphic);
    final var tooltip = new StringBuilder(name).append(content.id() == null || name.equals(content.id().toString()) ? "" : "\n" + content.id()).append("\nAmount: ").append(content.amount());
    if (tagKind == ResourceKind.FLUID) tooltip.append(" mB");
    tooltip.append("\nIngredient type: ").append(content.kind());
    entry.ifPresent(value -> tooltip.append("\n").append(new ResourceBrowserViewModel(discovery.registry()).source(value)).append("\n").append(value.confidence()));
    if (content.kind() == RecipeSlotContent.Kind.TAG) {
      entry.ifPresent(value -> tooltip.append("\nPreview variant (indexed member): ").append(value.id()));
      final var members = discovery.recipes().tagIndex().members(tagKind, content.id());
      final long available = members.stream().filter(id -> discovery.registry().find(id).stream().anyMatch(value -> value.kind() == tagKind)).count();
      tooltip.append("\nIndexed variants: ").append(available).append(available == 0 ? "; unresolved tag" : "; registration confidence depends on index");
    }
    if (content.kind() == RecipeSlotContent.Kind.ALTERNATIVES)
      tooltip.append("\nAlternatives: ").append(content.alternatives());
    setTooltip(new Tooltip(tooltip.toString()));
    if (image != null) bindPreviewTooltip(tooltip.toString(), image);
    selectedProperty().addListener((o, a, b) -> refreshState());
    disabledProperty().addListener((o, a, b) -> refreshState());
    refreshState();
    if (content.kind() == RecipeSlotContent.Kind.TAG && entry.isPresent()) {
      final var variants = discovery.recipes().tagIndex().members(tagKind, content.id()).stream().sorted()
          .flatMap(id -> discovery.registry().find(id).stream()).filter(value -> value.kind() == tagKind).toList();
      if (variants.size() > 1) {
        final var next = new MenuItem("Next tag preview");
        final int[] selected = {variants.indexOf(entry.get())};
        final var names = new ResourceBrowserViewModel(discovery.registry());
        next.setOnAction(event -> {
          selected[0] = (selected[0] + 1) % variants.size();
          final var value = variants.get(selected[0]);
          final var replacement = new ResourcePreview(value, discovery, textures, (int) size - 8, () -> getScene() != null, preview -> {
          });
          graphic.getChildren().set(0, replacement);
          bindPreviewTooltip("Tag #" + content.id() + "\n" + names.displayName(value, language) + "\n" + value.id()
              + " · " + (selected[0] + 1) + "/" + variants.size(), replacement);
        });
        setContextMenu(new ContextMenu(next));
      }
    }
  }

  private void bindPreviewTooltip(final String details, final ResourcePreview preview) {
    previewDetails.set(details);
    getTooltip().textProperty().bind(javafx.beans.binding.Bindings.concat(previewDetails, "\nPreview: ", preview.displayStatus()));
  }

  void describeTooltip(final String prefix, final String suffix) {
    if (getTooltip().textProperty().isBound())
      previewDetails.set(prefix + previewDetails.get() + suffix);
    else getTooltip().setText(prefix + getTooltip().getText() + suffix);
  }

  public RecipeSlotState slotState() {
    return isDisabled() ? RecipeSlotState.DISABLED : isSelected() ? RecipeSlotState.SELECTED : baseState;
  }

  void showChance(final String chance, final double size) {
    showChance(chance, size, false);
  }

  void showChance(final String chance, final double size, final boolean input) {
    if (chance.isBlank() || chance.equals("100%") || !(getGraphic() instanceof StackPane graphic)) return;
    final var label = new Text(chance);
    label.getStyleClass().add("recipe-chance-overlay");
    if (input) label.getStyleClass().add("recipe-consumption-overlay");
    label.setFont(javafx.scene.text.Font.font(getFont().getFamily(), javafx.scene.text.FontWeight.BOLD, Math.clamp(size * .19, 7, 15)));
    label.setMouseTransparent(true);
    StackPane.setAlignment(label, Pos.TOP_RIGHT);
    graphic.getChildren().add(label);
  }

  private void refreshState() {
    for (final var state : RecipeSlotState.values())
      pseudoClassStateChanged(PseudoClass.getPseudoClass(state.name().toLowerCase(Locale.ROOT)), slotState() == state);
  }

  public void editable(final Runnable edit, final Runnable clear) {
    setOnAction(edit == null ? null : event -> edit.run());
    if (clear != null) {
      final var action = new MenuItem("Clear slot");
      action.setOnAction(event -> clear.run());
      if (getContextMenu() == null) setContextMenu(new ContextMenu());
      getContextMenu().getItems().add(action);
    }
  }
}
