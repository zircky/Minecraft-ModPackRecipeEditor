package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeSlotContent;
import dev.recipeeditor.recipeengine.RecipeSlotState;

import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.registry.ResourceKind;
import dev.recipeeditor.registry.TextureResourceService;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;

import java.util.Locale;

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
    this(content, discovery, textures, size, language, tagKind, false);
  }

  RecipeSlotView(final RecipeSlotContent content, final DiscoveryResult discovery, final TextureResourceService textures, final double size,
                 final String language, final ResourceKind tagKind, final boolean perTick) {
    setUserData(content);
    if (size < 24 || size > 144) throw new IllegalArgumentException("Slot size must be 24..144");
    getStyleClass().add("minecraft-recipe-slot");
    setMinSize(size, size);
    setPrefSize(size, size);
    setMaxSize(size, size);
    setMnemonicParsing(false);
    final var graphic = new StackPane();
    graphic.setMinSize(size - 8, size - 8);
    final var selection = new RecipeIngredientPreviewResolver().resolve(content, discovery, tagKind);
    final var candidates = selection.candidates();
    final boolean tag = content.kind() == RecipeSlotContent.Kind.TAG;
    final boolean multiple = content.kind() == RecipeSlotContent.Kind.ALTERNATIVES;
    final boolean difference = content.kind() == RecipeSlotContent.Kind.DIFFERENCE;
    final boolean intersection = content.kind() == RecipeSlotContent.Kind.INTERSECTION;
    final boolean predicate = difference || intersection;
    baseState = content.state() == RecipeSlotState.FILLED && candidates.isEmpty() ? RecipeSlotState.UNKNOWN : content.state();
    final var names = new ResourceBrowserViewModel(discovery.registry());
    final String heading = tag ? "Tag #" + content.id() : difference ? "Ingredient difference" :
        intersection ? "Ingredient intersection" :
        candidates.isEmpty() ? content.kind().name() : names.displayName(candidates.getFirst().entry(), language);
    final var details = new StringBuilder(heading).append("\nAmount: ").append(content.amount());
    if (tagKind == ResourceKind.FLUID) details.append(perTick ? " mB/t" : " mB");
    if (perTick) details.append("\nPer tick: Yes");
    details.append("\nIngredient type: ").append(tag && tagKind == ResourceKind.FLUID ? "FLUID TAG" : content.kind());
    if (tag) details.append("\nTag ID: ").append(content.id());
    else if (content.id() != null) details.append("\nResource ID: ").append(content.id());
    if (!content.nbt().isBlank()) details.append("\nNBT: ").append(variantSummary(content.nbt()));
    if (!content.components().isBlank()) details.append("\nData components: ").append(variantSummary(content.components()));
    if (difference) details.append("\nBase: ").append(ingredientId(content.alternatives().getFirst()))
        .append("\nExcluded: ").append(ingredientId(content.alternatives().getLast()));
    if (intersection) content.alternatives().forEach(child -> details.append("\nRequired: ").append(ingredientId(child)));
    if (tag || predicate || multiple) {
      details.append("\nAccepted indexed members: ").append(candidates.size());
      if (!selection.resolved()) details.append("\nTag or ingredient could not be fully resolved");
      else if (candidates.isEmpty()) details.append("\nNo indexed members");
      if (!candidates.isEmpty()) details.append("\n").append(candidates.stream().limit(16)
          .map(candidate -> candidate.entry().id().toString()).collect(java.util.stream.Collectors.joining(", ")))
          .append(candidates.size() > 16 ? ", …" : "");
    }
    final String description = details.toString();
    final String clearHint = "ru_ru".equals(language) ? "\nПКМ: очистить слот" : "\nRight-click to clear slot";
    getProperties().put("clearHint", clearHint);
    setTooltip(new Tooltip(description));
    if (!candidates.isEmpty()) {
      final int iconSize = perTick ? (int) Math.max(16, size - 28) : (int) size - 8;
      final var carousel = new IngredientPreviewCarousel(candidates, discovery, textures, iconSize,
          (candidate, image) -> bindPreviewTooltip(description + "\nDisplayed item: " +
              names.displayName(candidate.entry(), language) + "\nDisplayed item ID: " + candidate.entry().id() +
              "\n" + names.source(candidate.entry()) + "\n" + candidate.entry().confidence(), image));
      graphic.getChildren().add(carousel);
      if (candidates.size() > 1) {
        final var next = new MenuItem("Next ingredient preview");
        next.setOnAction(event -> carousel.advance());
        setContextMenu(new ContextMenu(next));
      }
    } else if (content.kind() != RecipeSlotContent.Kind.EMPTY)
      graphic.getChildren().add(new Label(content.kind() == RecipeSlotContent.Kind.CHEMICAL ? "C" : "?"));
    if (content.amount() > 1) {
      final var quantity = new Label(Long.toString(content.amount()));
      quantity.getStyleClass().add("slot-quantity");
      StackPane.setAlignment(quantity, Pos.BOTTOM_RIGHT);
      graphic.getChildren().add(quantity);
    }
    if (perTick || tag || predicate || multiple) {
      final var badge = new Label(((multiple ? "◇" : tag || predicate ? "#" : "") + (perTick ? " T" : "")).strip());
      if (perTick) badge.getStyleClass().add("slot-quantity");
      badge.setMouseTransparent(true);
      StackPane.setAlignment(badge, Pos.TOP_LEFT);
      graphic.getChildren().add(badge);
    }
    setGraphic(graphic);
    selectedProperty().addListener((o, a, b) -> refreshState());
    disabledProperty().addListener((o, a, b) -> refreshState());
    refreshState();
  }

  private String ingredientId(final RecipeSlotContent content) {
    return content.id() == null ? content.kind().name() :
        (content.kind() == RecipeSlotContent.Kind.TAG ? "#" : "") + content.id();
  }

  private void bindPreviewTooltip(final String details, final ResourcePreview preview) {
    previewDetails.set(details + getProperties().getOrDefault("clearSuffix", ""));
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

  void missingPreviewText(final ResourceLocation reference) {
    final var path = reference.path();
    final var name = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ');
    if (getGraphic() instanceof StackPane graphic) {
      for (final var node : graphic.getChildren()) {
        if (node instanceof IngredientPreviewCarousel carousel) carousel.missingPreviewText(name);
        else if (node instanceof Label label && "?".equals(label.getText())) {
          label.setText(name);
          label.setMaxWidth(getPrefWidth() - 12);
          label.setStyle("-fx-font-size: 10px;");
        }
      }
    }
  }

  void emptyAvailable() {
    if (getGraphic() instanceof StackPane graphic) {
      final var add = new Label("+");
      add.setMouseTransparent(true);
      graphic.getChildren().add(add);
    }
    describeTooltip("", "\nClick to add an ingredient");
  }

  void showChance(final String chance, final double size) {
    showChance(chance, size, false);
  }

  void showChance(final String chance, final double size, final boolean input) {
    if (!chance.equals("100%")) showPercentage(chance, size, input);
  }

  void showPercentage(final String chance, final double size, final boolean input) {
    if (chance.isBlank() || !(getGraphic() instanceof StackPane graphic)) return;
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
      final var hint = getProperties().get("clearHint").toString();
      getProperties().put("clearSuffix", hint);
      describeTooltip("", hint);
      final var action = new MenuItem("Clear slot");
      action.setOnAction(event -> clear.run());
      if (getContextMenu() == null) setContextMenu(new ContextMenu());
      getContextMenu().getItems().add(action);
    }
  }

  private String variantSummary(final String data) {
    return data.length() > 240 ? data.substring(0, 240) + "… (full value in Raw JSON)" : data;
  }
}
