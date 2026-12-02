package dev.recipeeditor.ui;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.integrations.gregtech.GregTechSlotChance;
import dev.recipeeditor.recipeengine.DiscoveryResult;
import dev.recipeeditor.recipeengine.editor.RecipeFormService;
import dev.recipeeditor.registry.*;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Resource evidence picker; Vanilla inputs have one item per occupied slot, not a made-up count field.
 */
public final class IngredientPicker extends Dialog<IngredientPicker.Selection> {
  public record Selection(ResourceLocation id, boolean tag, int amount, String json, GregTechSlotChance chance) {
  }

  public IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount) {
    this(owner, result, kind, allowTag, allowAmount, "");
  }

  public IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount, final String initialJson) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, Locale.getDefault().getLanguage().equals("ru") ? "ru_ru" : "en_us");
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag, final boolean allowAmount, final String initialJson, final String language) {
    this(owner, result, kind, allowTag, allowAmount, initialJson, language, null);
  }

  IngredientPicker(final Window owner, final DiscoveryResult result, final ResourceKind kind, final boolean allowTag,
                   final boolean allowAmount, final String initialJson, final String language, final GregTechSlotChance chance) {
    initOwner(owner);
    new UiTheme().apply(getDialogPane());
    setTitle(chance != null && !chance.input() ? (kind == ResourceKind.FLUID ? "Pick fluid result" : "Pick result")
        : kind == ResourceKind.FLUID ? "Pick fluid reference" : "Pick ingredient");
    setResizable(true);
    final var search = new TextField();
    search.setPromptText("Search name / ID");
    search.setId("ingredient-search");
    final var mods = new ComboBox<String>();
    mods.setAccessibleText("Installed mod filter");
    mods.getItems().add("All mods");
    mods.getItems().addAll(result.installedMods().filterIds());
    new ModFilterCells().install(mods, result.installedMods(), () -> true);
    mods.getSelectionModel().selectFirst();
    final var textures = new TextureResourceService();
    final var resourceNames = new ResourceBrowserViewModel(result.registry());
    addEventHandler(javafx.scene.control.DialogEvent.DIALOG_HIDDEN, event -> textures.close());
    final var id = new TextField();
    id.setPromptText("namespace:path");
    id.setId("ingredient-id");
    final var knownTags = new ComboBox<String>();
    knownTags.setPromptText("Known tags");
    knownTags.setDisable(!allowTag);
    result.recipes().tagIndex().definitions().stream().filter(value -> value.kind() == kind).map(value -> value.id().toString()).distinct().sorted().forEach(knownTags.getItems()::add);
    final String exactMode = kind == ResourceKind.FLUID ? "Exact Fluid" : "Exact Item";
    final var mode = new ComboBox<String>();
    mode.getItems().add(exactMode);
    if (allowTag) mode.getItems().add("Tag");
    mode.getSelectionModel().selectFirst();
    final var tag = new CheckBox();
    tag.selectedProperty().bind(mode.valueProperty().isEqualTo("Tag"));
    final var variants = new FlowPane(6, 6);
    variants.setPrefWrapLength(500);
    final var suggestions = new ComboBox<String>();
    suggestions.setPromptText("Tags containing this item");
    suggestions.setDisable(!allowTag);
    final var amount = new Spinner<Integer>(1, 1000000, 1);
    amount.setEditable(true);
    amount.setDisable(!allowAmount);
    final var selection = new IngredientSelectionModel(initialJson);
    final var choices = new ListView<String>(FXCollections.observableArrayList(selection.choices()));
    choices.setPrefHeight(85);
    final boolean[] changed = {false};
    final boolean[] loading = {false};
    final var applyChoice = new Button("Replace selected alternative");
    applyChoice.setDisable(!allowTag);
    final var removeChoice = new Button("Remove selected alternative");
    removeChoice.setDisable(!allowTag);
    final var addChoice = new Button("Add current ID as an alternative");
    addChoice.setDisable(!allowTag);
    final var error = new Label();
    error.getStyleClass().add("validation-error");
    final var chanceControls = chance == null ? null : new ChanceControls(chance);
    final String amountLabel = kind == ResourceKind.FLUID ? "Amount (mB)" : "Amount";
    final var heading = new HBox(6, search);
    HBox.setHgrow(search, Priority.ALWAYS);
    final var clear = new Button("×");
    clear.setAccessibleText("Clear search");
    clear.setTooltip(new Tooltip("Clear search"));
    clear.setOnAction(event -> {
      search.clear();
      search.requestFocus();
    });
    mods.setPrefWidth(138);
    final var preferences = java.util.prefs.Preferences.userNodeForPackage(IngredientPicker.class);
    final var displayMode = new ComboBox<String>(FXCollections.observableArrayList("Icons", "Names"));
    displayMode.setValue(preferences.getBoolean("ingredientGridNames", false) ? "Names" : "Icons");
    displayMode.setAccessibleText("Resource display mode");
    heading.getChildren().addAll(clear, mods, displayMode);
    final var details = new HBox(8);
    details.getStyleClass().add("ingredient-selection-details");
    final var fields = new VBox(6);
    if (chanceControls != null) fields.getChildren().add(chanceControls);
    final var identity = new VBox(4, new Label("Resource location"), id);
    HBox.setHgrow(identity, Priority.ALWAYS);
    final var spec = new HBox(8, new VBox(4, new Label("Ingredient mode"), mode), identity);
    if (allowAmount) {
      amount.setPrefWidth(106);
      spec.getChildren().add(new VBox(4, new Label(amountLabel), amount));
    }
    fields.getChildren().add(spec);
    if (allowTag)
      fields.getChildren().addAll(knownTags, suggestions, variants, choices, new HBox(8, applyChoice, addChoice, removeChoice));
    final var fieldScroll = new ScrollPane(fields);
    fieldScroll.setFitToWidth(true);
    fieldScroll.setPrefViewportHeight(chanceControls == null ? 120 : 182);
    final var catalog = new IngredientGrid(entry -> resourceTile(entry, result, textures, resourceNames, language,
        id, tag, choices, displayMode.getValue().equals("Names")), entry -> {
      id.setText(entry.id().toString());
      mode.setValue(exactMode);
    });
    catalog.named(displayMode.getValue().equals("Names"));
    displayMode.valueProperty().addListener((o, a, b) -> {
      preferences.putBoolean("ingredientGridNames", "Names".equals(b));
      catalog.named("Names".equals(b));
    });
    final var box = new VBox(7, heading, catalog, details, fieldScroll, error);
    box.setPadding(new Insets(10));
    VBox.setVgrow(catalog, Priority.ALWAYS);
    getDialogPane().setPrefSize(650, chanceControls == null ? 590 : 655);
    getDialogPane().getStyleClass().add("ingredient-picker");
    error.setWrapText(true);
    error.visibleProperty().bind(error.textProperty().isNotEmpty());
    error.managedProperty().bind(error.visibleProperty());
    getDialogPane().setContent(box);
    getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
    final var resourceSearch = new RegistrySearchService(result.registry());
    final var all = result.registry().entries(kind).stream().filter(entry -> !isAir(entry.id())).toList();
    final var searchDelay = new javafx.animation.PauseTransition(javafx.util.Duration.millis(100));
    final var searchWorker = java.util.concurrent.Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
    final var pending = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
    final var searchRevision = new java.util.concurrent.atomic.AtomicLong();
    final Runnable filter = () -> {
      final String mod = mods.getSelectionModel().getSelectedIndex() <= 0 ? "" : mods.getValue();
      final String query = search.getText();
      final long revision = searchRevision.incrementAndGet();
      final var previous = pending.getAndSet(null);
      if (previous != null) previous.cancel(true);
      if (query.isBlank() && mod.isEmpty()) {
        catalog.entries(all, tag.isSelected() ? "" : id.getText());
        catalog.setDisable(false);
        return;
      }
      final java.util.function.Supplier<List<RegistryEntry>> matches = () -> resourceSearch.search(kind, query, mod)
          .stream().filter(entry -> !isAir(entry.id())).toList();
      if (all.size() < 1000) {
        catalog.entries(matches.get(), tag.isSelected() ? "" : id.getText());
      } else pending.set(searchWorker.submit(() -> {
        final var filtered = matches.get();
        javafx.application.Platform.runLater(() -> {
          if (revision == searchRevision.get()) {
            catalog.entries(filtered, tag.isSelected() ? "" : id.getText());
            catalog.setDisable(false);
          }
        });
      }));
    };
    searchDelay.setOnFinished(event -> filter.run());
    addEventHandler(DialogEvent.DIALOG_HIDDEN, event -> {
      searchDelay.stop();
      searchRevision.incrementAndGet();
      searchWorker.shutdownNow();
    });
    knownTags.setOnAction(e -> {
      if (knownTags.getValue() != null) {
        id.setText(knownTags.getValue());
        mode.setValue("Tag");
      }
    });
    final Runnable refreshChoices = () -> choices.getItems().setAll(selection.choices());
    final java.util.function.Supplier<String> current = () -> {
      final var chosen = ResourceLocation.parse(id.getText());
      if (!tag.isSelected()) requireSelectable(result, kind, chosen);
      return new RecipeFormService().ingredient(chosen, tag.isSelected());
    };
    final Runnable preview = () -> {
      variants.getChildren().clear();
      suggestions.getItems().clear();
      details.getChildren().clear();
      try {
        final var selectedIngredient = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
        if (id.getText().isBlank() && selectedIngredient.kind() == RecipeSlotContent.Kind.DIFFERENCE) {
          details.getChildren().add(new Label("Current ingredient · NeoForge difference"));
          variants.getChildren().add(new RecipeSlotView(selectedIngredient, result, textures, 40, language, kind));
          return;
        }
        final var location = ResourceLocation.parse(id.getText());
        if (tag.isSelected()) {
          details.getChildren().add(new Label("#" + location));
          final var content = RecipeSlotContent.parse(new RecipeFormService().ingredient(location, true));
          final var indexed = new RecipeIngredientPreviewResolver().resolve(content, result, kind);
          variants.getChildren().add(new Label(indexed.resolved()
              ? "Accepted indexed members: " + indexed.candidates().size() : "Tag missing from this index"));
          variants.getChildren().add(new RecipeSlotView(content, result, textures, 40, language, kind));
          final var members = new Label(indexed.candidates().stream().limit(16)
              .map(candidate -> candidate.entry().id().toString()).collect(java.util.stream.Collectors.joining("\n")));
          if (indexed.candidates().size() > 16) members.setText(members.getText() + "\n…");
          variants.getChildren().add(members);
        } else {
          if (allowTag) result.recipes().tagIndex().containing(kind, location).stream().sorted()
              .map(Object::toString).forEach(suggestions.getItems()::add);
          final var variant = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
          result.registry().find(location).stream().filter(entry -> entry.kind() == kind).findFirst().ifPresent(entry -> {
            final String nbt = entry.id().equals(variant.id()) ? variant.nbt() : "";
            final var picture = new ResourcePreview(entry, result, textures, 36, () -> details.getScene() != null, value -> {
            }, nbt);
            final var name = new Label(resourceNames.displayName(entry, language));
            picture.localize(name, language, "");
            final var description = new Label(entry.id() + " · " + resourceNames.source(entry));
            description.setTooltip(new Tooltip(resourceNames.tooltip(entry, language) + (nbt.isBlank() ? "" : "\n" + nbt)));
            details.getChildren().addAll(picture, new VBox(3, name, description));
          });
        }
      } catch (IllegalArgumentException invalid) {
        variants.getChildren().add(new Label("Select a valid item or tag ID"));
      }
    };
    id.textProperty().addListener((o, a, b) -> {
      if (!loading[0]) changed[0] = true;
      preview.run();
    });
    mode.valueProperty().addListener((o, a, b) -> {
      if (!loading[0]) changed[0] = true;
      preview.run();
    });
    suggestions.setOnAction(event -> {
      if (suggestions.getValue() != null) {
        final String value = suggestions.getValue();
        mode.setValue("Tag");
        id.setText(value);
      }
    });
    choices.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
      if (b == null) return;
      loading[0] = true;
      try {
        final var content = pickerContent(b);
        id.setText(content.id() == null ? "" : content.id().toString());
        mode.setValue(content.kind() == RecipeSlotContent.Kind.TAG ? "Tag" : exactMode);
        if (content.kind() == RecipeSlotContent.Kind.TAG) knownTags.setValue(id.getText());
        if (allowAmount && content.amount() > 0 && content.amount() <= 1000000)
          amount.getValueFactory().setValue((int) content.amount());
        changed[0] = false;
      } finally {
        loading[0] = false;
      }
      preview.run();
    });
    addChoice.setOnAction(event -> {
      try {
        selection.add(current.get());
        refreshChoices.run();
        choices.getSelectionModel().selectLast();
        changed[0] = false;
        error.setText("");
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
      }
    });
    applyChoice.setOnAction(event -> {
      try {
        final int index = choices.getSelectionModel().getSelectedIndex();
        selection.replace(index, current.get());
        refreshChoices.run();
        choices.getSelectionModel().select(Math.max(0, index));
        changed[0] = false;
        error.setText("");
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
      }
    });
    removeChoice.setOnAction(event -> {
      final int index = choices.getSelectionModel().getSelectedIndex();
      if (index >= 0) {
        selection.remove(index);
        refreshChoices.run();
        choices.getSelectionModel().selectFirst();
        if (choices.getItems().isEmpty()) id.clear();
        changed[0] = false;
      }
    });
    if (!choices.getItems().isEmpty()) choices.getSelectionModel().selectFirst();
    if (!tag.isSelected() && !id.getText().isBlank()) search.setText(ResourceLocation.parse(id.getText()).path());
    final Runnable refreshSearch = () -> {
      if (all.size() < 1000) filter.run();
      else {
        searchRevision.incrementAndGet();
        catalog.setDisable(true);
        searchDelay.playFromStart();
      }
    };
    search.textProperty().addListener((o, a, b) -> refreshSearch.run());
    mods.valueProperty().addListener((o, a, b) -> refreshSearch.run());
    filter.run();
    final var ok = getDialogPane().lookupButton(ButtonType.OK);
    ok.getStyleClass().add("ingredient-picker-confirm");
    addEventHandler(DialogEvent.DIALOG_SHOWN, event -> javafx.application.Platform.runLater(() -> {
      search.requestFocus();
      search.selectAll();
    }));
    getDialogPane().addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, event -> {
      if (event.getCode() == javafx.scene.input.KeyCode.F && event.isControlDown()) {
        search.requestFocus();
        search.selectAll();
        event.consume();
      } else if (event.getCode() == javafx.scene.input.KeyCode.ENTER
          && (event.getTarget() == search || event.getTarget() == catalog)) {
        if (catalog.selectedInResults(id.getText()) && !ok.isDisabled()
            && !catalog.isDisabled()) ((Button) ok).fire();
        event.consume();
      }
    });
    ok.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(() -> {
      try {
        final var location = ResourceLocation.parse(id.getText());
        if (!tag.isSelected()) requireSelectable(result, kind, location);
        return false;
      } catch (IllegalArgumentException invalid) {
        return true;
      }
    }, id.textProperty(), tag.selectedProperty()));
    getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
      try {
        if (chanceControls != null) chanceControls.edited();
        if (changed[0] || selection.choices().isEmpty())
          selection.replace(choices.getSelectionModel().getSelectedIndex(), current.get());
        selection.json();
        final int value = Integer.parseInt(amount.getEditor().getText());
        if (value < 1 || value > 1000000) throw new IllegalArgumentException("Amount must be 1..1000000");
        amount.getValueFactory().setValue(value);
        if (!allowTag) ResourceLocation.parse(id.getText());
      } catch (RuntimeException invalid) {
        error.setText(invalid.getMessage());
        event.consume();
      }
    });
    setResultConverter(button -> {
      if (button != ButtonType.OK) return null;
      final var content = pickerContent(selection.json());
      return new Selection(content.id(), content.kind() == RecipeSlotContent.Kind.TAG, amount.getValue(), selection.json(), chanceControls == null ? null : chanceControls.edited());
    });
  }

  private Button resourceTile(final RegistryEntry entry, final DiscoveryResult result, final TextureResourceService textures,
                              final ResourceBrowserViewModel names, final String language, final TextField id, final CheckBox tag,
                              final ListView<String> choices, final boolean named) {
    final var tile = new Button();
    tile.setFocusTraversable(false);
    tile.setUserData(entry.id());
    tile.getStyleClass().add("ingredient-picker-entry");
    final int width = named ? 66 : 46, height = named ? 63 : 46;
    tile.setMinSize(width, height);
    tile.setPrefSize(width, height);
    tile.setMaxSize(width, height);
    final String title = names.displayName(entry, language);
    tile.setAccessibleText(title);
    tile.setTooltip(new Tooltip(names.tooltip(entry, language)));
    final var selected = javafx.css.PseudoClass.getPseudoClass("selected");
    final javafx.beans.InvalidationListener selection = observable -> tile.pseudoClassStateChanged(selected,
        !tag.isSelected() && entry.id().toString().equals(id.getText()));
    final var weak = new javafx.beans.WeakInvalidationListener(selection);
    id.textProperty().addListener(weak);
    tag.selectedProperty().addListener(weak);
    tile.getProperties().put("picker-selection", selection);
    selection.invalidated(id.textProperty());
    final var variant = pickerContent(Objects.toString(choices.getSelectionModel().getSelectedItem(), ""));
    final var preview = new ResourcePreview(entry, result, textures, 36, () -> tile.getScene() != null, value -> {
    },
        entry.id().equals(variant.id()) && !tag.isSelected() ? variant.nbt() : "");
    if (named) {
      final var name = new Label(title);
      name.setMaxWidth(width - 6);
      final var content = new VBox(2, preview, name);
      content.setAlignment(javafx.geometry.Pos.CENTER);
      preview.localize(name, language, "");
      tile.setGraphic(content);
    } else tile.setGraphic(preview);
    tile.setOnMouseClicked(event -> {
      if (event.getButton() == javafx.scene.input.MouseButton.PRIMARY && event.getClickCount() == 2) {
        tile.fire();
        final var confirm = (Button) getDialogPane().lookupButton(ButtonType.OK);
        if (!confirm.isDisabled()) confirm.fire();
        event.consume();
      }
    });
    return tile;
  }

  private static final class ChanceControls extends VBox {
    private final GregTechSlotChance initial;
    private final ComboBox<GregTechSlotChance.Mode> mode = new ComboBox<>();
    private final TextField percent;
    private final TextField boost;

    private ChanceControls(final GregTechSlotChance initial) {
      super(6);
      this.initial = initial;
      percent = new TextField(initial.mode() == GregTechSlotChance.Mode.CHANCED ? initial.percent() : "25");
      boost = new TextField(Integer.toString(initial.boost()));
      percent.setId("gt-slot-chance");
      boost.setId("gt-slot-chance-boost");
      mode.setId("gt-slot-chance-mode");
      mode.getItems().addAll(GregTechSlotChance.Mode.ALWAYS, GregTechSlotChance.Mode.CHANCED);
      if (initial.input()) mode.getItems().add(GregTechSlotChance.Mode.NON_CONSUMABLE);
      mode.setConverter(new javafx.util.StringConverter<>() {
        @Override
        public String toString(final GregTechSlotChance.Mode value) {
          if (value == null) return "";
          return switch (value) {
            case ALWAYS -> initial.input() ? "Always consumed" : "Guaranteed output";
            case CHANCED -> initial.input() ? "Chance-based consumption" : "Chance-based output";
            case NON_CONSUMABLE -> "Non-consumable";
          };
        }

        @Override
        public GregTechSlotChance.Mode fromString(final String value) {
          return mode.getValue();
        }
      });
      mode.setValue(initial.mode());
      final var fields = new HBox(8, new VBox(4, new Label(initial.input() ? "Consumption chance (%)" : "Output chance (%)"), percent),
          new VBox(4, new Label("Chance boost"), boost));
      fields.visibleProperty().bind(mode.valueProperty().isEqualTo(GregTechSlotChance.Mode.CHANCED));
      fields.managedProperty().bind(fields.visibleProperty());
      getChildren().addAll(new HBox(8, new Label(initial.input() ? "Consumption mode" : "Output mode"), mode), fields);
    }

    private GregTechSlotChance edited() {
      if (mode.getValue() == initial.mode() && (mode.getValue() != GregTechSlotChance.Mode.CHANCED
          || initial.percent().equals(percent.getText()) && Integer.toString(initial.boost()).equals(boost.getText())))
        return null;
      final int newBoost = mode.getValue() == GregTechSlotChance.Mode.CHANCED ? Integer.parseInt(boost.getText().strip()) : 0;
      return initial.change(mode.getValue(), percent.getText(), newBoost);
    }
  }

  private RecipeSlotContent pickerContent(final String value) {
    final var content = RecipeSlotContent.parse(value);
    if (content.kind() != RecipeSlotContent.Kind.UNKNOWN) return content;
    try {
      final var node = new ResourceJsonReader().read(value);
      if (node instanceof com.fasterxml.jackson.databind.node.ObjectNode object && object.has("components")) {
        object.remove("components");
        return RecipeSlotContent.parse(object.toString());
      }
    } catch (java.io.IOException ignored) {
    }
    return content;
  }

  private void requireSelectable(final DiscoveryResult result, final ResourceKind kind, final ResourceLocation id) {
    if (isAir(id)) throw new IllegalArgumentException("An empty slot cannot contain air");
    final var known = result.registry().find(id);
    if (known.stream().anyMatch(entry -> entry.kind() == kind)) return;
    if (kind == ResourceKind.ITEM && known.stream().anyMatch(entry -> entry.kind() == ResourceKind.BLOCK
        && entry.confidence() == DiscoveryConfidence.CONFIRMED_BY_RUNTIME))
      throw new IllegalArgumentException("The registry ID belongs to a block without a registered item of this ID");
    if (!result.installedMods().contains(id.namespace()) && result.registry().references().stream()
        .anyMatch(reference -> reference.kind() == kind && reference.id().equals(id)))
      throw new IllegalArgumentException("This ID is only referenced by a recipe or tag for an absent mod");
  }

  private boolean isAir(final ResourceLocation id) {
    return id.namespace().equals("minecraft") && Set.of("air", "cave_air", "void_air").contains(id.path());
  }
}
